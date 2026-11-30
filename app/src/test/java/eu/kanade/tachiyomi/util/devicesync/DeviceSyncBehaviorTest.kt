package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkClass
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.Type
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.Continuation
import kotlin.coroutines.suspendCoroutine

/**
 * Behavioural regressions from the real 0.1.43 WSA state: an empty-looking peer, a phone that
 * claimed "Vinculado" before VERIFY_ACK, an outbox that replayed the same 24 events, and an
 * oversized body that was silently reported as delivered.
 */
class DeviceSyncBehaviorTest {

    @TempDir
    lateinit var filesDir: File

    private val code = "24154051"
    private val password = "ABCDEFGHJK"
    private val key: SecretKeySpec by lazy { DeviceSyncCrypto.deriveKey(code, password) }
    private val originalInjekt = Injekt

    /**
     * The real handler calls recordLocalChanges(), which builds a snapshot from injected
     * repositories. Keep the production path intact and only replace the DI container in tests.
     */
    @BeforeEach
    fun registerRelaxedRepositories() {
        Injekt = object : InjektScope(DefaultRegistrar()) {
            @Suppress("UNCHECKED_CAST")
            override fun <R : Any> getInstance(forType: Type): R = mockkClass(
                (forType as? Class<*> ?: Any::class.java).kotlin,
                relaxed = true,
            ) as R
        }
    }

    private fun mockContext(): Context {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns filesDir
        return context
    }

    private fun store(): DeviceSyncStore = DeviceSyncStore(mockContext())

    @AfterEach
    fun resetEngine() {
        // Cancel alone is asynchronous; a loop already inside requireStore() could throw after
        // the dependencies below are replaced and leak into the next test as an uncaught exception.
        runBlocking { DeviceSyncEngine.stopAndJoin() }
        setField("store", null)
        setField("appContext", null)
        setField("key", null)
        setField("config", DeviceSyncConfig())
        setField("joinTarget", null)
        setField("pendingVerify", null)
        // Session state lives on the singleton too; one test's half-open exchange must not make
        // the next test skip its first bounded START.
        setField("sessions", ConcurrentHashMap<String, SyncSession>())
        setField("sessionCooldown", ConcurrentHashMap<String, Long>())
        setField("legacyPeers", ConcurrentHashMap.newKeySet<String>())
        setField("lastProgressAt", System.currentTimeMillis())
        resetState()
        Injekt = originalInjekt
    }

    /** _state is a final field; replace its value instead of trying to reassign the field. */
    @Suppress("UNCHECKED_CAST")
    private fun resetState() {
        val field = DeviceSyncEngine::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(DeviceSyncEngine) as MutableStateFlow<Any?>).value = DeviceSyncUiState()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setState(state: DeviceSyncUiState) {
        val field = DeviceSyncEngine::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(DeviceSyncEngine) as MutableStateFlow<DeviceSyncUiState>).value = state
    }

    private fun setField(name: String, value: Any?) {
        DeviceSyncEngine::class.java.getDeclaredField(name).apply { isAccessible = true }
            .set(DeviceSyncEngine, value)
    }

    private fun prepareEngine(
        store: DeviceSyncStore,
        config: DeviceSyncConfig,
        target: DevicePairingMessage? = null,
    ) {
        setField("store", store)
        setField("key", key)
        setField("config", config)
        setField("joinTarget", target)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(target: Any, name: String): T =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target) as T

    private fun envelope(
        message: DeviceSyncMessage,
        from: String,
        to: String,
    ): String {
        val (iv, ciphertext) = DeviceSyncCrypto.encrypt(message.toJson(), key)
        return DeviceSyncEnvelope(
            type = message.type,
            from = from,
            to = to,
            code = code,
            iv = iv,
            ciphertext = ciphertext,
            sentAt = System.currentTimeMillis(),
        ).toJson()
    }

    /** Calls the real suspend handler of the singleton engine, not a copy of its logic. */
    private suspend fun handleSync(body: String): Boolean = suspendCoroutine { continuation ->
        val method: Method = DeviceSyncEngine::class.java.getDeclaredMethod(
            "handleMessage",
            String::class.java,
            String::class.java,
            Continuation::class.java,
        ).apply { isAccessible = true }
        try {
            method.invoke(
                DeviceSyncEngine,
                "/sync",
                body,
                object : Continuation<Any?> {
                    override val context = continuation.context
                    override fun resumeWith(result: Result<Any?>) {
                        @Suppress("UNCHECKED_CAST")
                        continuation.resumeWith(result as Result<Boolean>)
                    }
                },
            )
        } catch (error: Throwable) {
            continuation.resumeWith(Result.failure(error))
        }
    }

    /** Calls the real suspend init(), including config restoration, on the singleton engine. */
    private suspend fun initEngine(context: Context) = suspendCoroutine<Unit> { continuation ->
        val method: Method = DeviceSyncEngine::class.java.getDeclaredMethod(
            "init",
            Context::class.java,
            Continuation::class.java,
        ).apply { isAccessible = true }
        try {
            method.invoke(
                DeviceSyncEngine,
                context,
                object : Continuation<Any?> {
                    override val context = continuation.context
                    override fun resumeWith(result: Result<Any?>) {
                        @Suppress("UNCHECKED_CAST")
                        continuation.resumeWith(result as Result<Unit>)
                    }
                },
            )
        } catch (error: Throwable) {
            continuation.resumeWith(Result.failure(error))
        }
    }

    @Test
    fun `init restores the saved host password after a restart`() = runTest {
        val store = store()
        store.saveConfig(
            DeviceSyncConfig(
                deviceId = store.deviceId(),
                code = code,
                password = password,
                hosting = true,
            ),
        )
        setField("store", null)
        setField("key", null)
        setField("config", DeviceSyncConfig())
        setField("joinTarget", null)
        setField("pendingVerify", null)
        resetState()

        initEngine(mockContext())

        val state = DeviceSyncEngine.state.value
        assertEquals(DeviceSyncPhase.HOST_PASSWORD_READY, state.phase)
        assertTrue(state.passwordVisible)
        assertEquals(password, state.password)
    }

    @Test
    fun `VERIFY_ACK restores the identity carried by the QR`() = runTest {
        val store = store()
        val target = DevicePairingMessage(
            type = "OFFER",
            from = "host-id",
            deviceName = "Pixel 8",
            deviceModel = "Pixel 8",
            endpoint = "192.168.100.28:43571",
            code = code,
        )
        prepareEngine(
            store,
            DeviceSyncConfig(
                deviceId = "joiner-id",
                code = code,
                password = password,
                joinTarget = target,
            ),
            target,
        )
        // Exactly the VERIFY_ACK built by 0.1.43: addresses only, no deviceName/deviceModel.
        val ack = DeviceSyncMessage(
            type = "VERIFY_ACK",
            from = "host-id",
            to = "joiner-id",
            endpoint = "192.168.100.28:43571",
            endpoints = listOf("192.168.100.28:43571"),
        )

        assertTrue(handleSync(envelope(ack, from = "host-id", to = "joiner-id")))

        val peer = store.loadConfig().peers.single()
        assertEquals("Pixel 8", peer.name)
        assertEquals("Pixel 8", peer.model)
        assertTrue(peer.isVerifiedFor(code))
    }

    @Test
    fun `VERIFY alone does not mark the host as linked`() = runTest {
        val store = store()
        prepareEngine(
            store,
            DeviceSyncConfig(
                deviceId = "host-id",
                code = code,
                password = password,
                hosting = true,
            ),
        )
        val verify = DeviceSyncMessage(
            type = "VERIFY",
            from = "joiner-id",
            to = "host-id",
            deviceName = "Pixel 8",
            deviceModel = "Pixel 8",
        )

        assertTrue(handleSync(envelope(verify, from = "joiner-id", to = "host-id")))

        val peer = store.loadConfig().peers.single()
        assertEquals("Pixel 8", peer.name)
        assertEquals(0L, peer.verifiedAt)
        assertFalse(DeviceSyncEngine.state.value.phase == DeviceSyncPhase.PAIRED)
    }

    @Test
    fun `the host links only after the joiner confirms it processed VERIFY_ACK`() = runTest {
        val store = store()
        prepareEngine(
            store,
            DeviceSyncConfig(
                deviceId = "host-id",
                code = code,
                password = password,
                hosting = true,
            ),
        )
        val verify = DeviceSyncMessage(
            type = "VERIFY",
            from = "joiner-id",
            to = "host-id",
            deviceName = "Pixel 8",
            deviceModel = "Pixel 8",
        )
        assertTrue(handleSync(envelope(verify, from = "joiner-id", to = "host-id")))
        assertFalse(store.loadConfig().peers.single().isVerifiedFor(code))

        val confirm = DeviceSyncMessage(
            type = "VERIFY_ACK_ACK",
            from = "joiner-id",
            to = "host-id",
            deviceName = "Pixel 8",
            deviceModel = "Pixel 8",
        )
        assertTrue(handleSync(envelope(confirm, from = "joiner-id", to = "host-id")))

        assertTrue(store.loadConfig().peers.single().isVerifiedFor(code))
        assertEquals(DeviceSyncPhase.PAIRED, DeviceSyncEngine.state.value.phase)
    }

    @Test
    fun `early ciphertext does not claim a link that WSA has not completed`() = runTest {
        val store = store()
        prepareEngine(
            store,
            DeviceSyncConfig(
                deviceId = "host-id",
                code = code,
                password = password,
                hosting = true,
            ),
        )
        val verify = DeviceSyncMessage(
            type = "VERIFY",
            from = "joiner-id",
            to = "host-id",
            deviceName = "Pixel 8",
            deviceModel = "Pixel 8",
            sentAt = 1_000L,
        )
        assertTrue(handleSync(envelope(verify, from = "joiner-id", to = "host-id")))
        val ackSentAt = store.loadConfig().verifyAckSentAt
        assertTrue(ackSentAt > 0L)

        // WSA sends its own changes right after entering the password, before it can have
        // received VERIFY_ACK. That traffic must not make the host declare the link complete.
        val early = DeviceSyncMessage(
            type = "EVENTS",
            from = "joiner-id",
            to = "host-id",
            sentAt = ackSentAt - 1L,
        )
        assertTrue(handleSync(envelope(early, from = "joiner-id", to = "host-id")))
        assertFalse(store.loadConfig().peers.single().isVerifiedFor(code))

        val late = DeviceSyncMessage(
            type = "EVENTS",
            from = "joiner-id",
            to = "host-id",
            sentAt = ackSentAt + 1L,
        )
        assertTrue(handleSync(envelope(late, from = "joiner-id", to = "host-id")))
        assertTrue(store.loadConfig().peers.single().isVerifiedFor(code))
    }

    @Test
    fun `a delivered reply clears the stale failed link check`() = runTest {
        val store = store()
        prepareEngine(
            store,
            DeviceSyncConfig(
                deviceId = "host-id",
                code = code,
                password = password,
                hosting = true,
            ),
        )
        setState(DeviceSyncEngine.state.value.copy(linkCheck = DeviceSyncLinkCheck.FAILED))
        val reply = DeviceSyncMessage(
            type = "HEARTBEAT_ACK",
            from = "joiner-id",
            to = "host-id",
            sentAt = System.currentTimeMillis(),
        )

        assertTrue(handleSync(envelope(reply, from = "joiner-id", to = "host-id")))

        assertEquals(DeviceSyncLinkCheck.OK, DeviceSyncEngine.state.value.linkCheck)
        // Liveness is not the handshake: without a VERIFY_ACK the peer stays unverified.
        assertFalse(store.loadConfig().peers.single().isVerifiedFor(code))
    }

    @Test
    fun `unacknowledged outbox reaches later events instead of replaying the first batch`() = runTest {
        val store = store()
        store.saveConfig(
            DeviceSyncConfig(
                deviceId = "wsa-id",
                code = code,
                peers = listOf(
                    DeviceSyncPeer(
                        deviceId = "phone-id",
                        name = "",
                        model = "",
                        endpoint = "",
                        code = code,
                    ),
                ),
            ),
        )
        repeat(30) { index ->
            store.enqueue(
                DeviceSyncEvent(
                    opId = "op-$index",
                    author = "wsa-id",
                    seq = index.toLong(),
                    createdAt = index.toLong(),
                    entry = DeviceSyncEntry(
                        key = "anime:1:/show-$index",
                        kind = "anime",
                        sourceId = 1L,
                        url = "/show-$index",
                        title = "Show $index",
                        favorite = true,
                        updatedAt = index.toLong(),
                        chapters = emptyList(),
                    ),
                ),
            )
        }

        val seen = mutableSetOf<String>()
        repeat(3) {
            seen += store.outboxBatchForPeer("phone-id", 24, 400_000).map { it.opId }
        }

        assertEquals(30, seen.size)
        assertEquals(30, store.outgoingPending())
    }

    @Test
    fun `an oversized event keeps its specific error instead of being hidden by no route`() = runTest {
        val store = store()
        val config = DeviceSyncConfig(
            deviceId = "host-id",
            code = code,
            password = password,
            peers = listOf(
                DeviceSyncPeer(
                    deviceId = "wsa-id",
                    name = "WSA",
                    model = "WSA",
                    endpoint = "",
                    code = code,
                ),
            ),
        )
        store.saveConfig(config)
        prepareEngine(store, config)
        store.enqueue(
            DeviceSyncEvent(
                opId = "huge-op",
                author = "host-id",
                seq = 1L,
                createdAt = 1L,
                entry = DeviceSyncEntry(
                    key = "anime:1:/huge",
                    kind = "anime",
                    sourceId = 1L,
                    url = "/huge",
                    title = "Huge",
                    updatedAt = 1L,
                    chapters = (0 until 4_000).map { index ->
                        DeviceSyncChapter(url = "/chapter/$index", name = "x".repeat(120))
                    },
                ),
            ),
        )
        // The first tick only opens the bounded session. Jump to the ACTIVE phase so this test
        // measures the EVENTS envelope itself, not the START handshake that precedes it.
        setField(
            "sessions",
            ConcurrentHashMap<String, SyncSession>().apply {
                put(
                    "wsa-id",
                    SyncSession(
                        id = "oversized-session",
                        state = SyncSessionState.ACTIVE,
                        lastSentAt = System.currentTimeMillis(),
                    ),
                )
            },
        )

        DeviceSyncEngine.syncNow()

        // The oversized EVENTS envelope must keep its specific error instead of being reported as
        // "no route": the session is open, one payload simply cannot fit in a single envelope.
        assertEquals(DeviceSyncEngine.MESSAGE_TOO_LARGE, DeviceSyncEngine.state.value.error)
    }

    @Test
    fun `a failed cycle with a verified link does not report a broken link`() = runTest {
        val store = store()
        val config = DeviceSyncConfig(
            deviceId = "host-id",
            code = code,
            password = password,
            // No addressee: sendEncrypted fails without touching the network.
            peers = listOf(
                DeviceSyncPeer(
                    deviceId = "",
                    name = "",
                    model = "",
                    endpoint = "",
                    code = code,
                ),
            ),
        )
        store.saveConfig(config)
        prepareEngine(store, config)
        // A quiet link is healthy, not broken. Give the bounded session real work so the
        // diagnosis below is about a failed delivery rather than an empty mailbox.
        store.enqueue(
            DeviceSyncEvent(
                opId = "pending-op",
                author = "host-id",
                seq = 1L,
                createdAt = 1L,
                entry = DeviceSyncEntry(key = "anime:1:/pending", kind = "anime", sourceId = 1L, url = "/pending"),
            ),
        )
        setState(DeviceSyncEngine.state.value.copy(linkCheck = DeviceSyncLinkCheck.OK))
        // This test checks the honest "dead link" diagnosis, so simulate several minutes without
        // any real progress. A fresh app start gets the same grace period in production.
        setField("lastProgressAt", System.currentTimeMillis() - 4 * 60_000L)

        DeviceSyncEngine.syncNow()

        assertEquals(DeviceSyncEngine.NO_PATH_LINK_OK, DeviceSyncEngine.state.value.error)
    }

    @Test
    fun `a single failed cycle is a pending confirmation not a dead link`() = runTest {
        val store = store()
        val config = DeviceSyncConfig(
            deviceId = "host-id",
            code = code,
            password = password,
            peers = listOf(
                DeviceSyncPeer(
                    deviceId = "",
                    name = "",
                    model = "",
                    endpoint = "",
                    code = code,
                ),
            ),
        )
        store.saveConfig(config)
        prepareEngine(store, config)
        store.enqueue(
            DeviceSyncEvent(
                opId = "pending-op",
                author = "host-id",
                seq = 1L,
                createdAt = 1L,
                entry = DeviceSyncEntry(key = "anime:1:/pending", kind = "anime", sourceId = 1L, url = "/pending"),
            ),
        )
        setField("lastProgressAt", System.currentTimeMillis())

        DeviceSyncEngine.syncNow()

        assertEquals(DeviceSyncEngine.WAITING_CONFIRMATION, DeviceSyncEngine.state.value.error)
    }

    @Test
    fun `acks piggybacked on EVENTS prune the outbox`() = runTest {
        val store = store()
        val config = DeviceSyncConfig(
            deviceId = "phone-id",
            code = code,
            password = password,
            peers = listOf(
                DeviceSyncPeer(
                    deviceId = "wsa-id",
                    name = "WSA",
                    model = "WSA",
                    endpoint = "",
                    code = code,
                ),
            ),
        )
        store.saveConfig(config)
        prepareEngine(store, config)
        store.enqueue(
            DeviceSyncEvent(
                opId = "op-1",
                author = "phone-id",
                seq = 1L,
                createdAt = 1L,
                revision = 1L,
                entry = DeviceSyncEntry(
                    key = "anime:1:/show-1",
                    kind = "anime",
                    sourceId = 1L,
                    url = "/show-1",
                    updatedAt = 1L,
                ),
            ),
        )
        assertEquals(1, store.outgoingPending())

        val message = DeviceSyncMessage(
            type = "EVENTS",
            from = "wsa-id",
            to = "phone-id",
            acks = listOf("op-1"),
        )
        assertTrue(handleSync(envelope(message, from = "wsa-id", to = "phone-id")))
        assertEquals(0, store.outgoingPending())
    }

    @Test
    fun `an oversized body is reported as a failed send instead of a silent success`() = runTest {
        val receiver = DeviceSyncTransport()
        val sender = DeviceSyncTransport()
        receiver.start()
        try {
            val endpoint = receiver.endpoints.firstOrNull() ?: receiver.endpoint
            val result = sender.send(endpoint, "/sync", "x".repeat(800_001))
            assertFalse(result.isSuccess)
        } finally {
            sender.stop()
            receiver.stop()
        }
    }

    @Test
    fun `a background cycle keeps the mailbox open until the chain expires`() = runTest {
        val context = mockContext()
        val config = DeviceSyncConfig(deviceId = "phone-id", code = code, password = password)
        store().saveConfig(config)
        prepareEngine(store(), config)
        setField("foreground", false)
        val transport = field<Any>(DeviceSyncEngine, "transport")

        DeviceSyncEngine.syncOnceForBackground(context)

        // WSA can only receive by polling our mailbox. stop() after each worker cycle used to
        // close this server and wipe the replies we had just queued for the NAT peer.
        assertNotNull(field<Any?>(transport, "server"))

        DeviceSyncEngine.stopBackground()
        assertNull(field<Any?>(transport, "server"))
    }

    @Test
    fun `pausing for background keeps the linked mailbox alive`() = runTest {
        val context = mockContext()
        val config = DeviceSyncConfig(deviceId = "phone-id", code = code, password = password)
        store().saveConfig(config)
        prepareEngine(store(), config)
        setField("foreground", true)
        DeviceSyncEngine.syncOnceForBackground(context)

        val transport = field<Any>(DeviceSyncEngine, "transport")
        assertNotNull(field<Any?>(transport, "server"))

        // Screen off used to call stop(), closing the mailbox and ending the pairing handshake.
        DeviceSyncEngine.pauseForBackground()
        assertNotNull(field<Any?>(transport, "server"))

        // A genuinely quiet link still releases the listener instead of polling forever.
        DeviceSyncEngine.stop()
        assertNull(field<Any?>(transport, "server"))
    }

    @Test
    fun `pausing for background keeps the outbound pump that actually sends pending events`() = runTest {
        val config = DeviceSyncConfig(deviceId = "host-id", code = code, password = password)
        store().saveConfig(config)
        prepareEngine(store(), config)
        setField("foreground", true)

        // Use inert jobs instead of init(startLoops = true): real loops open sockets and poll the
        // network, which has no business in a JVM unit test and made this regression case hang.
        val pump = mockk<Job>(relaxed = true)
        every { pump.isActive } returns true
        setField("syncJob", pump)
        setField("outboundJob", pump)

        // Cancelling these used to leave an outbox with no driver until an inbound message
        // happened to arrive; the loops already idle at 20 s, so keep them until the watchdog.
        DeviceSyncEngine.pauseForBackground()
        assertSame(pump, field<Job?>(DeviceSyncEngine, "syncJob"))
        assertSame(pump, field<Job?>(DeviceSyncEngine, "outboundJob"))

        DeviceSyncEngine.stop()
        assertNull(field<Job?>(DeviceSyncEngine, "syncJob"))
        assertNull(field<Job?>(DeviceSyncEngine, "outboundJob"))
    }

    @Test
    fun `a VERIFY with a tampered transcript MAC cannot open a handshake`() = runTest {
        val store = store()
        prepareEngine(
            store,
            DeviceSyncConfig(
                deviceId = "host-id",
                code = code,
                password = password,
                hosting = true,
            ),
        )
        val nonce = "joiner-nonce"
        val validMac = DeviceSyncCrypto.transcriptMac(
            key,
            "VERIFY",
            code,
            "joiner-id",
            "host-id",
            nonce,
        )
        val verify = DeviceSyncMessage(
            type = "VERIFY",
            from = "joiner-id",
            to = "host-id",
            deviceName = "Impostor",
            verifyNonce = nonce,
            // A captured MAC from a different exchange must not authorize this one.
            verifyMac = DeviceSyncCrypto.transcriptMac(key, "VERIFY", code, "other", "host-id", nonce),
        )

        assertFalse(handleSync(envelope(verify, from = "joiner-id", to = "host-id")))
        assertTrue(store.loadConfig().peers.isEmpty())
        assertTrue(validMac.isNotBlank())

        val signed = verify.copy(verifyMac = validMac)
        assertTrue(handleSync(envelope(signed, from = "joiner-id", to = "host-id")))
        assertEquals("Impostor", store.loadConfig().peers.single().name)
    }

    @Test
    fun `VERIFY_ACK_ACK is trusted only with the nonce this host actually sent`() = runTest {
        val store = store()
        prepareEngine(
            store,
            DeviceSyncConfig(
                deviceId = "host-id",
                code = code,
                password = password,
                hosting = true,
                verifyAckSentAt = 1_000L,
                verifyAckNonce = "host-nonce",
            ),
        )
        val wrong = DeviceSyncMessage(
            type = "VERIFY_ACK_ACK",
            from = "joiner-id",
            to = "host-id",
            verifyNonce = "joiner-nonce",
            verifyMac = DeviceSyncCrypto.transcriptMac(
                key,
                "VERIFY_ACK_ACK",
                code,
                "joiner-id",
                "host-id",
                "joiner-nonce",
                "someone-else",
            ),
        )
        assertFalse(handleSync(envelope(wrong, from = "joiner-id", to = "host-id")))
        assertTrue(store.loadConfig().peers.isEmpty())

        val right = wrong.copy(
            verifyMac = DeviceSyncCrypto.transcriptMac(
                key,
                "VERIFY_ACK_ACK",
                code,
                "joiner-id",
                "host-id",
                "joiner-nonce",
                "host-nonce",
            ),
        )
        assertTrue(handleSync(envelope(right, from = "joiner-id", to = "host-id")))
        assertTrue(store.loadConfig().peers.single().isVerifiedFor(code))
    }
}
