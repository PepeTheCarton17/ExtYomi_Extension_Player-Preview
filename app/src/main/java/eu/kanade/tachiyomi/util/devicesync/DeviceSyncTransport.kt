package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.tachiyomi.data.relay.AppRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** The joiner identifies itself when collecting replies queued by the host. */
@Serializable
internal data class DevicePollRequest(
    val deviceId: String,
    val ackIds: List<String> = emptyList(),
)

/** One ciphertext-only reply. The plaintext never leaves [DeviceSyncEngine]. */
@Serializable
internal data class DeviceQueuedMessage(
    val id: String,
    val path: String,
    val body: String,
    val createdAt: Long = 0L,
)

@Serializable
internal data class DevicePollResponse(
    val messages: List<DeviceQueuedMessage> = emptyList(),
)

private fun DevicePollRequest.toJson(): String = deviceSyncJson.encodeToString(this)
private fun DevicePollResponse.toJson(): String = deviceSyncJson.encodeToString(this)
private fun String.toDevicePollRequest(): DevicePollRequest = deviceSyncJson.decodeFromString(this)

/** WSA/emulators share the PC's IP; other devices cannot open a connection into them. */
object DeviceSyncNat {
    fun isVirtualAndroid(manufacturer: String, model: String, brand: String): Boolean =
        listOf(manufacturer, model, brand).any { value ->
            value.contains("microsoft", ignoreCase = true) ||
                value.contains("subsystem for android", ignoreCase = true) ||
                value.contains("wsa", ignoreCase = true)
        }
}

/** Small HTTP + UDP bridge. Payloads are already encrypted before they reach this class. */
class DeviceSyncTransport {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val _messages = MutableSharedFlow<Pair<String, String>>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val messages = _messages.asSharedFlow()

    private var server: ServerSocket? = null
    private var discovery: DatagramSocket? = null
    private var jobs: List<Job> = emptyList()

    /** `host:port` of this device on the LAN, or a public URL when a relay is configured. */
    var endpoint: String = ""
        private set

    /** All reachable LAN addresses; the first one alone can be a virtual/VPN adapter. */
    var endpoints: List<String> = emptyList()
        private set

    var relayUrl: String = ""

    private data class ReplyEntry(
        val id: String,
        val dedupeKey: String,
        val path: String,
        val body: String,
        val createdAt: Long,
    )

    private val replyQueue = ConcurrentHashMap<String, MutableList<ReplyEntry>>()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    /**
     * WSA (and some routers) block inbound connections, so CONFIRM/VERIFY_ACK/ACK are stored
     * here and collected by the other device over the connection it opens itself.
     *
     * Returns false when the recipient queue is full/too large instead of silently evicting the
     * oldest envelopes (which used to drop ACKs/EVENTS the caller had already considered queued).
     */
    fun enqueueReply(
        deviceId: String,
        path: String,
        body: String,
        dedupeKey: String = "$path:$body",
        maxTotalChars: Int = Int.MAX_VALUE,
    ): Boolean {
        if (deviceId.isBlank() || body.isBlank() || body.length > MAX_BODY_CHARS) return false
        val now = System.currentTimeMillis()
        val bucket = replyQueue.computeIfAbsent(deviceId) { mutableListOf() }
        synchronized(bucket) {
            bucket.removeAll { now - it.createdAt > REPLY_TTL_MS }
            if (bucket.any { it.dedupeKey == dedupeKey }) return true
            if (bucket.size >= MAX_REPLIES_PER_DEVICE) return false
            if (bucket.sumOf { it.body.length } + body.length > maxTotalChars) return false
            bucket += ReplyEntry(UUID.randomUUID().toString(), dedupeKey, path, body, now)
        }
        return true
    }

    /**
     * Chars already queued for one recipient. The engine uses this to keep a mailbox burst under
     * the poll response limit instead of filling the queue and failing the peer's poll.
     */
    internal fun queuedReplyChars(deviceId: String): Int {
        val bucket = replyQueue[deviceId] ?: return 0
        return synchronized(bucket) {
            val now = System.currentTimeMillis()
            bucket.removeAll { now - it.createdAt > REPLY_TTL_MS }
            bucket.sumOf { it.body.length }
        }
    }

    private fun takeReplies(request: DevicePollRequest): List<ReplyEntry> {
        val bucket = replyQueue[request.deviceId] ?: return emptyList()
        return synchronized(bucket) {
            val now = System.currentTimeMillis()
            bucket.removeAll { it.id in request.ackIds || now - it.createdAt > REPLY_TTL_MS }
            bucket.take(MAX_REPLIES_PER_POLL)
        }
    }

    /** Collect replies addressed to [deviceId]; only ciphertext travels back. */
    internal suspend fun poll(
        endpoint: String,
        deviceId: String,
        ackIds: List<String> = emptyList(),
    ): Result<List<DeviceQueuedMessage>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (endpoint.startsWith("http")) "$endpoint$POLL_PATH" else "http://$endpoint$POLL_PATH"
            val request = Request.Builder()
                .url(url)
                .post(DevicePollRequest(deviceId, ackIds).toJson().toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                require(response.isSuccessful) { "Peer replied ${response.code}" }
                deviceSyncJson.decodeFromString<DevicePollResponse>(response.readBodyLimited()).messages
            }
        }
    }

    fun start() {
        if (server != null) return
        val socket = stableServerSocket()
        server = socket
        val addresses = lanAddresses()
        endpoints = addresses.map { "$it:${socket.localPort}" }
        endpoint = endpoints.firstOrNull() ?: "127.0.0.1:${socket.localPort}"
        val udp = runCatching {
            DatagramSocket(DISCOVERY_PORT).apply {
                reuseAddress = true
                broadcast = true
            }
        }.getOrNull()
        discovery = udp
        jobs = listOfNotNull(
            scope.launch { acceptLoop(socket) },
            udp?.let { scope.launch { discoveryLoop(it) } },
        )
    }

    /**
     * A stable listening port keeps the published QR/link and every paired endpoint valid across
     * app restarts. With an ephemeral port a restarted host became unreachable: WSA cannot learn
     * the new address (the phone cannot connect into WSA and its UDP discovery is broken), so the
     * old link and the already-paired peer both kept dialing a port that no longer existed.
     * If another process owns this port, fall back to an ephemeral one so sync still works.
     */
    private fun stableServerSocket(): ServerSocket {
        // Stable and Preview can be installed side by side. Different stable ports avoid one app
        // stealing the other's listener (the old shared port forced an ephemeral fallback and made
        // the published cross-version QR stale after a restart).
        val preferredPort = if (localDeviceSyncVariant() == "preview") STABLE_PORT + 1 else STABLE_PORT
        val preferred = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(preferredPort), 50)
            }
        }.getOrNull()
        return preferred ?: ServerSocket(0, 50, InetAddress.getByName("0.0.0.0"))
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        runCatching { server?.close() }
        runCatching { discovery?.close() }
        activeSockets.forEach { runCatching { it.close() } }
        activeSockets.clear()
        server = null
        discovery = null
        replyQueue.clear()
    }

    suspend fun broadcast(message: DevicePairingMessage) = withContext(Dispatchers.IO) {
        val data = message.toJson().toByteArray()
        val socket = discovery ?: return@withContext
        runCatching {
            val packet = DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT)
            socket.send(packet)
        }
    }

    suspend fun send(target: String, path: String, body: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (target.startsWith("http")) "$target$path" else "http://$target$path"
            val request = Request.Builder()
                .url(url)
                .post(body.toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                require(response.isSuccessful) { "Peer replied ${response.code}" }
                // The embedded server answers 200 with "error" when a body is rejected. Treating
                // that as success made oversized messages vanish without a retry.
                val answer = response.readBodyLimited().trim()
                require(answer != "error") { "Peer rejected the message" }
            }
        }
    }

    /**
     * Relay mailboxes are addressed to one recipient. Without the recipient both devices poll the
     * same bucket and the sender can drain (and discard) its own ciphertext before the peer does.
     */
    internal fun relayPath(code: String, path: String, recipient: String): String {
        val safeCode = encodePathSegment(code.trim())
        val safeRecipient = encodePathSegment(recipient.trim())
        return "${path.trim().trimEnd('/')}/$safeCode/$safeRecipient"
    }

    private fun encodePathSegment(value: String): String {
        val encoded = java.net.URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
        // URL parsers normalize bare "."/".." path segments; a relay recipient must never escape
        // its mailbox path.
        return if (encoded == "." || encoded == "..") "_" else encoded
    }

    /** Only the shared app relay expects its app key; own relays never receive it. */
    private fun Request.Builder.relayHeaders(): Request.Builder = apply {
        if (isDefaultDeviceSyncRelay(relayUrl)) headers(AppRelay.headers)
    }

    private fun relayFailure(response: Response): IOException {
        val header = response.header("X-ExtYomi-Error").orEmpty().lowercase()
        val body = runCatching { response.peekBody(256).string() }.getOrDefault("").trim().lowercase()
        val failure = when {
            response.code == 401 -> DeviceSyncRelayFailure.AUTH
            header == "daily_limit" ||
                body.startsWith("daily_limit") ||
                body.contains("daily limit") ||
                body.contains("límite") -> DeviceSyncRelayFailure.DAILY_LIMIT
            header == "busy" ||
                body.startsWith("busy") ||
                body.contains("busy") ||
                response.code == 429 ||
                response.code == 503 -> DeviceSyncRelayFailure.BUSY
            else -> return IOException("Relay replied ${response.code}")
        }
        return DeviceSyncRelayException(failure)
    }

    /** Relay endpoints are simple mailboxes; only ciphertext is stored there. */
    suspend fun relaySend(
        code: String,
        path: String,
        body: String,
        recipient: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(relayUrl.isNotBlank()) { "No relay configured" }
            require(recipient.isNotBlank()) { "No relay recipient" }
            val url = "${relayUrl.trimEnd('/')}${relayPath(code, path, recipient)}"
            val request = Request.Builder()
                .url(url)
                .relayHeaders()
                .post(body.toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw relayFailure(response)
                require(response.readBodyLimited().trim() != "error") { "Relay rejected the message" }
            }
        }
    }

    suspend fun relayPoll(
        code: String,
        path: String,
        recipient: String,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            require(relayUrl.isNotBlank()) { "No relay configured" }
            require(recipient.isNotBlank()) { "No relay recipient" }
            val url = "${relayUrl.trimEnd('/')}${relayPath(code, path, recipient)}"
            val request = Request.Builder().url(url).relayHeaders().get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw relayFailure(response)
                deviceSyncJson.decodeFromString<List<String>>(response.readBodyLimited())
            }
        }
    }

    private suspend fun CoroutineScope.acceptLoop(socket: ServerSocket) = coroutineScope {
        val permits = Semaphore(MAX_CONNECTIONS)
        while (isActive) {
            val connection = runCatching { socket.accept() }.getOrNull() ?: break
            if (!permits.tryAcquire()) {
                runCatching { connection.close() }
                continue
            }
            launch {
                try {
                    handleConnection(connection)
                } finally {
                    permits.release()
                }
            }
        }
    }

    private suspend fun CoroutineScope.handleConnection(clientSocket: Socket) {
        activeSockets += clientSocket
        try {
            coroutineScope {
                val watchdog = launch {
                    delay(REQUEST_TIMEOUT_MS)
                    runCatching { clientSocket.close() }
                }
                try {
                    runCatching { handleRequest(clientSocket) }
                } finally {
                    watchdog.cancel()
                }
            }
        } finally {
            activeSockets -= clientSocket
        }
    }

    private suspend fun handleRequest(clientSocket: Socket) {
        clientSocket.use { socket ->
            // A stalled client must not pin a worker forever; the old serial loop had no
            // timeout, so one half-open connection blocked every paired device.
            socket.soTimeout = SOCKET_TIMEOUT_MS
            socket.tcpNoDelay = true
            val input = socket.getInputStream()
            val requestLine = readHeaderLine(input) ?: return@use
            var length = 0
            var headerCount = 0
            while (true) {
                val line = readHeaderLine(input) ?: break
                if (line.isEmpty()) break
                if (++headerCount > MAX_HEADER_LINES) {
                    writeResponse(socket, "error")
                    return@use
                }
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    length = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            // Reject implausible bodies before allocating a byte array for them.
            if (length <= 0 || length > MAX_BODY_CHARS) {
                writeResponse(socket, "error")
                return@use
            }
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                val count = input.read(bytes, read, length - read)
                if (count < 0) break
                read += count
            }
            val body = String(bytes, 0, read, Charsets.UTF_8)
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            if (path == POLL_PATH) {
                // A poll is a transport concern, never a pairing/sync message.
                val poll = runCatching { body.toDevicePollRequest() }.getOrNull()
                val response = if (poll == null || poll.deviceId.isBlank()) {
                    DevicePollResponse()
                } else {
                    DevicePollResponse(
                        messages = takeReplies(poll).map {
                            DeviceQueuedMessage(it.id, it.path, it.body, it.createdAt)
                        },
                    )
                }
                writeResponse(socket, response.toJson())
            } else {
                if (body.isNotBlank()) _messages.tryEmit(path to body)
                writeResponse(socket, "ok")
            }
        }
    }

    private fun readHeaderLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) {
                return if (buffer.size() == 0) {
                    null
                } else {
                    buffer.toString(Charsets.UTF_8.name()).trimEnd('\r')
                }
            }
            if (byte == '\n'.code) return buffer.toString(Charsets.UTF_8.name()).trimEnd('\r')
            buffer.write(byte)
            if (buffer.size() > MAX_HEADER_LINE_CHARS) throw IOException("Header line too long")
        }
    }

    private suspend fun CoroutineScope.discoveryLoop(socket: DatagramSocket) {
        val buffer = ByteArray(4096)
        while (isActive) {
            val packet = DatagramPacket(buffer, buffer.size)
            runCatching { socket.receive(packet) }
            val text = String(packet.data, 0, packet.length)
            if (text.isNotBlank()) _messages.tryEmit(DISCOVERY_PATH to text)
        }
    }

    private fun okhttp3.Response.readBodyLimited(): String {
        val responseBody = body
        if (responseBody.contentLength() > MAX_BODY_CHARS) {
            error("Respuesta de sincronización demasiado grande")
        }
        val text = responseBody.string()
        // contentLength() is -1 for chunked responses; check the decoded size as well.
        if (text.length > MAX_BODY_CHARS) error("Respuesta de sincronización demasiado grande")
        return text
    }

    private fun writeResponse(socket: Socket, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = (
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        socket.getOutputStream().apply {
            write(header)
            write(bytes)
            flush()
        }
    }

    private fun lanAddresses(): List<String> = NetworkInterface.getNetworkInterfaces().toList()
        .flatMap { it.inetAddresses.toList() }
        .filter { address ->
            !address.isLoopbackAddress && address is InetAddress && address.isSiteLocalAddress
        }
        .mapNotNull { it.hostAddress }
        .distinct()

    private companion object {
        /** Stable port in the private/dynamic range; the QR/link must survive an app restart. */
        const val STABLE_PORT = 51827
        const val DISCOVERY_PORT = 8788
        const val DISCOVERY_PATH = "/discovery"
        const val POLL_PATH = "/poll"
        const val REPLY_TTL_MS = 5 * 60_000L
        const val MAX_REPLIES_PER_DEVICE = 32
        const val MAX_REPLIES_PER_POLL = 16
        const val MAX_BODY_CHARS = 800_000
        const val MAX_CONNECTIONS = 8
        const val MAX_HEADER_LINE_CHARS = 2_048
        const val MAX_HEADER_LINES = 32
        const val SOCKET_TIMEOUT_MS = 5_000
        const val REQUEST_TIMEOUT_MS = 10_000L
        val JSON = "application/json".toMediaType()
    }
}
