package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import android.os.Build
import eu.kanade.tachiyomi.util.system.activeNetworkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.spec.SecretKeySpec

enum class DeviceSyncPhase {
    IDLE,
    HOST_WAITING,
    HOST_PASSWORD_READY,
    JOIN_WAITING_PASSWORD,
    JOIN_WAITING_ACK,
    PAIRED,
}

/** How the last encrypted message actually reached the other device. */
enum class DeviceSyncDelivery {
    NONE,
    DIRECT,
    RELAY,
    MAILBOX,

    /** The plaintext could not be serialized inside one encrypted envelope. */
    TOO_LARGE,
    FAILED,
}

/** Only a transport success is an actual send; a local mailbox queue is not. */
internal val DeviceSyncDelivery.isDelivered: Boolean
    get() = this == DeviceSyncDelivery.DIRECT || this == DeviceSyncDelivery.RELAY

enum class DeviceSyncLinkCheck {
    IDLE,
    CHECKING,
    OK,
    FAILED,
}

data class DeviceSyncUiState(
    val phase: DeviceSyncPhase = DeviceSyncPhase.IDLE,
    val deviceId: String = "",
    val deviceName: String = "",
    val deviceModel: String = "",
    val variant: String = "",
    val code: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val endpoint: String = "",
    val endpoints: List<String> = emptyList(),
    val relayUrl: String = "",
    val networkMode: DeviceSyncNetworkMode = DeviceSyncNetworkMode.ANY,
    val candidates: List<DevicePairingMessage> = emptyList(),
    val confirmedCandidates: Set<String> = emptySet(),
    val joinConfirmed: Boolean = false,
    val peers: List<DeviceSyncPeer> = emptyList(),
    val syncDeviceSettings: Boolean = false,
    val backgroundSync: Boolean = false,
    val crossVersionAutoSync: Boolean = true,
    val crossVersionDirection: DeviceSyncCrossVersionDirection = DeviceSyncCrossVersionDirection.BOTH,
    val wifiOnly: Boolean = true,
    val natHint: Boolean = false,
    /** This device still owns the published session, even after it became PAIRED. */
    val hosting: Boolean = false,
    /** Own changes that have not been confirmed by every paired device yet. */
    val outgoingPending: Int = 0,
    /** Remote changes received on this device but not applied yet. */
    val incomingPending: Int = 0,
    val lastSyncAt: Long = 0L,
    val error: String? = null,
    /** The user asked to confirm the password and we are still checking it. */
    val passwordBusy: Boolean = false,
    /** The user tapped "Sync now" and that manual cycle is still running. */
    val syncBusy: Boolean = false,
    val lastDelivery: DeviceSyncDelivery = DeviceSyncDelivery.NONE,
    val linkCheck: DeviceSyncLinkCheck = DeviceSyncLinkCheck.IDLE,
)

/** Owns the pairing state machine, the encrypted outbox and the ACK lifecycle. */
object DeviceSyncEngine {

    internal const val NO_PATH_ERROR = "NO_PATH_ERROR"

    /** Stable sentinels: the UI localizes them, the engine keeps no Android resources. */
    const val PASSWORD_REJECTED = "PASSWORD_REJECTED"
    const val PASSWORD_INVALID_FORMAT = "PASSWORD_INVALID_FORMAT"
    const val MAILBOX_QUEUED = "MAILBOX_QUEUED"
    const val MESSAGE_TOO_LARGE = "MESSAGE_TOO_LARGE"

    /** A failed cycle is not a broken link when a verified answer was already observed. */
    const val NO_PATH_LINK_OK = "NO_PATH_LINK_OK"

    /** Not an error: the other device still has to confirm, and our copy stays on this device. */
    const val WAITING_CONFIRMATION = "WAITING_CONFIRMATION"

    /** Wi-Fi-only is on and the active network is metered; no library payload may be sent. */
    const val WAITING_WIFI = "WAITING_WIFI"

    /** The relay URL is invalid (for example http:// in a release build). */
    const val RELAY_URL_INVALID = "RELAY_URL_INVALID"

    /** The shared relay's daily event limit was reached; BYOW is offered to raise it. */
    const val RELAY_DAILY_LIMIT = "RELAY_DAILY_LIMIT"
    const val RELAY_BUSY = "RELAY_BUSY"
    const val RELAY_AUTH_ERROR = "RELAY_AUTH_ERROR"
    private val RELAY_NOTICES = setOf(RELAY_DAILY_LIMIT, RELAY_BUSY, RELAY_AUTH_ERROR)

    /**
     * A single cycle without a route is routine: mailboxes and ACKs arrive out of phase with our
     * own sends. Only after this long with no real evidence of progress do we call it a dead link.
     */
    private const val NO_PATH_AFTER_MS = 3 * 60_000L

    // One envelope with thousands of entries tried to allocate ~129 MB in a single char array
    // and crashed the app. Every message below is bounded well under that limit.
    private const val MAX_EVENTS_PER_BATCH = 24
    private const val MAX_CHARS_PER_BATCH = 256_000

    // Sending faster than the receiver applies only grows the inbox counter. Eight batches of 24
    // events per tick keep the outbox moving; MAILBOX bursts are additionally bounded by batch
    // count and queued ciphertext so WSA's 32-reply poll is not flooded.
    private const val MAX_BATCHES_PER_TICK = 8
    private const val MAX_MAILBOX_BATCHES_PER_CYCLE = 8
    private const val MAX_MAILBOX_QUEUED_CHARS = 200_000
    private const val MAX_MAILBOX_TOTAL_CHARS = 600_000
    private const val MAX_INBOX_PER_DRAIN = 128
    private const val MAX_ACKS_PER_MESSAGE = 500
    private const val MAX_POLL_ACK_IDS = 512

    /** Entry events are split before enqueueing, so a single chapter list can never block the outbox. */
    private const val MAX_EVENT_CHARS = 200_000
    private const val MAX_MESSAGE_CHARS = 400_000
    private const val MAX_ENVELOPE_CHARS = 800_000

    // WSA collects mailbox replies every 3 s. A shorter window reported "no answer" even when the
    // reply was already on its way, so an active check must outlast one full poll cycle.
    private const val LINK_CHECK_TIMEOUT_MS = 9_000L
    private const val LINK_CHECK_POLL_MS = 500L

    // Repo metadata is an enrichment, not synced state. Retrying it inside drainInbox used to
    // forge an unacknowledged event loop on WSA whenever its trust store rejected repo.json.
    private const val REPO_DETAIL_RETRY_MS = 60_000L

    private val transport = DeviceSyncTransport()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Sending, local scanning and applying are independent pumps: inbound still wins, but outbound never waits for it. */
    private var outboundMutex = Mutex()
    private var localMutex = Mutex()
    private var inboxMutex = Mutex()
    private var pollMutex = Mutex()
    private val _state = MutableStateFlow(DeviceSyncUiState())
    val state = _state.asStateFlow()

    private var store: DeviceSyncStore? = null
    private var appContext: Context? = null
    private var key: SecretKeySpec? = null
    private var config = DeviceSyncConfig()

    /** Volatile progress clock: opening the app always grants a fresh grace period. */
    private var lastProgressAt = System.currentTimeMillis()
    private var nextRepoDetailRetryAt = 0L
    private var joinTarget: DevicePairingMessage? = null
    private var joinEndpoints: List<String> = emptyList()
    private var pendingVerify: DeviceSyncMessage? = null
    private var pollAckIds: List<String> = emptyList()
    private var confirmedCandidates: Set<String> = emptySet()
    private var backgroundJobs: List<Job> = emptyList()

    @Volatile private var foreground = false
    private var pollJob: Job? = null
    private var relayJob: Job? = null

    /** Periodic inbound pump; EVENTS also trigger an immediate drain. */
    private var syncJob: Job? = null
    private var outboundJob: Job? = null
    private var drainJob: Job? = null
    private var joinRetryJob: Job? = null
    private var scheduledOutboundJob: Job? = null
    private var localChangeJob: Job? = null
    private var deferredLocalScanJob: Job? = null

    /** Set while drainInbox applies a remote batch; local observers must not echo half-applied state. */
    @Volatile private var applyingRemote = false

    @Volatile private var deferredLocalChange = false

    @Volatile private var deferredLocalContext: Context? = null

    /** Bounds the background link so a quiet paired device does not poll forever. */
    private var backgroundGuardJob: Job? = null
    private var seq = 0L
    private var collector: Job? = null
    private val scheduled = AtomicBoolean(false)
    private val outboundScheduled = AtomicBoolean(false)

    /** One bounded exchange per peer. Absent means idle: no session and no traffic to send. */
    // Transport callbacks and the outbound pump touch these from different coroutines.
    private var sessions = ConcurrentHashMap<String, SyncSession>()
    private var sessionCooldown = ConcurrentHashMap<String, Long>()
    private var legacyPeers = ConcurrentHashMap.newKeySet<String>()

    suspend fun init(context: Context) = init(context, startLoops = true)

    /** The background worker restores state but must not leave the foreground loops behind. */
    internal suspend fun init(context: Context, startLoops: Boolean) = withContext(Dispatchers.IO) {
        appContext = context.applicationContext
        lastProgressAt = System.currentTimeMillis()
        if (store == null) store = DeviceSyncStore(context)
        val id = requireStore().deviceId()
        val categoryStatesMigrated = requireStore().migrateCategoryStatesV2()
        val storedConfig = requireStore().loadConfig()
        // Upgrades from 0.4.49-0.4.51 were left on WIFI without choosing it; move them to ANY.
        var loadedConfig = storedConfig.migrateLegacyNetworkMode()
        // Sanitize a relay saved by an older build or another mode: invalid/insecure URLs are
        // dropped instead of being used silently. Blank is valid; the integrated relay is the
        // default, so it is stored as blank to keep the own-relay field automatic.
        val sanitizedRelay = storedDeviceSyncRelayUrl(loadedConfig.relayUrl)
        if (sanitizedRelay == null || sanitizedRelay != loadedConfig.relayUrl) {
            loadedConfig = loadedConfig.copy(relayUrl = sanitizedRelay.orEmpty())
        }
        config = loadedConfig
        if (config != storedConfig) requireStore().saveConfig(config)
        if (config.deviceId != id) {
            config = config.copy(deviceId = id)
            requireStore().saveConfig(config)
        }
        // The password is stored only on this device. Derive the key again after a restart;
        // otherwise every message is dropped because the envelope cannot be decrypted.
        if (key == null && config.password.isNotBlank() && config.code.isNotBlank()) {
            key = runCatching { DeviceSyncCrypto.deriveKey(config.code, config.password) }.getOrNull()
        }
        val natHint = DeviceSyncNat.isVirtualAndroid(
            Build.MANUFACTURER.orEmpty(),
            Build.MODEL.orEmpty(),
            Build.BRAND.orEmpty(),
        )
        // WSA/emulators cannot be reached from the phone, so never restore a host session there.
        if (natHint && config.hosting) {
            config = config.copy(hosting = false)
            requireStore().saveConfig(config)
        }
        // Repair outboxes created before large entries were split, then keep one generation per
        // entry. Without this a single thousands-of-chapters event could never be delivered and
        // thousands of superseded deltas stayed pending forever.
        outboundMutex.withLock {
            requireStore().splitOversizedOutbox(MAX_EVENT_CHARS)
            requireStore().compactOutbox()
        }
        val active = activePeers(config.peers)
        val verified = active.any { it.isVerifiedFor(config.code) }
        val phase = when {
            // A peer left behind by a half-finished handshake is not a link. Restoring PAIRED
            // from `peers.isNotEmpty()` made a phone claim "Vinculado" while the other device
            // had never received VERIFY_ACK. Only a peer with proof may restore that phase.
            verified && key != null -> {
                config = config.copy(joinTarget = null)
                requireStore().saveConfig(config)
                DeviceSyncPhase.PAIRED
            }
            config.joinTarget != null && config.password.isNotBlank() && key != null -> {
                joinTarget = config.joinTarget
                joinEndpoints = (joinTarget?.endpoints.orEmpty() + joinTarget?.endpoint.orEmpty())
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                pendingVerify = buildVerifyMessage(requireNotNull(joinTarget))
                DeviceSyncPhase.JOIN_WAITING_ACK
            }
            config.joinTarget != null -> {
                joinTarget = config.joinTarget
                joinEndpoints = (joinTarget?.endpoints.orEmpty() + joinTarget?.endpoint.orEmpty())
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                DeviceSyncPhase.JOIN_WAITING_PASSWORD
            }
            // Only an explicit "Publish this device" keeps the invite after a restart. A joiner
            // also stores the code and its password, but it must never become a QR publisher.
            config.hosting &&
                !natHint &&
                config.code.isNotBlank() &&
                config.password.isNotBlank() -> {
                DeviceSyncPhase.HOST_PASSWORD_READY
            }
            else -> DeviceSyncPhase.IDLE
        }
        _state.value = _state.value.copy(
            deviceId = id,
            deviceName = localDeviceLabel(),
            deviceModel = localDeviceLabel(),
            variant = localDeviceSyncVariant(),
            phase = phase,
            peers = config.peers,
            syncDeviceSettings = config.syncDeviceSettings,
            backgroundSync = config.backgroundSync,
            crossVersionAutoSync = config.crossVersionAutoSync,
            crossVersionDirection = config.crossVersionDirection,
            wifiOnly = config.wifiOnly,
            natHint = natHint,
            hosting = config.hosting,
            relayUrl = config.relayUrl,
            networkMode = config.networkMode,
            code = config.code,
            // A published invite outlives the process. Restore the local secret too, otherwise
            // the QR comes back after a restart with an empty password underneath it.
            password = config.password,
            endpoint = transport.endpoint,
            endpoints = transport.endpoints,
            // The host's password stays available for the whole published session, not only on
            // the first screen: becoming PAIRED or restarting must not hide the only copy.
            passwordVisible = config.hosting &&
                config.code.isNotBlank() &&
                config.password.isNotBlank(),
            outgoingPending = requireStore().outgoingPending(),
            incomingPending = requireStore().inboxCount(),
            // Do not erase a real error every time a library observer calls init().
        )
        // Keep the connection alive without opening the settings screen. Both devices poll the
        // relay and each other's mailbox, so replies flow in either direction after a restart.
        if (config.peers.isNotEmpty() || config.code.isNotBlank()) {
            transport.relayUrl = effectiveRelayUrl()
            transport.start()
            // A background worker only needs one bounded cycle; leaving these loops alive would
            // keep the process syncing after the worker finished, even when no events are coming.
            if (startLoops) {
                if (collector?.isActive != true) watchMessages()
                ensureRelayLoop()
                ensurePollLoop()
                ensureSyncLoop()
            }
            // The listening port is ephemeral, so after a reboot both peers hold stale addresses.
            // Re-announce on every init (including worker cycles): a paired peer only merges these
            // LAN hints and never treats them as proof of identity.
            if (phase == DeviceSyncPhase.PAIRED && config.code.isNotBlank() && networkAllowed()) {
                transport.broadcast(
                    DevicePairingMessage(
                        type = "OFFER",
                        from = config.deviceId,
                        deviceName = localDeviceLabel(),
                        deviceModel = localDeviceLabel(),
                        variant = localDeviceSyncVariant(),
                        crossPolicy = config.crossVersionDirection.name,
                        endpoint = transport.endpoint,
                        endpoints = transport.endpoints,
                        code = config.code,
                        relayUrl = effectiveRelayUrl(),
                    ),
                )
            }
            // 0.1.60 category-state migration discards legacy plain-name states. Re-seed a typed
            // baseline once, without emitting CREATE/DELETE ops, so receivers stop getting cross-kind
            // folder leaks and local observers can publish the correct typed state on next change.
            if (categoryStatesMigrated && phase == DeviceSyncPhase.PAIRED) {
                recordLocalChanges()
            }
        }
        if (startLoops &&
            (
                phase == DeviceSyncPhase.JOIN_WAITING_PASSWORD ||
                    phase == DeviceSyncPhase.JOIN_WAITING_ACK
                ) &&
            joinRetryJob?.isActive != true
        ) {
            launchJoinRetryLoop(requireNotNull(joinTarget))
        }
    }

    suspend fun startHost(context: Context, relayUrl: String = "") {
        init(context)
        val suppliedRelay = relayUrl.trim().takeIf { it.isNotEmpty() }
        val normalizedRelay = if (suppliedRelay == null) {
            config.relayUrl
        } else {
            storedDeviceSyncRelayUrl(suppliedRelay) ?: run {
                _state.value = _state.value.copy(error = RELAY_URL_INVALID)
                return
            }
        }
        stop()
        // A new code invalidates every old peer. Keeping them made "wait for ACK from all peers"
        // impossible and left thousands of events pending forever.
        config.peers.forEach { requireStore().forgetPeer(it.deviceId) }
        config = config.copy(
            code = DevicePairing.newCode(),
            password = DevicePairing.newPassword(),
            relayUrl = normalizedRelay,
            peers = emptyList(),
            hosting = true,
            joinTarget = null,
            // A published session is new: old ciphertext must not prove this handshake.
            verifyAckSentAt = 0L,
            verifyAckNonce = "",
            verifyAckNonces = emptyList(),
        )
        requireStore().saveConfig(config)
        key = DeviceSyncCrypto.deriveKey(config.code, config.password)
        transport.relayUrl = effectiveRelayUrl()
        transport.start()
        joinTarget = null
        confirmedCandidates = emptySet()
        _state.value = _state.value.copy(
            // The secret is already on this device; waiting for an inbound CODE_CONFIRM
            // to reveal it created a deadlock on NAT/WSA networks.
            phase = DeviceSyncPhase.HOST_PASSWORD_READY,
            hosting = true,
            code = config.code,
            password = config.password,
            passwordVisible = true,
            endpoint = transport.endpoint,
            endpoints = transport.endpoints,
            relayUrl = config.relayUrl,
            networkMode = config.networkMode,
            candidates = emptyList(),
            confirmedCandidates = emptySet(),
            joinConfirmed = false,
            peers = emptyList(),
            outgoingPending = 0,
            incomingPending = 0,
            error = null,
            lastDelivery = DeviceSyncDelivery.NONE,
            linkCheck = DeviceSyncLinkCheck.IDLE,
        )
        watchMessages()
        backgroundJobs = listOf(
            scope.launch {
                while (isActive) {
                    if (networkAllowed()) {
                        transport.broadcast(
                            DevicePairingMessage(
                                type = "OFFER",
                                from = config.deviceId,
                                deviceName = localDeviceLabel(),
                                deviceModel = localDeviceLabel(),
                                variant = localDeviceSyncVariant(),
                                crossPolicy = config.crossVersionDirection.name,
                                endpoint = transport.endpoint,
                                endpoints = transport.endpoints,
                                code = config.code,
                                relayUrl = effectiveRelayUrl(),
                            ),
                        )
                    }
                    delay(3_000L)
                }
            },
        )
        ensureRelayLoop()
        ensurePollLoop()
        ensureSyncLoop()
    }

    suspend fun startJoin(context: Context, target: DevicePairingMessage) {
        startJoinWithInvite(
            context,
            DevicePairingQr(
                code = target.code,
                deviceId = target.from,
                name = target.deviceName,
                model = target.deviceModel,
                variant = target.variant,
                crossPolicy = target.crossPolicy,
                endpoint = target.endpoint,
                endpoints = target.endpoints,
                relayUrl = target.relayUrl,
            ),
        )
    }

    /**
     * The second device only pastes the link/QR payload shown by the first one.
     * Confirmation is sent straight to the endpoint (or relay) inside the link,
     * so it no longer depends on LAN broadcasts reaching the other device.
     */
    suspend fun startJoinWithInvite(context: Context, invite: DevicePairingQr) {
        init(context)
        stop()
        // Never trust an insecure/invalid relay carried by an invite; LAN still works without it.
        // A blank relay in the invite means the host's own BYOW relay is private: keep our own.
        val invitedRelay = resolveInvitedRelayUrl(invite.relayUrl, config.relayUrl)
        // Remember the relay and the unfinished join: without them the joiner loses the only path
        // to the host and is dumped back to the code screen after a restart.
        config.peers.filter { it.code != invite.code }.forEach { requireStore().forgetPeer(it.deviceId) }
        config = config.copy(
            code = invite.code,
            relayUrl = invitedRelay,
            peers = config.peers.filter { it.code == invite.code },
            hosting = false,
            password = "",
            // A joiner never sends VERIFY_ACK; a leftover timestamp from a previous host session
            // would let unrelated ciphertext claim a handshake that never happened here.
            verifyAckSentAt = 0L,
            verifyAckNonce = "",
            verifyAckNonces = emptyList(),
        )
        requireStore().saveConfig(config)
        // Use the relay carried by the invite (and only in Any network mode): a stale local own
        // relay would send the confirmation to a mailbox the host is not polling. A blank or
        // integrated one falls back to the integrated relay automatically.
        transport.relayUrl = effectiveRelayUrl()
        transport.start()
        joinEndpoints = (invite.endpoints + invite.endpoint)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        joinTarget = DevicePairingMessage(
            type = "OFFER",
            from = invite.deviceId,
            deviceName = invite.name,
            deviceModel = invite.model,
            variant = invite.variant,
            crossPolicy = invite.crossPolicy,
            endpoint = invite.endpoint,
            endpoints = joinEndpoints,
            code = invite.code,
            relayUrl = invitedRelay,
        )
        config = config.copy(joinTarget = joinTarget)
        requireStore().saveConfig(config)
        key = null
        _state.value = _state.value.copy(
            phase = DeviceSyncPhase.JOIN_WAITING_PASSWORD,
            hosting = false,
            code = invite.code,
            password = "",
            passwordVisible = false,
            endpoint = transport.endpoint,
            endpoints = joinEndpoints,
            relayUrl = config.relayUrl,
            networkMode = config.networkMode,
            candidates = emptyList(),
            confirmedCandidates = emptySet(),
            joinConfirmed = false,
            peers = config.peers,
            outgoingPending = requireStore().outgoingPending(),
            incomingPending = requireStore().inboxCount(),
            error = null,
            lastDelivery = DeviceSyncDelivery.NONE,
            linkCheck = DeviceSyncLinkCheck.IDLE,
        )
        watchMessages()
        val target = requireNotNull(joinTarget)
        sendPairing(target, "CODE_CONFIRM")
        // The invite endpoint can be unreachable (different networks, virtual adapters, sleep).
        // Keep asking until the host confirms, and keep polling the relay for CONFIRM/VERIFY_ACK.
        launchJoinRetryLoop(target)
        // CONFIRM / VERIFY_ACK / ACK can be queued by the host when it cannot open a
        // connection back to us (WSA, NAT, firewall). Collect them over our own connection.
        // stop() cancelled the previous relay job, so the joiner must restart it here too.
        ensurePollLoop()
        ensureRelayLoop()
        ensureSyncLoop()
    }

    /** The password is local state; no inbound confirmation is allowed to hide it again. */
    fun confirmCandidates(ids: Set<String>) {
        confirmedCandidates = ids
        _state.value = _state.value.copy(
            phase = DeviceSyncPhase.HOST_PASSWORD_READY,
            passwordVisible = true,
            confirmedCandidates = ids,
        )
        ids.forEach { id ->
            val candidate = _state.value.candidates.firstOrNull { it.from == id } ?: return@forEach
            scope.launch { sendPairing(candidate.copy(to = id, confirmed = true), "CONFIRM") }
        }
    }

    /** Fallback for when the join request never arrives: the password is the real secret. */
    fun revealPassword() {
        if (!config.hosting || config.code.isBlank() || config.password.isBlank()) return
        _state.value = _state.value.copy(
            phase = if (_state.value.phase == DeviceSyncPhase.HOST_WAITING) {
                DeviceSyncPhase.HOST_PASSWORD_READY
            } else {
                _state.value.phase
            },
            password = config.password,
            passwordVisible = true,
            hosting = true,
        )
    }

    /**
     * Abandon a half-finished join. Without this the persisted JOIN_WAITING_PASSWORD kept the QR
     * button disabled and only accepted the old password, with no way back except private files.
     */
    suspend fun cancelJoin() {
        val abandoned = joinTarget
        stop()
        joinTarget = null
        pendingVerify = null
        // Remove only the unverified peer created for this invite; a real link must survive.
        config.peers
            .filter { it.code == abandoned?.code && !it.isVerifiedFor(config.code) }
            .forEach { requireStore().forgetPeer(it.deviceId) }
        config = requireStore().loadConfig()
        val verified = config.peers.any { it.isVerifiedFor(config.code) }
        if (!verified) {
            key = null
            config = config.copy(joinTarget = null, password = "", hosting = false, code = "")
        } else {
            config = config.copy(joinTarget = null)
        }
        requireStore().saveConfig(config)
        confirmedCandidates = emptySet()
        _state.value = _state.value.copy(
            phase = if (verified) DeviceSyncPhase.PAIRED else DeviceSyncPhase.IDLE,
            hosting = config.hosting,
            code = config.code,
            password = if (verified) config.password else "",
            passwordVisible = verified && config.hosting,
            joinConfirmed = false,
            candidates = emptyList(),
            confirmedCandidates = emptySet(),
            peers = config.peers,
            error = null,
            lastDelivery = DeviceSyncDelivery.NONE,
            linkCheck = DeviceSyncLinkCheck.IDLE,
        )
    }

    suspend fun submitPassword(password: String) {
        val target = joinTarget ?: return
        val normalized = password.trim().uppercase()
        if (normalized.length != 10 || normalized.any { !DevicePairing.isPasswordChar(it) }) {
            _state.value = _state.value.copy(error = PASSWORD_INVALID_FORMAT)
            return
        }
        _state.value = _state.value.copy(passwordBusy = true, error = null)
        try {
            key = DeviceSyncCrypto.deriveKey(target.code, normalized)
            // Keep the secret in app-private storage so a restart can derive the key again. It is
            // never sent over the network and never added to the QR/invite.
            config = config.copy(
                code = target.code,
                password = normalized,
                hosting = false,
                joinTarget = target,
            )
            requireStore().saveConfig(config)
            // Keep the QR identity from the moment the secret is entered. Before #43 this was
            // done optimistically; removing it left WSA with an empty "unknown device" peer when
            // VERIFY_ACK lacked the host name/model. The peer is still UNVERIFIED at this point.
            persistJoinerPeer(target, verified = false)
            val message = buildVerifyMessage(target)
            pendingVerify = message
            val result = sendEncrypted(target, message)
            // Being linked is proven by the host decrypting VERIFY and replying VERIFY_ACK. A
            // transport success (or a local mailbox queue) is not proof and must not finish pairing.
            _state.value = _state.value.copy(
                phase = DeviceSyncPhase.JOIN_WAITING_ACK,
                error = when {
                    !networkAllowed() -> WAITING_WIFI
                    result == DeviceSyncDelivery.MAILBOX -> MAILBOX_QUEUED
                    result == DeviceSyncDelivery.TOO_LARGE -> MESSAGE_TOO_LARGE
                    result == DeviceSyncDelivery.FAILED -> NO_PATH_ERROR
                    else -> null
                },
            )
            // Changes made while waiting for VERIFY_ACK must still be queued: with no peer the
            // outbox was frozen and nothing ever reached the host.
            scope.launch { recordLocalChanges() }
        } finally {
            _state.value = _state.value.copy(passwordBusy = false)
        }
    }

    /**
     * HMAC over one step of the handshake. A blank MAC is accepted only from a pre-0.1.57 peer:
     * its ciphertext is still AEAD-authenticated, and requiring the new field would break a rolling
     * update between devices that have not both been upgraded yet.
     */
    private fun handshakeMacValid(message: DeviceSyncMessage, vararg parts: String): Boolean {
        if (message.verifyMac.isBlank()) return true
        val activeKey = key ?: return false
        return DeviceSyncCrypto.verifyTranscriptMac(activeKey, message.verifyMac, *parts)
    }

    /** Like [handshakeMacValid], but any nonce from a still-open handshake may be the right one. */
    private fun handshakeMacValidAny(
        message: DeviceSyncMessage,
        candidates: Collection<String>,
        vararg parts: String,
    ): Boolean {
        if (message.verifyMac.isBlank()) return true
        val activeKey = key ?: return false
        return DeviceSyncCrypto.verifyTranscriptMacAny(
            activeKey,
            message.verifyMac,
            candidates,
            *parts,
        )
    }

    private fun handshakeMac(type: String, vararg parts: String): String =
        key?.let { DeviceSyncCrypto.transcriptMac(it, type, *parts) }.orEmpty()

    private fun buildVerifyMessage(target: DevicePairingMessage): DeviceSyncMessage {
        val nonce = UUID.randomUUID().toString()
        val from = config.deviceId
        val to = target.from
        return DeviceSyncMessage(
            type = "VERIFY",
            from = from,
            to = to,
            deviceName = localDeviceLabel(),
            deviceModel = localDeviceLabel(),
            variant = localDeviceSyncVariant(),
            crossPolicy = config.crossVersionDirection.name,
            endpoint = transport.endpoint,
            endpoints = transport.endpoints,
            verifyNonce = nonce,
            verifyMac = handshakeMac("VERIFY", config.code, from, to, nonce),
        )
    }

    private suspend fun persistJoinerPeer(target: DevicePairingMessage, verified: Boolean) {
        upsertPeer(
            deviceId = target.from,
            name = target.deviceName,
            model = target.deviceModel,
            variant = target.variant,
            crossPolicy = target.crossPolicy,
            endpoint = target.endpoint,
            endpoints = target.endpoints,
            verified = verified,
        )
    }

    /**
     * One reconciliation point for every authenticated peer update. Identity from the invite or a
     * VERIFY message repairs the empty name/model that a bare VERIFY_ACK used to leave behind, and
     * `verifiedAt` is only set by a message that proves the other side finished the handshake.
     */
    private suspend fun upsertPeer(
        deviceId: String,
        name: String,
        model: String,
        endpoint: String,
        endpoints: List<String>,
        variant: String = "",
        crossPolicy: String = "",
        verified: Boolean = false,
    ): DeviceSyncPeer? {
        if (deviceId.isBlank()) return null
        val now = System.currentTimeMillis()
        val peers = requireStore().loadConfig().peers.toMutableList()
        val index = peers.indexOfFirst { it.deviceId == deviceId }
        val old = if (index >= 0) {
            peers[index]
        } else {
            DeviceSyncPeer(
                deviceId = deviceId,
                name = "",
                model = "",
                endpoint = "",
                code = config.code,
                trustedAt = now,
                lastSeen = now,
            )
        }
        val merged = (old.endpoints + endpoints + endpoint)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val updated = old.copy(
            name = name.ifBlank { old.name },
            model = model.ifBlank { old.model },
            endpoint = endpoint.ifBlank { old.endpoint },
            endpoints = merged.ifEmpty { old.endpoints },
            code = config.code.ifBlank { old.code },
            variant = variant.ifBlank { old.variant },
            crossPolicy = crossPolicy.ifBlank { old.crossPolicy },
            trustedAt = if (old.trustedAt > 0L) old.trustedAt else now,
            lastSeen = now,
            verifiedAt = if (verified) {
                maxOf(old.verifiedAt, now)
            } else {
                old.verifiedAt
            },
        )
        if (index >= 0) peers[index] = updated else peers += updated
        config = config.copy(peers = peers)
        requireStore().saveConfig(config)
        _state.value = _state.value.copy(peers = peers)
        // A newly verified device must receive the current settings baseline without waiting
        // for the next local edit. Re-offer all syncable settings once the link is proven.
        if (verified && old.verifiedAt <= 0L && config.code.isNotBlank()) {
            reemitSyncableSettings()
        }
        return updated
    }

    /** Only peers from the current session may send or block pruning. */
    private fun activePeers(peers: List<DeviceSyncPeer>): List<DeviceSyncPeer> =
        if (config.code.isBlank()) peers else peers.filter { it.code == config.code }

    private fun isCrossVersionPeer(peer: DeviceSyncPeer): Boolean =
        isCrossVersionPair(localDeviceSyncVariant(), peer.variant)

    private fun incomingEventsAllowed(peerId: String): Boolean {
        val peer = config.peers.firstOrNull { it.deviceId == peerId } ?: return true
        return crossVersionIncomingAllowed(
            localVariant = localDeviceSyncVariant(),
            localPolicy = config.crossVersionDirection,
            peerVariant = peer.variant,
            peerPolicyValue = peer.crossPolicy,
        )
    }

    /** Unauthenticated LAN hint: update addresses only, never trust, identity or presence. */
    private suspend fun refreshPeerEndpoints(message: DevicePairingMessage) {
        if (message.from.isBlank() || message.code != config.code) return
        val peers = requireStore().loadConfig().peers.toMutableList()
        val index = peers.indexOfFirst { it.deviceId == message.from && it.code == config.code }
        if (index < 0) return
        val old = peers[index]
        val merged = (old.endpoints + message.endpoints + message.endpoint)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        if (merged == old.endpoints && message.endpoint.ifBlank { old.endpoint } == old.endpoint) return
        peers[index] = old.copy(
            endpoint = message.endpoint.ifBlank { old.endpoint },
            endpoints = merged.ifEmpty { old.endpoints },
        )
        config = config.copy(peers = peers)
        requireStore().saveConfig(config)
        _state.value = _state.value.copy(peers = peers)
    }

    /** UI entry point: drains first, then scans and pumps in that order without blocking either. */
    suspend fun syncNowManually() = runManualSync(includeCrossVersion = true)

    private suspend fun runManualSync(includeCrossVersion: Boolean) {
        _state.value = _state.value.copy(syncBusy = true, error = null)
        try {
            runCatching { drainInbox() }
            recordLocalChanges()
            syncNowInternal(includeCrossVersion)
        } finally {
            _state.value = _state.value.copy(syncBusy = false)
        }
    }

    suspend fun syncNow() = syncNowInternal(includeCrossVersion = config.crossVersionAutoSync)

    private suspend fun syncNowInternal(includeCrossVersion: Boolean) = withContext(Dispatchers.IO) {
        if (!networkAllowed()) {
            _state.value = _state.value.copy(lastDelivery = DeviceSyncDelivery.NONE, error = WAITING_WIFI)
            return@withContext
        }
        outboundMutex.withLock {
            if (key == null) return@withLock
            val allPeers = activePeers(requireStore().loadConfig().peers)
            if (allPeers.isEmpty()) return@withLock
            // A manual session started while automatic cross-version sync is off must still get
            // its START_ACK/END_ACK delivered by the ordinary loops, so follow open sessions.
            val peers = if (includeCrossVersion) {
                allPeers
            } else {
                allPeers.filter { !isCrossVersionPeer(it) || sessions.containsKey(it.deviceId) }
            }
            if (peers.isEmpty()) {
                refreshCounts(allPeers)
                return@withLock
            }
            // Never let the previous cycle's transport leak into the current UI state.
            _state.value = _state.value.copy(lastDelivery = DeviceSyncDelivery.NONE)
            val results = mutableListOf<DeviceSyncDelivery>()
            val now = System.currentTimeMillis()
            peers.forEach { peer ->
                val target = peer.toPairingTarget()
                when (sessions[peer.deviceId]?.state) {
                    null -> {
                        // Nothing to say means no session at all: no heartbeat, no periodic probe.
                        if (!DeviceSyncSessionRules.canOpen(
                                now,
                                sessionCooldown[peer.deviceId] ?: 0L,
                                _state.value.linkCheck == DeviceSyncLinkCheck.FAILED,
                            )
                        ) {
                            return@forEach
                        }
                        if (requireStore().pendingAcks(peer.deviceId, 1).isEmpty() &&
                            !requireStore().hasOutboundForPeer(peer.deviceId)
                        ) {
                            return@forEach
                        }
                        val legacy = peer.deviceId in legacyPeers
                        val session = SyncSession(
                            id = UUID.randomUUID().toString(),
                            lastSentAt = now,
                            legacy = legacy,
                        )
                        sessions[peer.deviceId] = session
                        session.state = if (legacy) SyncSessionState.ACTIVE else SyncSessionState.OPENING
                        // A peer still on an older build never answers SYNC_START. Keep its legacy
                        // event pump instead of freezing the link during a rolling update.
                        if (!legacy) results += sendSessionControl(target, session.id, "SYNC_START", stateDigest())
                    }
                    SyncSessionState.OPENING -> {
                        val session = requireNotNull(sessions[peer.deviceId])
                        if (!DeviceSyncSessionRules.isTimedOut(now, session.lastSentAt)) return@forEach
                        if (DeviceSyncSessionRules.isExhausted(now, session.lastSentAt, session.attempts)) {
                            legacyPeers += peer.deviceId
                            sessions.remove(peer.deviceId)
                            scheduleOutbound()
                            return@forEach
                        }
                        session.attempts++
                        session.lastSentAt = now
                        results += sendSessionControl(target, session.id, "SYNC_START", stateDigest())
                    }
                    SyncSessionState.ACTIVE -> {
                        val session = requireNotNull(sessions[peer.deviceId])
                        if (DeviceSyncSessionRules.isExpired(now, session.startedAt)) {
                            failSession(peer.deviceId, now)
                            return@forEach
                        }
                        var batches = 0
                        var mailboxBatches = 0
                        var remaining = true
                        var queuedThisCycle = false
                        while (
                            batches < MAX_BATCHES_PER_TICK &&
                            remaining &&
                            (
                                !queuedThisCycle ||
                                    (
                                        mailboxBatches < MAX_MAILBOX_BATCHES_PER_CYCLE &&
                                            transport.queuedReplyChars(peer.deviceId) < MAX_MAILBOX_QUEUED_CHARS
                                        )
                                )
                        ) {
                            val events = requireStore().outboxBatchForPeer(
                                peer.deviceId,
                                MAX_EVENTS_PER_BATCH,
                                MAX_CHARS_PER_BATCH,
                            ).filterNot { it.opId in session.sentOpIds }
                            // ACKs ride inside EVENTS instead of competing with them for the
                            // 32-reply mailbox slot. An ACK-only message is one bounded envelope.
                            val acks = requireStore().pendingAcks(peer.deviceId, MAX_ACKS_PER_MESSAGE)
                            remaining = events.isNotEmpty() || acks.isNotEmpty()
                            if (!remaining) break
                            session.sentOpIds += events.map { it.opId }
                            val message = DeviceSyncMessage(
                                type = "EVENTS",
                                from = config.deviceId,
                                to = peer.deviceId,
                                endpoint = transport.endpoint,
                                endpoints = transport.endpoints,
                                sessionId = session.id,
                                events = events,
                                acks = acks,
                                sentAt = now,
                            )
                            val result = sendEncrypted(target, message)
                            results += result
                            if (acks.isNotEmpty() && (result.isDelivered || result == DeviceSyncDelivery.MAILBOX)) {
                                requireStore().removePendingAcks(peer.deviceId, acks)
                            }
                            if (result.isDelivered) {
                                markProgress()
                                batches++
                            } else if (result == DeviceSyncDelivery.MAILBOX) {
                                // Keep queueing in this session while the mailbox budget allows;
                                // the envelopes keep their order and the peer collects them on its
                                // next poll. Close the session when the budget or batch cap is hit.
                                batches++
                                mailboxBatches++
                                queuedThisCycle = true
                            } else {
                                break
                            }
                        }
                        if (!remaining || queuedThisCycle) {
                            if (session.legacy) {
                                sessions.remove(peer.deviceId)
                            } else {
                                session.state = SyncSessionState.CLOSING
                                session.lastSentAt = now
                                session.attempts = 0
                                // The final message carries the last ACKs too, so a quiet peer
                                // does not need another delivery just to receive them.
                                val acks = requireStore().pendingAcks(peer.deviceId, MAX_ACKS_PER_MESSAGE)
                                val result = sendSessionControl(target, session.id, "SYNC_END", stateDigest(), acks)
                                results += result
                                if (acks.isNotEmpty() &&
                                    (result.isDelivered || result == DeviceSyncDelivery.MAILBOX)
                                ) {
                                    requireStore().removePendingAcks(peer.deviceId, acks)
                                }
                            }
                        }
                    }
                    SyncSessionState.CLOSING -> {
                        val session = requireNotNull(sessions[peer.deviceId])
                        if (!DeviceSyncSessionRules.isTimedOut(now, session.lastSentAt)) return@forEach
                        if (DeviceSyncSessionRules.isExhausted(now, session.lastSentAt, session.attempts)) {
                            failSession(peer.deviceId, now)
                            return@forEach
                        }
                        session.attempts++
                        session.lastSentAt = now
                        results += sendSessionControl(target, session.id, "SYNC_END", stateDigest())
                    }
                }
            }
            // Only peers outside the active session need the legacy standalone ACK message. Pass
            // every active peer so a paused cross-version peer does not receive stray ACK traffic.
            flushPendingAcks(allPeers)
            refreshCounts(allPeers)
            val anyDelivered = results.any { it.isDelivered }
            val anyQueued = results.any { it == DeviceSyncDelivery.MAILBOX }
            val anyTooLarge = results.any { it == DeviceSyncDelivery.TOO_LARGE }
            val linked = _state.value.linkCheck == DeviceSyncLinkCheck.OK ||
                _state.value.peers.any { it.isVerifiedFor(config.code) }
            if (anyDelivered) markProgress()
            // A quiet link is not a broken link: with nothing pending we do not even try to send,
            // so "Sin ruta" would be a lie. Only sustained silence while work exists is a death.
            val hasWork = hasPendingWork()
            val stalled = _state.value.linkCheck == DeviceSyncLinkCheck.FAILED ||
                (hasWork && System.currentTimeMillis() - lastProgressAt >= NO_PATH_AFTER_MS)
            _state.value = _state.value.copy(
                lastSyncAt = if (anyDelivered) System.currentTimeMillis() else _state.value.lastSyncAt,
                error = when {
                    !hasWork -> null
                    anyTooLarge -> MESSAGE_TOO_LARGE
                    !stalled -> WAITING_CONFIRMATION
                    anyQueued -> when {
                        linked -> NO_PATH_LINK_OK
                        else -> NO_PATH_ERROR
                    }
                    results.isNotEmpty() -> when {
                        linked -> NO_PATH_LINK_OK
                        else -> NO_PATH_ERROR
                    }
                    else -> WAITING_CONFIRMATION
                },
            )
        }
    }

    private suspend fun sendSessionControl(
        target: DevicePairingMessage,
        sessionId: String,
        type: String,
        digest: String,
        acks: List<String> = emptyList(),
    ): DeviceSyncDelivery = sendEncrypted(
        target,
        DeviceSyncMessage(
            type = type,
            from = config.deviceId,
            to = target.from,
            endpoint = transport.endpoint,
            endpoints = transport.endpoints,
            sessionId = sessionId,
            stateDigest = digest,
            acks = acks,
            sentAt = System.currentTimeMillis(),
        ),
    )

    /** One SHA-256 over the persisted per-entry fingerprints: one tiny event proves equality. */
    private suspend fun stateDigest(): String {
        val canonical = requireStore().loadHashes().toSortedMap().entries
            .joinToString("\n") { (key, hash) -> "$key=$hash" }
        val bytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun failSession(peerId: String, now: Long) {
        sessions.remove(peerId)
        sessionCooldown[peerId] = now + DeviceSyncSessionRules.RETRY_COOLDOWN_MS
    }

    /** True only while a session is open or real work is waiting outside a failure cooldown. */
    private fun activeWork(): Boolean {
        if (sessions.isNotEmpty()) return true
        if (!hasPendingWork()) return false
        val peers = activePeers(config.peers)
        if (peers.isNotEmpty() && !config.crossVersionAutoSync && peers.none { !isCrossVersionPeer(it) }) {
            return false
        }
        val now = System.currentTimeMillis()
        return sessionCooldown.values.none { it > now }
    }

    private fun autoSyncHasPeers(): Boolean {
        val peers = activePeers(config.peers)
        return peers.any { config.crossVersionAutoSync || !isCrossVersionPeer(it) || sessions.containsKey(it.deviceId) }
    }

    /** Pending data, even while a dead link is cooling down: it still drives the error message. */
    private fun hasPendingWork(): Boolean {
        if (sessions.isNotEmpty()) return true
        val ui = _state.value
        return ui.incomingPending > 0 || ui.outgoingPending > 0
    }

    /** Retries ACKs for peers outside the active session; active peers receive them with EVENTS. */
    private suspend fun flushPendingAcks(peers: List<DeviceSyncPeer>) {
        // An ACK can arrive from a peer that is not in config.peers any more (reinstalled device).
        // Iterating only known peers used to leave those buckets forever unsent. Active peers are
        // handled by syncNow(), so sending here as well would double their mailbox traffic.
        val activeIds = peers.map { it.deviceId }.toSet()
        val peerIds = requireStore().pendingAckPeers().minus(activeIds)
        peerIds.forEach { peerId ->
            val ops = requireStore().pendingAcks(peerId, MAX_ACKS_PER_MESSAGE)
            if (ops.isEmpty()) return@forEach
            val peer = peers.firstOrNull { it.deviceId == peerId }
            val target = peer?.toPairingTarget() ?: DevicePairingMessage(
                type = "PEER",
                from = peerId,
                code = config.code,
                relayUrl = effectiveRelayUrl(),
            )
            val result = sendEncrypted(
                target,
                DeviceSyncMessage(
                    type = "ACK",
                    from = config.deviceId,
                    to = peerId,
                    endpoint = transport.endpoint,
                    endpoints = transport.endpoints,
                    acks = ops,
                    sentAt = System.currentTimeMillis(),
                ),
            )
            // A queued ACK is not a confirmed delivery, but the peer polls our mailbox. Keeping it
            // pending forever made every tick resend hundreds of ACKs and drowned the EVENTS batches.
            if (result.isDelivered || result == DeviceSyncDelivery.MAILBOX) {
                requireStore().removePendingAcks(peerId, ops)
            }
        }
    }

    private suspend fun refreshCounts(peers: List<DeviceSyncPeer>) {
        val fresh = requireStore().loadConfig().peers
        _state.value = _state.value.copy(
            peers = fresh,
            outgoingPending = requireStore().outgoingPending(),
            incomingPending = requireStore().inboxCount(),
        )
    }

    /** Coalesced entry point used by library/category observers in [android.app.Application]. */
    fun requestLocalChange(context: Context) {
        // Remote applies trigger local observers; defer that scan until drainInbox finishes so
        // we never diff half-applied state against stale hashes and echo it back.
        if (applyingRemote) {
            deferredLocalChange = true
            deferredLocalContext = context
            return
        }
        if (!scheduled.compareAndSet(false, true)) return
        localChangeJob = scope.launch {
            try {
                delay(350L)
                // Re-hiding private folders on app stop must not resurrect the foreground loops.
                init(context, startLoops = foreground)
                recordLocalChanges()
                // A real change made while the app is closed must re-arm a chain that already
                // expired; touching the activity file alone does not enqueue any WorkManager work.
                if (!foreground) {
                    DeviceSyncBackgroundScheduler.rescheduleIfEnabled(context, force = true)
                }
            } finally {
                scheduled.set(false)
            }
        }
    }

    /** Diffs the local library against the last snapshot and queues only changed entries. */
    suspend fun recordLocalChanges() = withContext(Dispatchers.IO) {
        localMutex.withLock {
            // Never diff the database while drainInbox is applying remote rows. Lock order is
            // always localMutex -> inboxMutex; drainInbox never takes localMutex.
            inboxMutex.withLock inbox@{
                if (activePeers(requireStore().loadConfig().peers).isEmpty()) return@inbox
                // Keep the new revision/category baseline in memory until the queued events are
                // safely on disk; persisting hashes first and crashing would lose those changes.
                val builder = DeviceSyncSnapshotBuilder(
                    requireStore(),
                    config.deviceId,
                    persistLocalState = false,
                    includeDeviceSettings = config.syncDeviceSettings,
                )
                val snapshot = builder.build()
                val hashes = requireStore().loadHashes().toMutableMap()
                val liveKeys = snapshot.entries.map { it.key }.toSet()
                val now = System.currentTimeMillis()
                var changed = false
                val queued = mutableListOf<DeviceSyncEvent>()
                var appliedWatermarks: MutableMap<String, Long>? = null
                var revisionWatermarks: MutableMap<String, Long>? = null
                var authorWatermarks: MutableMap<String, String>? = null
                var watermarksDirty = false

                suspend fun loadedApplied(): MutableMap<String, Long> =
                    appliedWatermarks ?: requireStore().loadApplied().toMutableMap().also {
                        appliedWatermarks = it
                    }

                suspend fun loadedRevisions(): MutableMap<String, Long> =
                    revisionWatermarks ?: requireStore().loadAppliedRevisions().toMutableMap().also {
                        revisionWatermarks = it
                    }

                suspend fun loadedAuthors(): MutableMap<String, String> =
                    authorWatermarks ?: requireStore().loadAppliedAuthors().toMutableMap().also {
                        authorWatermarks = it
                    }

                suspend fun recordLocalGeneration(key: String, revision: Long, updatedAt: Long, author: String) {
                    val applied = loadedApplied()
                    val revisions = loadedRevisions()
                    val authors = loadedAuthors()
                    val comparison = compareDeviceSyncGenerations(
                        revision,
                        updatedAt,
                        author,
                        revisions[key] ?: 0L,
                        applied[key] ?: 0L,
                        authors[key].orEmpty(),
                    )
                    if (comparison >= 0) {
                        applied[key] = updatedAt
                        revisions[key] = revision
                        authors[key] = author
                        watermarksDirty = true
                    }
                }

                snapshot.entries.forEach { entry ->
                    val fingerprint = requireStore().fingerprint(entry)
                    if (hashes[entry.key] != fingerprint) {
                        val baseSeq = ++seq
                        val event = DeviceSyncEvent(
                            opId = UUID.randomUUID().toString(),
                            author = config.deviceId,
                            seq = baseSeq,
                            createdAt = now,
                            revision = snapshot.revision,
                            entry = entry,
                        )
                        val chunks = event.splitForSize(MAX_EVENT_CHARS)
                        chunks.forEachIndexed { index, chunk ->
                            queued += chunk.copy(seq = baseSeq + index)
                        }
                        seq = baseSeq + chunks.lastIndex
                        hashes[entry.key] = fingerprint
                        recordLocalGeneration(entry.key, entry.revision, entry.updatedAt, entry.author)
                        changed = true
                    }
                }
                hashes.keys.minus(liveKeys).forEach { key ->
                    val parts = key.split(":", limit = 3)
                    if (parts.size != 3) return@forEach
                    queued += DeviceSyncEvent(
                        opId = UUID.randomUUID().toString(),
                        author = config.deviceId,
                        seq = ++seq,
                        createdAt = now,
                        revision = snapshot.revision,
                        entry = DeviceSyncEntry(
                            key = key,
                            kind = parts[0],
                            sourceId = parts[1].toLongOrNull() ?: 0L,
                            url = parts[2],
                            deleted = true,
                            updatedAt = now,
                            revision = snapshot.revision,
                            author = config.deviceId,
                        ),
                    )
                    hashes.remove(key)
                    recordLocalGeneration(key, snapshot.revision, now, config.deviceId)
                    changed = true
                }
                val hashesChanged = changed

                val (filters, settingHashes) = DeviceSyncSettings.collect(
                    requireStore().loadSettingHashes(),
                    now,
                    config.syncDeviceSettings,
                )
                filters.forEach { filter ->
                    val applied = loadedApplied()
                    val effectiveUpdatedAt = maxOf(filter.updatedAt, (applied[filter.key] ?: 0L) + 1L)
                    val adjusted = filter.copy(updatedAt = effectiveUpdatedAt)
                    applied[filter.key] = effectiveUpdatedAt
                    watermarksDirty = true
                    queued += DeviceSyncEvent(
                        opId = UUID.randomUUID().toString(),
                        author = config.deviceId,
                        seq = ++seq,
                        createdAt = now,
                        revision = snapshot.revision,
                        filter = adjusted,
                    )
                    changed = true
                }
                // Repos are diffed only when their own "last edited" marker moved. One edit becomes
                // two tiny events (ADD and REMOVE), never a comparison of the whole Explorar section.
                val repoChanges = DeviceSyncRepoCollector(requireStore()).changes(now, config.deviceId)
                if (repoChanges.isNotEmpty()) {
                    DeviceSyncRepoLock.mutex.withLock {
                        val repoMarkers = requireStore().loadRepoMarkers().toMutableMap()
                        repoChanges.forEach { change ->
                            val addOpId = UUID.randomUUID().toString()
                            val removeOpId = UUID.randomUUID().toString()
                            listOf(change.add to addOpId, change.remove to removeOpId).forEach { (delta, opId) ->
                                requireStore().enqueue(
                                    DeviceSyncEvent(
                                        opId = opId,
                                        author = config.deviceId,
                                        seq = ++seq,
                                        createdAt = now,
                                        revision = snapshot.revision,
                                        repoDelta = delta,
                                    ),
                                )
                            }
                            val marker = repoMarkers[change.kind] ?: DeviceSyncRepoMarker()
                            repoMarkers[change.kind] = marker.copy(
                                // An edit made while an older generation is unconfirmed must not make
                                // us forget its two opIds; ACKs prune each file independently.
                                pendingOpIds = marker.pendingOpIds + listOf(addOpId, removeOpId),
                                pendingEditedAt = maxOf(marker.pendingEditedAt, change.add.lastEditedAt),
                            )
                            changed = true
                        }
                        requireStore().saveRepoMarkers(repoMarkers)
                    }
                }

                snapshot.categoryOps.forEach { op ->
                    queued += DeviceSyncEvent(
                        opId = UUID.randomUUID().toString(),
                        author = op.author.ifBlank { config.deviceId },
                        seq = ++seq,
                        createdAt = now,
                        revision = op.revision,
                        categoryOp = op,
                    )
                    changed = true
                }
                // One batched write for entries, filters and category ops. Repo deltas stay
                // individual because they are tiny and lock their own marker generation.
                if (queued.isNotEmpty()) requireStore().enqueueAll(queued)
                // Record this device's winning generations before refreshing the hash baseline:
                // a peer's older event arriving next must not overwrite these local changes.
                if (watermarksDirty) {
                    appliedWatermarks?.let { requireStore().saveApplied(it) }
                    revisionWatermarks?.let { requireStore().saveAppliedRevisions(it) }
                    authorWatermarks?.let { requireStore().saveAppliedAuthors(it) }
                }
                // Persist the baseline only after every derived event is safely in the outbox.
                if (changed || builder.hasPendingLocalState()) {
                    builder.persistLocalState()
                } else {
                    builder.discardLocalState()
                }
                if (hashesChanged) requireStore().saveHashes(hashes)
                if (filters.isNotEmpty()) requireStore().saveSettingHashes(settingHashes)
                // Superseded generations are redundant state, not lost data. Compact once per scan so
                // a backlog of thousands of deltas cannot grow faster than the receiver applies them.
                if (changed) requireStore().compactOutbox()
                // A new real change is worth one fresh attempt even after a failed link check; the
                // old failure must not freeze pending events forever.
                if (changed && _state.value.linkCheck == DeviceSyncLinkCheck.FAILED) {
                    _state.value = _state.value.copy(linkCheck = DeviceSyncLinkCheck.IDLE)
                }
                refreshCounts(requireStore().loadConfig().peers)
            }
        }
        scheduleOutbound()
    }

    private fun scheduleOutbound() {
        if (!outboundScheduled.compareAndSet(false, true)) return
        scheduledOutboundJob = scope.launch {
            try {
                delay(150L)
                syncNow()
            } finally {
                outboundScheduled.set(false)
            }
        }
    }

    /** Portable device preferences are opt-in per sender; off by default. */
    suspend fun setSyncDeviceSettings(context: Context, enabled: Boolean) {
        init(context)
        config = config.copy(syncDeviceSettings = enabled)
        requireStore().saveConfig(config)
        _state.value = _state.value.copy(syncDeviceSettings = enabled)
        requireStore().saveSettingHashes(emptyMap())
        recordLocalChanges()
    }

    /**
     * Re-offers every currently syncable preference as individual filter events with a fresh
     * timestamp. Used when a device becomes verified so a new peer gets the current settings even
     * though the local hash baseline says nothing changed.
     */
    private suspend fun reemitSyncableSettings() = withContext(Dispatchers.IO) {
        if (activePeers(requireStore().loadConfig().peers).isEmpty()) return@withContext
        localMutex.withLock {
            inboxMutex.withLock {
                val now = System.currentTimeMillis()
                val (filters, hashes) = runCatching {
                    DeviceSyncSettings.snapshot(now, config.syncDeviceSettings)
                }.getOrDefault(emptyList<DeviceSyncFilter>() to emptyMap<String, String>())
                if (filters.isEmpty()) return@withLock
                val revision = requireStore().loadRevision() + 1L
                requireStore().saveRevision(revision)
                val applied = requireStore().loadApplied().toMutableMap()
                val events = mutableListOf<DeviceSyncEvent>()
                filters.forEach { filter ->
                    val effectiveUpdatedAt = maxOf(filter.updatedAt, (applied[filter.key] ?: 0L) + 1L)
                    applied[filter.key] = effectiveUpdatedAt
                    events += DeviceSyncEvent(
                        opId = UUID.randomUUID().toString(),
                        author = config.deviceId,
                        seq = ++seq,
                        createdAt = now,
                        revision = revision,
                        filter = filter.copy(updatedAt = effectiveUpdatedAt),
                    )
                }
                requireStore().enqueueAll(events)
                requireStore().saveApplied(applied)
                val settingHashes = requireStore().loadSettingHashes().toMutableMap()
                settingHashes.putAll(hashes)
                requireStore().saveSettingHashes(settingHashes)
                refreshCounts(requireStore().loadConfig().peers)
            }
        }
        scheduleOutbound()
    }

    /** Network mode: WIFI disables the relay entirely; ANY keeps it as fallback. */
    suspend fun setNetworkMode(context: Context, mode: DeviceSyncNetworkMode) {
        init(context)
        if (config.networkMode == mode && config.networkModeChosen) return
        config = config.copy(networkMode = mode, networkModeChosen = true)
        requireStore().saveConfig(config)
        transport.relayUrl = effectiveRelayUrl()
        clearRelayNotice()
        _state.value = _state.value.copy(
            networkMode = mode,
            error = if (_state.value.error == RELAY_URL_INVALID) null else _state.value.error,
            linkCheck = DeviceSyncLinkCheck.IDLE,
        )
        scheduleOutbound()
    }

    /**
     * Saves the optional own relay base URL. Returns false when the URL is invalid (or http:// in
     * a release build). Blank clears it and returns to the integrated relay. In WIFI mode the URL
     * is stored for later but never used.
     */
    suspend fun setRelayUrl(context: Context, url: String): Boolean {
        init(context)
        val normalized = storedDeviceSyncRelayUrl(url) ?: run {
            _state.value = _state.value.copy(error = RELAY_URL_INVALID)
            return false
        }
        config = config.copy(relayUrl = normalized)
        requireStore().saveConfig(config)
        transport.relayUrl = effectiveRelayUrl()
        clearRelayNotice()
        _state.value = _state.value.copy(
            relayUrl = normalized,
            error = if (_state.value.error == RELAY_URL_INVALID) null else _state.value.error,
        )
        scheduleOutbound()
        return true
    }

    private fun effectiveRelayUrl(): String =
        effectiveDeviceSyncRelayUrl(config.networkMode, config.relayUrl)

    private fun relayForTarget(target: DevicePairingMessage): String {
        if (config.networkMode != DeviceSyncNetworkMode.ANY) return ""
        val fromTarget = normalizeDeviceSyncRelayUrl(target.relayUrl).orEmpty()
        return fromTarget.ifBlank { effectiveRelayUrl() }
    }

    /** The app is in the foreground; only then may engine loops keep running between worker cycles. */
    fun setForeground(active: Boolean) {
        foreground = active
        if (active) {
            // Opening the app resumes everything; the background watchdog is no longer needed.
            backgroundGuardJob?.cancel()
            backgroundGuardJob = null
        }
    }

    /**
     * Screen off / app background is not a reason to tear down a live link. Keep the encrypted
     * transport, the mailbox/relay pollers, the join retry loop and the outbound/inbound pumps
     * alive: the pumps already slow themselves to [DeviceSyncSessionRules.IDLE_SYNC_MS] when there
     * is nothing to send. Cancelling them here left an outbox with no driver until an inbound
     * message happened to arrive, which is why the link looked dead after locking the screen.
     * A quiet link still expires after the normal idle window via [ensureBackgroundGuard].
     */
    suspend fun pauseForBackground() {
        setForeground(false)
        if (!shouldKeepBackgroundLink()) {
            stop()
            return
        }
        ensureBackgroundGuard()
    }

    private suspend fun shouldKeepBackgroundLink(): Boolean {
        val phase = _state.value.phase
        val pairing = phase == DeviceSyncPhase.HOST_WAITING ||
            phase == DeviceSyncPhase.HOST_PASSWORD_READY ||
            phase == DeviceSyncPhase.JOIN_WAITING_PASSWORD ||
            phase == DeviceSyncPhase.JOIN_WAITING_ACK
        if (pairing) return true
        val pending = (store?.outgoingPending() ?: 0) + (store?.inboxCount() ?: 0)
        if (pending > 0) return true
        // A freshly linked device must answer a change made on the other side right after the
        // screen goes off. After five quiet minutes the watchdog releases the listener.
        return System.currentTimeMillis() - lastProgressAt < DeviceSyncBackgroundScheduler.IDLE_TIMEOUT_MS
    }

    private fun ensureBackgroundGuard() {
        if (backgroundGuardJob?.isActive == true) return
        backgroundGuardJob = scope.launch {
            while (isActive && !foreground) {
                delay(30_000L)
                if (!shouldKeepBackgroundLink()) {
                    stop()
                    break
                }
            }
            backgroundGuardJob = null
        }
    }

    /** Opt-in for syncing while the app is closed. Off by default; the secret never leaves config.json. */
    suspend fun setBackgroundSync(context: Context, enabled: Boolean) {
        init(context)
        config = config.copy(backgroundSync = enabled)
        requireStore().saveConfig(config)
        _state.value = _state.value.copy(backgroundSync = enabled)
        DeviceSyncBackgroundScheduler.rescheduleIfEnabled(context, force = enabled)
    }

    /** Wi-Fi-only is on by default; turning it on also restarts the background quiet window. */
    suspend fun setWifiOnly(context: Context, enabled: Boolean) {
        init(context)
        config = config.copy(wifiOnly = enabled)
        requireStore().saveConfig(config)
        _state.value = _state.value.copy(wifiOnly = enabled, error = null)
        DeviceSyncBackgroundScheduler.rescheduleIfEnabled(context, force = enabled)
        if (enabled && !networkAllowed()) {
            _state.value = _state.value.copy(error = WAITING_WIFI)
        }
    }

    /** Opt-in independent control for automatic Stable <-> Preview sync. Manual sync always works. */
    suspend fun setCrossVersionAutoSync(context: Context, enabled: Boolean) {
        init(context)
        config = config.copy(crossVersionAutoSync = enabled)
        requireStore().saveConfig(config)
        _state.value = _state.value.copy(crossVersionAutoSync = enabled)
        if (enabled) {
            scheduleOutbound()
        }
    }

    suspend fun setCrossVersionDirection(context: Context, direction: DeviceSyncCrossVersionDirection) {
        init(context)
        config = config.copy(crossVersionDirection = direction)
        requireStore().saveConfig(config)
        _state.value = _state.value.copy(crossVersionDirection = direction)
        scheduleOutbound()
    }

    /**
     * One bounded cycle for WorkManager. It polls the mailbox/relay once for ACKs, drains and sends.
     * It deliberately does not start the 2 s/3 s loops: they would outlive the worker and defeat
     * the idle timeout. The transport listener is deliberately left running between cycles: a peer
     * behind NAT (WSA) can only receive by polling our mailbox, and [stop] closes that server and
     * clears the replies we just queued for it. The worker releases the listener when the chain
     * actually expires via [stopBackground].
     */
    internal suspend fun syncOnceForBackground(context: Context) {
        init(context, startLoops = false)
        if (networkAllowed()) {
            runCatching {
                pollHost()
                if (transport.relayUrl.isNotBlank()) pollRelay()
            }
        }
        runManualSync(includeCrossVersion = config.crossVersionAutoSync)
    }

    /**
     * The background chain expired. Only then tear down the listener; never touch the foreground
     * loops when the user has the app open and the worker happens to run an idle cycle.
     */
    internal fun stopBackground() {
        if (!foreground) stop()
    }

    suspend fun forgetPeer(peerId: String) {
        requireStore().forgetPeer(peerId)
        requireStore().confirmRepoDeltas()
        config = requireStore().loadConfig()
        val phase = if (config.peers.isEmpty() && _state.value.phase != DeviceSyncPhase.IDLE) {
            DeviceSyncPhase.IDLE
        } else {
            _state.value.phase
        }
        _state.value = _state.value.copy(
            phase = phase,
            peers = config.peers,
            hosting = config.hosting,
            passwordVisible = config.hosting &&
                config.code.isNotBlank() &&
                config.password.isNotBlank(),
        )
    }

    fun stop() {
        backgroundGuardJob?.cancel()
        backgroundGuardJob = null
        backgroundJobs.forEach { it.cancel() }
        backgroundJobs = emptyList()
        pollJob?.cancel()
        pollJob = null
        relayJob?.cancel()
        relayJob = null
        syncJob?.cancel()
        syncJob = null
        outboundJob?.cancel()
        outboundJob = null
        drainJob?.cancel()
        drainJob = null
        joinRetryJob?.cancel()
        joinRetryJob = null
        scheduledOutboundJob?.cancel()
        scheduledOutboundJob = null
        localChangeJob?.cancel()
        localChangeJob = null
        // Clear the deferred signals after cancelling the active pumps and before cancelling the
        // deferred-scan job, so its finally block cannot re-arm a new job after stop().
        applyingRemote = false
        deferredLocalChange = false
        deferredLocalContext = null
        deferredLocalScanJob?.cancel()
        deferredLocalScanJob = null
        collector?.cancel()
        collector = null
        joinEndpoints = emptyList()
        pendingVerify = null
        pollAckIds = emptyList()
        // A stopped engine must not resume a half-open session with stale port addresses.
        sessions.clear()
        sessionCooldown.clear()
        // A restart is a chance to use the bounded protocol again if the peer was updated too.
        legacyPeers.clear()
        scheduled.set(false)
        outboundScheduled.set(false)
        transport.stop()
        _state.value = _state.value.copy(
            // Never invent a verified link when jobs are cancelled. The next init() decides the
            // phase again from the persisted peers and password.
            passwordVisible = false,
            lastDelivery = DeviceSyncDelivery.NONE,
            linkCheck = DeviceSyncLinkCheck.IDLE,
        )
    }

    /** Serializes backup export with the sync pumps so the captured baseline is consistent. */
    internal suspend fun exportSyncState(context: Context): String? = withContext(Dispatchers.IO) {
        outboundMutex.withLock {
            localMutex.withLock {
                inboxMutex.withLock {
                    DeviceSyncBackup.export(context)
                }
            }
        }
    }

    /** Restores the backup baseline without racing an active drain/scan/send cycle. */
    internal suspend fun importSyncState(context: Context, encoded: String): Boolean =
        withContext(Dispatchers.IO) {
            val restored = outboundMutex.withLock {
                localMutex.withLock {
                    inboxMutex.withLock {
                        DeviceSyncBackup.restore(context, encoded)
                    }
                }
            }
            if (restored && store != null) {
                runCatching { refreshCounts(requireStore().loadConfig().peers) }
            }
            restored
        }

    /**
     * Cancellation is asynchronous: a loop already inside `requireStore()` can finish after
     * `stop()` returned. Tests reset the singleton between cases, so they must wait for every job
     * before replacing its dependencies; otherwise a late exception leaks into the next test.
     */
    internal suspend fun stopAndJoin() {
        val jobs = listOfNotNull(
            collector,
            pollJob,
            relayJob,
            syncJob,
            outboundJob,
            drainJob,
            joinRetryJob,
            scheduledOutboundJob,
            localChangeJob,
            deferredLocalScanJob,
            backgroundGuardJob,
        ) + backgroundJobs
        stop()
        jobs.distinct().forEach { runCatching { it.join() } }
    }

    private fun watchMessages() {
        collector?.cancel()
        collector = scope.launch {
            transport.messages.collect { (path, body) ->
                runCatching { handleMessage(path, body) }
                    .onFailure { _state.value = _state.value.copy(error = it.message) }
            }
        }
    }

    /** Returns false when a message was ignored, so a mailbox is not ACKed as "processed". */
    private suspend fun handleMessage(path: String, body: String): Boolean {
        when (path) {
            "/discovery", "/pairing" -> {
                val message = runCatching { body.toDevicePairingMessage() }.getOrNull() ?: return false
                if (message.from == config.deviceId) return false
                when (message.type) {
                    "OFFER" -> {
                        if (
                            _state.value.phase == DeviceSyncPhase.JOIN_WAITING_PASSWORD &&
                            message.code == joinTarget?.code
                        ) {
                            if (joinTarget?.endpoint.isNullOrBlank()) joinTarget = message
                            // A bare 8-digit code has no host id or app variant either; learn them
                            // from the OFFER.
                            joinTarget?.let { current ->
                                joinTarget = current.copy(
                                    from = current.from.ifBlank { message.from },
                                    variant = current.variant.ifBlank { message.variant },
                                    crossPolicy = current.crossPolicy.ifBlank { message.crossPolicy },
                                )
                            }
                            // A bare 8-digit code has no endpoint; a broadcast OFFER supplies one,
                            // possibly with more addresses than the QR carried.
                            val merged = (joinEndpoints + message.endpoints + message.endpoint)
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .distinct()
                            if (merged.isNotEmpty()) {
                                joinEndpoints = merged
                                joinTarget = joinTarget?.copy(endpoints = merged)
                                _state.value = _state.value.copy(endpoints = merged)
                            }
                            // A bare 8-digit code has no relay either; in Any network mode learn
                            // the host's relay from its broadcast so cross-network pairing works.
                            if (config.networkMode == DeviceSyncNetworkMode.ANY) {
                                val announcedRelay = normalizeDeviceSyncRelayUrl(message.relayUrl).orEmpty()
                                if (announcedRelay.isNotBlank()) {
                                    val learnedRelay = storedDeviceSyncRelayUrl(announcedRelay).orEmpty()
                                    if (config.relayUrl != learnedRelay) {
                                        config = config.copy(relayUrl = learnedRelay)
                                        requireStore().saveConfig(config)
                                        transport.relayUrl = effectiveRelayUrl()
                                        _state.value = _state.value.copy(relayUrl = learnedRelay)
                                    }
                                    joinTarget = joinTarget?.copy(relayUrl = learnedRelay)
                                }
                            }
                        }
                        val current = _state.value.candidates
                        if (current.none { it.from == message.from && it.code == message.code }) {
                            _state.value = _state.value.copy(candidates = current + message)
                        }
                        // A rebooted peer listens on a new ephemeral port. An OFFER is only a LAN
                        // hint: refresh addresses for an already paired device, but never its
                        // identity, verification or lastSeen (only authenticated messages do that).
                        refreshPeerEndpoints(message)
                    }
                    "CODE_CONFIRM" -> {
                        if (message.code != config.code) return false
                        if (message.to.isNotBlank() && message.to != config.deviceId) return false
                        val current = _state.value.candidates
                        if (current.none { it.from == message.from }) {
                            val updated = current + message
                            // First requester is confirmed automatically so the password appears
                            // without an extra tap; further devices can still be selected in the UI.
                            val auto = _state.value.confirmedCandidates.isEmpty()
                            val confirmed = if (auto) setOf(message.from) else _state.value.confirmedCandidates
                            confirmedCandidates = confirmed
                            _state.value = _state.value.copy(
                                candidates = updated,
                                confirmedCandidates = confirmed,
                                phase = if (auto) DeviceSyncPhase.HOST_PASSWORD_READY else _state.value.phase,
                                passwordVisible = auto || _state.value.passwordVisible,
                            )
                            if (auto) {
                                sendPairing(message.copy(to = message.from, confirmed = true), "CONFIRM")
                            }
                        }
                    }
                    "CONFIRM" -> {
                        if (message.code != joinTarget?.code) return false
                        if (message.to.isNotBlank() && message.to != config.deviceId) return false
                        // With a bare 8-digit code there was no endpoint at all; the CONFIRM
                        // message is the first chance to learn where the host actually lives.
                        val merged = (joinEndpoints + message.endpoints + message.endpoint)
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                        if (merged.isNotEmpty()) {
                            joinEndpoints = merged
                            joinTarget?.let { current ->
                                joinTarget = current.copy(
                                    from = current.from.ifBlank { message.from },
                                    variant = current.variant.ifBlank { message.variant },
                                    crossPolicy = current.crossPolicy.ifBlank { message.crossPolicy },
                                    endpoint = message.endpoint.ifBlank { merged.first() },
                                    endpoints = merged,
                                )
                            }
                            _state.value = _state.value.copy(endpoints = merged)
                        }
                        if (config.networkMode == DeviceSyncNetworkMode.ANY) {
                            val announcedRelay = normalizeDeviceSyncRelayUrl(message.relayUrl).orEmpty()
                            if (announcedRelay.isNotBlank()) {
                                val learnedRelay = storedDeviceSyncRelayUrl(announcedRelay).orEmpty()
                                if (config.relayUrl != learnedRelay) {
                                    config = config.copy(relayUrl = learnedRelay)
                                    requireStore().saveConfig(config)
                                    transport.relayUrl = effectiveRelayUrl()
                                    _state.value = _state.value.copy(relayUrl = learnedRelay)
                                }
                                joinTarget = joinTarget?.copy(relayUrl = learnedRelay)
                            }
                        }
                        _state.value = _state.value.copy(joinConfirmed = true, error = null)
                    }
                    "VERIFY_FAILED" -> {
                        // The host could not decrypt VERIFY. Keep the invite, drop only the wrong
                        // secret so the user can retry without pairing from scratch.
                        if (message.code != joinTarget?.code) return false
                        if (message.to.isNotBlank() && message.to != config.deviceId) return false
                        pendingVerify = null
                        key = null
                        config = config.copy(password = "")
                        requireStore().saveConfig(config)
                        _state.value = _state.value.copy(
                            phase = DeviceSyncPhase.JOIN_WAITING_PASSWORD,
                            joinConfirmed = false,
                            error = PASSWORD_REJECTED,
                        )
                    }
                    else -> return false
                }
                return true
            }
            "/sync" -> {
                // Reject an oversized body before Base64/JSON decoding allocates a huge char array.
                if (body.length > MAX_ENVELOPE_CHARS) return false
                val envelope = runCatching { body.toDeviceSyncEnvelope() }.getOrNull() ?: return false
                if (envelope.from == config.deviceId) return false
                if (envelope.to.isNotBlank() && envelope.to != config.deviceId) return false
                // A new session code must not accept ciphertext from an older pairing even if
                // the password happens to be reused.
                if (envelope.code.isNotBlank() && config.code.isNotBlank() && envelope.code != config.code) {
                    return false
                }
                val activeKey = key ?: return false
                val decrypted = runCatching {
                    DeviceSyncCrypto.decrypt(envelope.iv, envelope.ciphertext, activeKey)
                        .toDeviceSyncMessage()
                }
                val message = decrypted.getOrNull()
                if (message == null) {
                    // A wrong password used to be indistinguishable from "offline". Tell the
                    // joiner, without ever echoing the password or the ciphertext.
                    if (
                        envelope.type == "VERIFY" &&
                        envelope.code == config.code &&
                        envelope.from.isNotBlank()
                    ) {
                        // sendPairing addresses the reply to target.from, so the target must be
                        // the joiner, not a message invented with our own id as the sender.
                        val joiner = requireStore().loadConfig().peers
                            .firstOrNull { it.deviceId == envelope.from }?.toPairingTarget()
                            ?: DevicePairingMessage(
                                type = "PEER",
                                from = envelope.from,
                                code = config.code,
                                relayUrl = effectiveRelayUrl(),
                            )
                        sendPairing(joiner, "VERIFY_FAILED")
                    }
                    return false
                }
                if (message.to.isNotBlank() && message.to != config.deviceId) return false
                // Bind each handshake step to this session and both device ids before it can
                // advance trust. The transcript MAC is derived locally from the pairing key, so
                // neither the password nor a verifier chosen by the sender crosses the link.
                val handshakeValid = when (message.type) {
                    "VERIFY" -> handshakeMacValid(
                        message,
                        "VERIFY",
                        config.code,
                        message.from,
                        message.to,
                        message.verifyNonce,
                    )
                    "VERIFY_ACK" -> handshakeMacValid(
                        message,
                        "VERIFY_ACK",
                        config.code,
                        message.from,
                        message.to,
                        message.verifyNonce,
                        pendingVerify?.verifyNonce.orEmpty(),
                    )
                    "VERIFY_ACK_ACK" -> handshakeMacValidAny(
                        message,
                        config.verifyAckNonceCandidates(),
                        "VERIFY_ACK_ACK",
                        config.code,
                        message.from,
                        message.to,
                        message.verifyNonce,
                    )
                    else -> true
                }
                if (!handshakeValid) return false
                rememberPeer(message)
                // ACKs now ride inside EVENTS/HEARTBEAT, but the old standalone ACK type and
                // retransmissions must still prune the outbox. Process them once for every type.
                if (message.acks.isNotEmpty()) {
                    val before = requireStore().outgoingPending()
                    requireStore().acknowledge(message.from, message.acks)
                    // An ACK that actually prunes our outbox is proof the peer is alive, even when
                    // this device's own send attempts currently have no route.
                    if (requireStore().outgoingPending() < before) markProgress()
                    // A repo edit counts as synced only after every active peer ACKed both events.
                    requireStore().confirmRepoDeltas()
                    refreshCounts(requireStore().loadConfig().peers)
                }
                when (message.type) {
                    "VERIFY" -> {
                        // Decrypting VERIFY proves the other side knows the secret, but not that it
                        // received our answer. The old code declared PAIRED here, so the host said
                        // "Vinculado" while the joiner was still waiting for VERIFY_ACK.
                        upsertPeer(
                            deviceId = message.from,
                            name = message.deviceName,
                            model = message.deviceModel,
                            variant = message.variant,
                            crossPolicy = message.crossPolicy,
                            endpoint = message.endpoint,
                            endpoints = message.endpoints,
                            verified = false,
                        )
                        // From now on, ciphertext this peer produced is evidence that it received
                        // our answer. Stored so a restart cannot forget the boundary; clear only
                        // when a brand-new host session is published.
                        val ackNonce = UUID.randomUUID().toString()
                        config = config.rememberVerifyAckNonce(ackNonce).copy(
                            verifyAckSentAt = System.currentTimeMillis(),
                        )
                        requireStore().saveConfig(config)
                        sendEncrypted(
                            DevicePairingMessage(
                                type = "PEER",
                                from = message.from,
                                endpoint = message.endpoint,
                                endpoints = message.endpoints,
                                code = config.code,
                                relayUrl = effectiveRelayUrl(),
                            ),
                            DeviceSyncMessage(
                                type = "VERIFY_ACK",
                                from = config.deviceId,
                                to = message.from,
                                // The joiner used to create a peer with empty name/model because
                                // this answer carried only addresses. Carry our identity too.
                                deviceName = localDeviceLabel(),
                                deviceModel = localDeviceLabel(),
                                endpoint = transport.endpoint,
                                endpoints = transport.endpoints,
                                verifyNonce = ackNonce,
                                verifyMac = handshakeMac(
                                    "VERIFY_ACK",
                                    config.code,
                                    config.deviceId,
                                    message.from,
                                    ackNonce,
                                    message.verifyNonce,
                                ),
                            ),
                        )
                        recordLocalChanges()
                    }
                    "VERIFY_ACK" -> {
                        pendingVerify = null
                        if (joinTarget?.from.isNullOrBlank()) {
                            joinTarget = joinTarget?.copy(from = message.from)
                        }
                        upsertPeer(
                            deviceId = message.from,
                            // A 0.1.43 host sends no identity in VERIFY_ACK; the QR we scanned
                            // still has the name/model the user saw before the regression.
                            name = message.deviceName.ifBlank { joinTarget?.deviceName.orEmpty() },
                            model = message.deviceModel.ifBlank { joinTarget?.deviceModel.orEmpty() },
                            variant = message.variant.ifBlank { joinTarget?.variant.orEmpty() },
                            crossPolicy = message.crossPolicy.ifBlank { joinTarget?.crossPolicy.orEmpty() },
                            endpoint = message.endpoint.ifBlank { joinTarget?.endpoint.orEmpty() },
                            endpoints = message.endpoints.ifEmpty { joinTarget?.endpoints.orEmpty() },
                            verified = true,
                        )
                        config = config.copy(joinTarget = null)
                        requireStore().saveConfig(config)
                        _state.value = _state.value.copy(
                            phase = DeviceSyncPhase.PAIRED,
                            joinConfirmed = true,
                            error = null,
                        )
                        // Tell the host we actually processed its answer. Without this it could
                        // never distinguish "VERIFY decrypted" from "pairing complete".
                        val finalNonce = UUID.randomUUID().toString()
                        // Bound to the nonce we received in VERIFY_ACK; the host keeps every recent
                        // answer nonce so a retried VERIFY cannot make this reply stale.
                        val finalMac = handshakeMac(
                            "VERIFY_ACK_ACK",
                            config.code,
                            config.deviceId,
                            message.from,
                            finalNonce,
                            message.verifyNonce,
                        )
                        sendEncrypted(
                            DevicePairingMessage(
                                type = "PEER",
                                from = message.from,
                                endpoint = message.endpoint.ifBlank { joinTargetEndpoints().firstOrNull() }
                                    .orEmpty(),
                                endpoints = message.endpoints.ifEmpty { joinTargetEndpoints() },
                                code = config.code,
                                relayUrl = effectiveRelayUrl(),
                            ),
                            DeviceSyncMessage(
                                type = "VERIFY_ACK_ACK",
                                from = config.deviceId,
                                to = message.from,
                                deviceName = localDeviceLabel(),
                                deviceModel = localDeviceLabel(),
                                endpoint = transport.endpoint,
                                endpoints = transport.endpoints,
                                verifyNonce = finalNonce,
                                verifyMac = finalMac,
                            ),
                        )
                        recordLocalChanges()
                    }
                    "VERIFY_ACK_ACK" -> {
                        upsertPeer(
                            deviceId = message.from,
                            name = message.deviceName,
                            model = message.deviceModel,
                            variant = message.variant,
                            crossPolicy = message.crossPolicy,
                            endpoint = message.endpoint,
                            endpoints = message.endpoints,
                            verified = true,
                        )
                        _state.value = _state.value.copy(phase = DeviceSyncPhase.PAIRED, error = null)
                    }
                    "SYNC_START" -> {
                        // First handshake of a bounded exchange. The digest is the comparison
                        // event: two devices that were already in sync answer "matches" and skip
                        // the delta replay entirely.
                        val digest = stateDigest()
                        sendEncrypted(
                            DevicePairingMessage(
                                type = "PEER",
                                from = message.from,
                                endpoint = message.endpoint,
                                endpoints = message.endpoints,
                                code = config.code,
                                relayUrl = effectiveRelayUrl(),
                            ),
                            DeviceSyncMessage(
                                type = "SYNC_START_ACK",
                                from = config.deviceId,
                                to = message.from,
                                endpoint = transport.endpoint,
                                endpoints = transport.endpoints,
                                sessionId = message.sessionId,
                                stateDigest = digest,
                                stateMatches = digest == message.stateDigest,
                                sentAt = System.currentTimeMillis(),
                            ),
                        )
                        // This device may have its own changes: its session opens on the next tick.
                        scheduleOutbound()
                    }
                    "SYNC_START_ACK" -> {
                        val session = sessions[message.from]
                        if (session != null &&
                            session.id == message.sessionId &&
                            session.state == SyncSessionState.OPENING
                        ) {
                            session.state = SyncSessionState.ACTIVE
                            session.peerDigest = message.stateDigest
                            session.stateMatches = message.stateMatches
                            markProgress()
                            scheduleOutbound()
                        }
                    }
                    "SYNC_END" -> {
                        // Apply before confirming: END_ACK is the "comprobado" the sender waits
                        // for, so it must never be sent ahead of the data it certifies. A mailbox
                        // session can carry several EVENTS batches, so drain until the inbox is
                        // empty instead of certifying a partial 128-event state.
                        runCatching { drainInboxFully() }
                        val digest = stateDigest()
                        // Confirmation and the ACKs for what we just applied ride together, so a
                        // one-way exchange does not need a second session just to deliver them.
                        val acks = requireStore().pendingAcks(message.from, MAX_ACKS_PER_MESSAGE)
                        val result = sendEncrypted(
                            DevicePairingMessage(
                                type = "PEER",
                                from = message.from,
                                endpoint = message.endpoint,
                                endpoints = message.endpoints,
                                code = config.code,
                                relayUrl = effectiveRelayUrl(),
                            ),
                            DeviceSyncMessage(
                                type = "SYNC_END_ACK",
                                from = config.deviceId,
                                to = message.from,
                                endpoint = transport.endpoint,
                                endpoints = transport.endpoints,
                                sessionId = message.sessionId,
                                stateDigest = digest,
                                sessionVerified = digest == message.stateDigest,
                                acks = acks,
                                sentAt = System.currentTimeMillis(),
                            ),
                        )
                        if (acks.isNotEmpty() && (result.isDelivered || result == DeviceSyncDelivery.MAILBOX)) {
                            requireStore().removePendingAcks(message.from, acks)
                        }
                        refreshCounts(requireStore().loadConfig().peers)
                    }
                    "SYNC_END_ACK" -> {
                        val session = sessions[message.from]
                        if (session != null && session.id == message.sessionId) {
                            sessions.remove(message.from)
                            markProgress()
                            refreshCounts(requireStore().loadConfig().peers)
                        }
                    }
                    "EVENTS" -> {
                        // Persist first, apply in bounded chunks on the next sync tick. This keeps
                        // the "Changes to receive" counter visible and means a crash mid-apply
                        // cannot lose remote changes.
                        if (incomingEventsAllowed(message.from)) {
                            requireStore().enqueueIncoming(message.from, message.events)
                            refreshCounts(requireStore().loadConfig().peers)
                            scheduleInboxDrain()
                        } else {
                            // The Stable/Preview direction policy forbids this flow. ACK the events
                            // anyway: ignoring them silently would leave the sender's outbox
                            // pending forever.
                            val dropped = message.events.map { it.opId }
                            if (dropped.isNotEmpty()) {
                                requireStore().addPendingAcks(message.from, dropped)
                                markProgress()
                                scheduleOutbound()
                            }
                            refreshCounts(requireStore().loadConfig().peers)
                        }
                    }
                    "ACK" -> Unit
                    "HEARTBEAT" -> {
                        // Answer so the sender can verify the link instead of trusting lastSyncAt.
                        sendEncrypted(
                            DevicePairingMessage(
                                type = "PEER",
                                from = message.from,
                                endpoint = message.endpoint,
                                endpoints = message.endpoints,
                                code = config.code,
                                relayUrl = effectiveRelayUrl(),
                            ),
                            DeviceSyncMessage(
                                type = "HEARTBEAT_ACK",
                                from = config.deviceId,
                                to = message.from,
                                endpoint = transport.endpoint,
                                endpoints = transport.endpoints,
                            ),
                        )
                    }
                    "HEARTBEAT_ACK" -> Unit
                    else -> return false
                }
                return true
            }
            else -> return false
        }
    }

    /** Refresh addresses, identity and presence from an authenticated message: ports change. */
    private suspend fun rememberPeer(message: DeviceSyncMessage) {
        if (message.from.isBlank()) return
        // VERIFY_ACK_ACK is explicit proof. A legacy joiner that never sends it is accepted only
        // when its ciphertext was produced after we sent VERIFY_ACK. Accepting an early EVENTS
        // made the host claim "Vinculado" while the joiner was still waiting for that answer.
        val postAckMessage = message.type in setOf(
            "EVENTS",
            "ACK",
            "HEARTBEAT",
            "HEARTBEAT_ACK",
            "SYNC_START",
            "SYNC_START_ACK",
            "SYNC_END",
            "SYNC_END_ACK",
        ) &&
            config.verifyAckSentAt > 0L &&
            message.sentAt >= config.verifyAckSentAt
        val provesHandshake = message.type == "VERIFY_ACK_ACK" || postAckMessage
        upsertPeer(
            deviceId = message.from,
            name = message.deviceName,
            model = message.deviceModel,
            variant = message.variant,
            crossPolicy = message.crossPolicy,
            endpoint = message.endpoint,
            endpoints = message.endpoints,
            verified = provesHandshake,
        )
        // Only real traffic counts as progress. A heartbeat or a session control answer proves
        // liveness for the UI, but must not keep an otherwise dead link "fresh" forever.
        val realProgress = when (message.type) {
            "EVENTS" -> message.events.isNotEmpty()
            "ACK" -> message.acks.isNotEmpty()
            "SYNC_START", "SYNC_END" -> true
            else -> false
        }
        if (realProgress) markProgress()
        if (_state.value.linkCheck == DeviceSyncLinkCheck.FAILED) {
            _state.value = _state.value.copy(linkCheck = DeviceSyncLinkCheck.OK)
        }
    }

    private fun joinTargetEndpoints(): List<String> =
        (joinTarget?.endpoints.orEmpty() + joinTarget?.endpoint.orEmpty())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

    /** Build.MODEL is a platform field: it can be null on unusual ROMs and in JVM tests. */
    private fun localDeviceLabel(): String = Build.MODEL.orEmpty().ifBlank { config.deviceId }

    /** One collector for queued host replies, regardless of who started the session. */
    private fun ensurePollLoop() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                pollHost()
                delay(DeviceSyncSessionRules.pollDelay(activeWork()))
            }
        }
    }

    /** The relay is a shared mailbox; both devices must keep polling it, also after a restart. */
    private fun ensureRelayLoop() {
        if (relayJob?.isActive == true) return
        relayJob = scope.launch {
            while (isActive) {
                pollRelay()
                delay(DeviceSyncSessionRules.pollDelay(activeWork()))
            }
        }
    }

    /**
     * Keeps CODE_CONFIRM and VERIFY alive. The target is read live so endpoints learned from an
     * OFFER or CONFIRM are used by later retries instead of a copy taken at pairing time.
     */
    private fun launchJoinRetryLoop(initial: DevicePairingMessage) {
        joinRetryJob?.cancel()
        joinRetryJob = scope.launch {
            var target = initial
            while (isActive &&
                (
                    _state.value.phase == DeviceSyncPhase.JOIN_WAITING_PASSWORD ||
                        _state.value.phase == DeviceSyncPhase.JOIN_WAITING_ACK
                    )
            ) {
                delay(3_000L)
                joinTarget?.let { target = it }
                if (_state.value.phase == DeviceSyncPhase.JOIN_WAITING_PASSWORD &&
                    !_state.value.joinConfirmed
                ) {
                    sendPairing(target, "CODE_CONFIRM")
                }
                if (_state.value.phase == DeviceSyncPhase.JOIN_WAITING_ACK) {
                    pendingVerify?.let { sendEncrypted(target, it) }
                }
                if (transport.relayUrl.isNotBlank()) pollRelay()
            }
        }
        backgroundJobs += joinRetryJob!!
    }

    /** Active verification requested by the user: a ciphertext reply proves the peer is alive. */
    suspend fun checkLink() = withContext(Dispatchers.IO) {
        val peers = activePeers(requireStore().loadConfig().peers)
        if (peers.isEmpty()) {
            _state.value = _state.value.copy(linkCheck = DeviceSyncLinkCheck.IDLE)
            return@withContext
        }
        if (!networkAllowed()) {
            _state.value = _state.value.copy(linkCheck = DeviceSyncLinkCheck.IDLE, error = WAITING_WIFI)
            return@withContext
        }
        _state.value = _state.value.copy(linkCheck = DeviceSyncLinkCheck.CHECKING)
        val before = peers.associate { it.deviceId to it.lastSeen }
        peers.forEach { peer ->
            sendEncrypted(
                peer.toPairingTarget(),
                DeviceSyncMessage(
                    type = "HEARTBEAT",
                    from = config.deviceId,
                    to = peer.deviceId,
                    endpoint = transport.endpoint,
                    endpoints = transport.endpoints,
                    sentAt = System.currentTimeMillis(),
                ),
            )
        }
        // WSA cannot be reached directly: its answer sits in our mailbox until it polls us.
        // Collect it here instead of waiting for the periodic 3 s loop to happen to run inside
        // a 2.5 s window, and stop as soon as an authenticated message advances lastSeen.
        val deadline = System.currentTimeMillis() + LINK_CHECK_TIMEOUT_MS
        var answered = false
        while (!answered && System.currentTimeMillis() < deadline) {
            pollHost()
            if (transport.relayUrl.isNotBlank()) pollRelay()
            val fresh = requireStore().loadConfig().peers
            answered = fresh.any { (before[it.deviceId] ?: 0L) < it.lastSeen }
            if (!answered) delay(LINK_CHECK_POLL_MS)
        }
        val fresh = requireStore().loadConfig().peers
        _state.value = _state.value.copy(
            peers = fresh,
            linkCheck = if (answered) DeviceSyncLinkCheck.OK else DeviceSyncLinkCheck.FAILED,
        )
    }

    /**
     * Show remote events in "Changes to receive" for a moment before applying them. The previous
     * code drained immediately, so the counter was effectively always zero even when data arrived.
     * A large inbox is drained in consecutive batches without waiting a full sync tick.
     */
    private fun scheduleInboxDrain() {
        if (drainJob?.isActive == true) return
        drainJob = scope.launch {
            val self = coroutineContext[Job]
            try {
                delay(250L)
                while (isActive) {
                    val applied = runCatching { drainInbox() }.getOrDefault(0)
                    if (applied <= 0) break
                    val remaining = runCatching { requireStore().inboxCount() }.getOrDefault(0)
                    if (remaining <= 0) break
                    delay(150L)
                }
            } finally {
                if (drainJob === self) drainJob = null
            }
        }
    }

    /**
     * Two independent pumps. Inbound runs first and EVENTS trigger an immediate drain, but outbound
     * keeps scanning and sending while a batch is being applied instead of waiting for it. This
     * must not depend on the UI phase: a restart used to leave the engine in IDLE and stop sync.
     */
    private fun ensureSyncLoop() {
        if (syncJob?.isActive != true) {
            syncJob = scope.launch {
                while (isActive) {
                    delay(DeviceSyncSessionRules.syncDelay(activeWork()))
                    if (activePeers(requireStore().loadConfig().peers).isEmpty()) continue
                    runCatching { drainInbox() }
                }
            }
        }
        if (outboundJob?.isActive != true) {
            outboundJob = scope.launch {
                while (isActive) {
                    delay(DeviceSyncSessionRules.syncDelay(activeWork()))
                    if (!autoSyncHasPeers()) continue
                    runCatching { syncNow() }
                }
            }
        }
    }

    /**
     * A local edit schedules a coalesced scan 350 ms later. Applying a remote event in that
     * window used to overwrite the local edit before its generation watermark was recorded.
     * Let the pending scan finish first (bounded, so a stuck scan cannot block sync forever).
     */
    private suspend fun awaitPendingLocalChange() {
        if (!scheduled.get()) return
        withTimeoutOrNull(3_000L) {
            while (scheduled.get()) delay(20L)
        }
    }

    /**
     * Applies a bounded number of received events. Only applied events are ACKed, so an event is
     * never dropped before its data made it into the local database. ACKs are queued here and
     * piggyback on the next outbound EVENTS message instead of competing for the mailbox cap.
     */
    private suspend fun drainInbox(): Int = withContext(Dispatchers.IO) {
        awaitPendingLocalChange()
        refreshRepoDetailsIfDue()
        var appliedCount = 0
        try {
            inboxMutex.withLock {
                applyingRemote = true
                try {
                    val batch = requireStore().inboxBatch(MAX_INBOX_PER_DRAIN)
                    if (batch.isEmpty()) return@withLock
                    val applier = DeviceSyncSnapshotApplier(requireStore(), deferWrites = true)
                    val appliedOps = mutableListOf<String>()
                    val affectedKeys = mutableSetOf<String>()
                    val pendingAckOps = linkedMapOf<String, MutableList<String>>()
                    var settingHashes: MutableMap<String, String>? = null
                    var settingHashesDirty = false
                    var highestRevision = 0L
                    batch.forEach { incoming ->
                        val event = incoming.event
                        if (!incomingEventsAllowed(incoming.from)) {
                            // A direction policy changed while these events were queued, or an old
                            // inbox entry predates it. Drop intentionally and ACK so no peer stalls.
                            appliedOps += event.opId
                            pendingAckOps.getOrPut(incoming.from) { mutableListOf() }.add(event.opId)
                            return@forEach
                        }
                        val applied = runCatching {
                            // A category migration is atomic and outranks a stale entry timestamp.
                            event.categoryOp?.let { op ->
                                // DELETE removes membership from every entry in that folder; refresh
                                // their hashes too or the next local scan echoes them back.
                                affectedKeys += applier.categoryAffectedEntryKeys(op)
                                applier.applyCategoryOp(op)
                                op.entryKey.takeIf { it.isNotBlank() }?.let { affectedKeys += it }
                                highestRevision = maxOf(highestRevision, op.revision)
                            }
                            event.entry?.let { entry ->
                                applier.apply(entry)
                                affectedKeys += entry.key
                                highestRevision = maxOf(highestRevision, entry.revision)
                            }
                            event.repoDelta?.let { delta ->
                                // A repo that cannot be fetched yet stays in the inbox and is not ACKed.
                                check(applier.applyRepoDelta(delta, event.author.ifBlank { incoming.from })) {
                                    "Repo delta ${event.opId} is waiting for repo.json"
                                }
                                highestRevision = maxOf(highestRevision, event.revision)
                            }
                            event.filter?.let { filter ->
                                // Filters are LWW by key and use the same applied cursor as entries.
                                val result = applier.applyFilter(filter)
                                val settingHash = result.settingHash
                                if (result.applied && settingHash != null) {
                                    val hashes = settingHashes ?: requireStore().loadSettingHashes()
                                        .toMutableMap()
                                        .also { settingHashes = it }
                                    if (hashes[filter.key] != settingHash) {
                                        hashes[filter.key] = settingHash
                                        settingHashesDirty = true
                                    }
                                }
                            }
                            event.snapshot?.categoryOps?.forEach { op ->
                                affectedKeys += applier.categoryAffectedEntryKeys(op)
                                applier.applyCategoryOp(op)
                                op.entryKey.takeIf { it.isNotBlank() }?.let { affectedKeys += it }
                                highestRevision = maxOf(highestRevision, op.revision)
                            }
                            event.snapshot?.entries?.forEach { entry ->
                                applier.apply(entry)
                                affectedKeys += entry.key
                                highestRevision = maxOf(highestRevision, entry.revision)
                            }
                            event.snapshot?.filters?.forEach { filter ->
                                // Baseline snapshot settings are applied with the same LWW cursor
                                // as individual filter events, so a new device receives the current
                                // settings immediately after pairing.
                                val result = applier.applyFilter(filter)
                                val settingHash = result.settingHash
                                if (result.applied && settingHash != null) {
                                    val hashes = settingHashes ?: requireStore().loadSettingHashes()
                                        .toMutableMap()
                                        .also { settingHashes = it }
                                    if (hashes[filter.key] != settingHash) {
                                        hashes[filter.key] = settingHash
                                        settingHashesDirty = true
                                    }
                                }
                            }
                        }.isSuccess
                        // A failed event stays in the inbox for the next tick and is not acknowledged.
                        if (applied) {
                            appliedOps += event.opId
                            pendingAckOps.getOrPut(incoming.from) { mutableListOf() }.add(event.opId)
                        }
                    }
                    // Persist applied/appliedRevisions/categoryStates once for the whole batch.
                    applier.flush()
                    if (settingHashesDirty) {
                        settingHashes?.let { requireStore().saveSettingHashes(it) }
                    }
                    pendingAckOps.forEach { (peerId, opIds) ->
                        requireStore().addPendingAcks(peerId, opIds)
                    }
                    if (highestRevision > 0L) requireStore().observeRevision(highestRevision)
                    if (affectedKeys.isNotEmpty()) refreshAppliedHashes(affectedKeys)
                    requireStore().dropIncoming(appliedOps)
                    appliedCount = appliedOps.size
                    if (appliedOps.isNotEmpty()) {
                        markProgress()
                        scheduleOutbound()
                    }
                    refreshCounts(requireStore().loadConfig().peers)
                } finally {
                    applyingRemote = false
                }
            }
        } finally {
            if (deferredLocalChange) scheduleDeferredLocalScan()
        }
        appliedCount
    }

    /**
     * Local observers fired while a remote batch was applied. Wait until no drain is active and
     * the inbox drains (or stops making progress), then run a single local scan so hashes see the
     * fully applied state.
     */
    private fun scheduleDeferredLocalScan() {
        if (deferredLocalScanJob?.isActive == true) return
        deferredLocalScanJob = scope.launch {
            val self = coroutineContext[Job]
            try {
                var lastCount = -1
                var lastProgressAt = System.currentTimeMillis()
                val startedAt = lastProgressAt
                while (isActive) {
                    delay(500L)
                    if (!isActive) break
                    if (applyingRemote) {
                        lastProgressAt = System.currentTimeMillis()
                        continue
                    }
                    val count = pendingInboxCount()
                    val now = System.currentTimeMillis()
                    if (count <= 0) break
                    if (count != lastCount) {
                        lastCount = count
                        lastProgressAt = now
                        continue
                    }
                    // A corrupted or repeatedly failing inbox entry must not stall the local scan
                    // forever; if the count stops moving, proceed after a short grace period.
                    if (now - lastProgressAt >= 2_000L || now - startedAt >= 30_000L) break
                }
                if (!isActive) return@launch
                val context = deferredLocalContext ?: appContext
                deferredLocalChange = false
                deferredLocalContext = null
                context?.let { requestLocalChange(it) }
            } finally {
                if (deferredLocalScanJob === self) deferredLocalScanJob = null
                if (deferredLocalChange && scope.isActive) {
                    scheduleDeferredLocalScan()
                }
            }
        }
    }

    private suspend fun pendingInboxCount(): Int =
        runCatching { store?.inboxCount() ?: 0 }.getOrDefault(0)

    /**
     * Applies inbox batches until empty or no progress. SYNC_END certifies the state digest and
     * ACKs its events, so a session that sent more than one inbox batch must not stop at 128.
     */
    private suspend fun drainInboxFully(maxBatches: Int = 64) {
        var batches = 0
        while (batches < maxBatches) {
            val applied = runCatching { drainInbox() }.getOrDefault(0)
            batches++
            if (applied <= 0) break
            val remaining = runCatching { requireStore().inboxCount() }.getOrDefault(0)
            if (remaining <= 0) break
        }
    }

    /**
     * Repo deltas are applied and ACKed without waiting for repo.json. Metadata is retried on a
     * timer instead, outside the inbox lock, so an unreachable repo host cannot stall the link.
     */
    private suspend fun refreshRepoDetailsIfDue() {
        val now = System.currentTimeMillis()
        if (now < nextRepoDetailRetryAt || !networkAllowed()) return
        nextRepoDetailRetryAt = now + REPO_DETAIL_RETRY_MS
        runCatching { DeviceSyncSnapshotApplier(requireStore()).refreshRepoDetails() }
    }

    /**
     * After a remote apply the local observer would otherwise diff the same data against the old
     * hash, enqueue it as a local change and send it straight back. Refresh affected hashes from
     * the real local state, not from the incoming payload.
     */
    private suspend fun refreshAppliedHashes(keys: Set<String>) {
        val fresh = DeviceSyncSnapshotBuilder(
            store = requireStore(),
            deviceId = config.deviceId,
            emitLocalOps = false,
        ).buildForKeys(keys)
        val hashes = requireStore().loadHashes().toMutableMap()
        keys.forEach { key ->
            val entry = fresh[key]
            if (entry == null) hashes.remove(key) else hashes[key] = requireStore().fingerprint(entry)
        }
        requireStore().saveHashes(hashes)
        // The category diff for the next local scan reads this file. Without refreshing it, a
        // remote move would be detected again as a local move and echoed back to the sender.
        val categoryVersions = requireStore().loadCategoryVersions().toMutableMap()
        keys.forEach { key ->
            val entry = fresh[key]
            if (entry == null) {
                categoryVersions.remove(key)
            } else {
                categoryVersions[key] = entry.categoryVersions
            }
        }
        requireStore().saveCategoryVersions(categoryVersions)
    }

    /** Collects replies the host could not push to us, over the connection we opened. */
    private suspend fun pollHost() = pollMutex.withLock {
        if (!networkAllowed()) return@withLock
        val targets = mutableListOf<DevicePairingMessage>().apply {
            joinTarget?.let { add(it) }
            addAll(requireStore().loadConfig().peers.map { it.toPairingTarget() })
        }
        val acked = LinkedHashSet(pollAckIds)
        targets.forEach { target ->
            endpointsOf(target).forEach { endpoint ->
                val messages = transport.poll(
                    endpoint,
                    config.deviceId,
                    acked.toList().takeLast(MAX_POLL_ACK_IDS),
                ).getOrNull() ?: return@forEach
                messages.forEach { queued ->
                    // A message that needs the shared key cannot be processed before the password
                    // is entered. Leave it in the mailbox instead of acknowledging and losing it.
                    if (queued.path == "/sync" && key == null) return@forEach
                    val processed = runCatching { handleMessage(queued.path, queued.body) }
                        .onFailure { _state.value = _state.value.copy(error = it.message) }
                        .getOrDefault(false)
                    // Only acknowledge what was actually processed. A silently ignored envelope
                    // (wrong recipient/key) must not be dropped from the mailbox as "delivered".
                    if (processed) {
                        acked.remove(queued.id)
                        acked += queued.id
                    }
                }
            }
        }
        pollAckIds = acked.toList().takeLast(MAX_POLL_ACK_IDS)
    }

    private suspend fun pollRelay() {
        if (config.networkMode != DeviceSyncNetworkMode.ANY) return
        if (!networkAllowed()) return
        val joining = _state.value.phase == DeviceSyncPhase.JOIN_WAITING_PASSWORD ||
            _state.value.phase == DeviceSyncPhase.JOIN_WAITING_ACK
        val code = (if (joining) joinTarget?.code ?: config.code else config.code).orEmpty()
        if (code.isBlank() || transport.relayUrl.isBlank()) return
        // Once paired, pairing mailboxes are no longer needed: polling only /sync halves relay traffic.
        val paths = if (_state.value.phase == DeviceSyncPhase.PAIRED) {
            listOf("/sync")
        } else {
            listOf("/pairing", "/sync")
        }
        for (path in paths) {
            val result = transport.relayPoll(code, path, config.deviceId)
            noteRelayResult(result)
            if (result.exceptionOrNull() is DeviceSyncRelayException) return
            val messages = result.getOrDefault(emptyList())
            messages.forEach { body ->
                // One malformed message must not kill the whole polling job.
                runCatching { handleMessage(path, body) }
            }
        }
    }

    private fun noteRelayResult(result: Result<*>) {
        val failure = (result.exceptionOrNull() as? DeviceSyncRelayException)?.failure
        if (failure != null) {
            val sentinel = when (failure) {
                DeviceSyncRelayFailure.DAILY_LIMIT -> RELAY_DAILY_LIMIT
                DeviceSyncRelayFailure.BUSY -> RELAY_BUSY
                DeviceSyncRelayFailure.AUTH -> RELAY_AUTH_ERROR
            }
            if (_state.value.error != sentinel) _state.value = _state.value.copy(error = sentinel)
            appContext?.let { DeviceSyncNotifier.show(it, sentinel) }
        } else if (result.isSuccess) {
            clearRelayNotice()
        }
    }

    private fun clearRelayNotice() {
        if (_state.value.error in RELAY_NOTICES) {
            _state.value = _state.value.copy(error = null)
        }
        appContext?.let(DeviceSyncNotifier::clear)
    }

    private suspend fun sendPairing(target: DevicePairingMessage, type: String) {
        if (!networkAllowed()) {
            _state.value = _state.value.copy(error = WAITING_WIFI)
            return
        }
        // Mode-aware: WIFI never advertises or uses a relay, ANY carries the configured relay so
        // the other device replies on the same channel and completes the handshake.
        val relay = relayForTarget(target)
        val pairing = DevicePairingMessage(
            type = type,
            from = config.deviceId,
            deviceName = localDeviceLabel(),
            deviceModel = localDeviceLabel(),
            variant = localDeviceSyncVariant(),
            crossPolicy = config.crossVersionDirection.name,
            endpoint = transport.endpoint,
            endpoints = transport.endpoints,
            code = target.code,
            relayUrl = relay,
            to = target.from,
        )
        val body = pairing.toJson()
        val attempts = mutableListOf<Result<Unit>>()
        val endpoints = endpointsOf(target)
        val recipient = pairing.to.ifBlank { target.from }
        // Same network first, relay only as fallback: LAN is faster and keeps pairing local.
        for (endpoint in endpoints) {
            val result = transport.send(endpoint, "/pairing", body)
            attempts += result
            if (result.isSuccess) break
        }
        if (attempts.none { it.isSuccess } && relay.isNotBlank() && recipient.isNotBlank()) {
            val result = transport.relaySend(target.code, "/pairing", body, recipient)
            attempts += result
            noteRelayResult(result)
        }
        if (attempts.any { it.isSuccess }) {
            if (_state.value.error == NO_PATH_ERROR || _state.value.error == WAITING_WIFI) {
                _state.value = _state.value.copy(error = null)
            }
            return
        }
        // Either device may be behind NAT/WSA: leave the reply in our mailbox so the other
        // device's next poll delivers it. A bare 8-digit code has no addressee to queue for.
        if (target.from.isNotBlank()) {
            transport.enqueueReply(
                deviceId = target.from,
                path = "/pairing",
                body = body,
                dedupeKey = "${pairing.type}:${pairing.code}:${pairing.to}",
            )
            if (_state.value.error == NO_PATH_ERROR || _state.value.error == WAITING_WIFI) {
                _state.value = _state.value.copy(error = null)
            }
        } else if (relay.isNotBlank() || endpoints.isNotEmpty()) {
            _state.value = _state.value.copy(error = NO_PATH_ERROR)
        }
        // Last chance when a device only allows UDP on the local network.
        transport.broadcast(pairing)
    }

    private suspend fun sendEncrypted(
        target: DevicePairingMessage,
        message: DeviceSyncMessage,
    ): DeviceSyncDelivery {
        // No pairing handshake or sync payload may bypass the Wi-Fi/unmetered guard.
        if (!networkAllowed()) {
            _state.value = _state.value.copy(error = WAITING_WIFI)
            return DeviceSyncDelivery.FAILED.also { setDelivery(it) }
        }
        val activeKey = key ?: return DeviceSyncDelivery.FAILED.also { setDelivery(it) }
        val outgoing = message.copy(
            variant = message.variant.ifBlank { localDeviceSyncVariant() },
            crossPolicy = message.crossPolicy.ifBlank { config.crossVersionDirection.name },
        )
        val plaintext = outgoing.toJson()
        if (plaintext.length > MAX_MESSAGE_CHARS) {
            _state.value = _state.value.copy(error = MESSAGE_TOO_LARGE)
            return DeviceSyncDelivery.TOO_LARGE.also { setDelivery(it) }
        }
        val (iv, ciphertext) = DeviceSyncCrypto.encrypt(plaintext, activeKey)
        val messageCode = target.code.ifBlank { config.code }
        val envelope = DeviceSyncEnvelope(
            type = message.type,
            from = config.deviceId,
            to = target.from,
            code = messageCode,
            iv = iv,
            ciphertext = ciphertext,
            sentAt = System.currentTimeMillis(),
        ).toJson()
        if (envelope.length > MAX_ENVELOPE_CHARS) {
            _state.value = _state.value.copy(error = MESSAGE_TOO_LARGE)
            return DeviceSyncDelivery.TOO_LARGE.also { setDelivery(it) }
        }
        val relay = relayForTarget(target)
        val attempts = mutableListOf<Result<Unit>>()
        var directSent = false
        // ANY mode tries the local network first and only falls back to the relay when needed.
        for (endpoint in endpointsOf(target)) {
            val result = transport.send(endpoint, "/sync", envelope)
            attempts += result
            if (result.isSuccess) {
                directSent = true
                break
            }
        }
        if (!directSent && relay.isNotBlank() && target.from.isNotBlank()) {
            val result = transport.relaySend(messageCode, "/sync", envelope, target.from)
            attempts += result
            noteRelayResult(result)
        }
        if (attempts.any { it.isSuccess }) {
            val result = if (directSent) DeviceSyncDelivery.DIRECT else DeviceSyncDelivery.RELAY
            return result.also { setDelivery(it) }
        }
        if (target.from.isBlank()) return DeviceSyncDelivery.FAILED.also { setDelivery(it) }
        val dedupe = listOf(
            message.type,
            config.deviceId,
            message.to,
            (message.acks + message.events.map { it.opId }).joinToString(","),
        ).joinToString(":")
        // Only the envelope (iv + ciphertext) is stored; the key and plaintext never leave.
        // A full queue rejects the envelope instead of evicting older ACKs/EVENTS.
        val queued = transport.enqueueReply(
            target.from,
            "/sync",
            envelope,
            dedupe,
            maxTotalChars = MAX_MAILBOX_TOTAL_CHARS,
        )
        if (!queued) return DeviceSyncDelivery.FAILED.also { setDelivery(it) }
        // Queued locally is not delivered: no cursor may advance and no error may be cleared.
        return DeviceSyncDelivery.MAILBOX.also { setDelivery(it) }
    }

    private fun setDelivery(result: DeviceSyncDelivery) {
        _state.value = _state.value.copy(lastDelivery = result)
    }

    /** Real progress, not a local queue operation: delivery, an ACK or an applied remote event. */
    private fun markProgress() {
        lastProgressAt = System.currentTimeMillis()
    }

    /**
     * Wi-Fi-only is on by default. A failed/unknown connectivity query must not silently disable
     * syncing (JVM tests have no ConnectivityManager), so only a definite metered network blocks it.
     */
    private fun networkAllowed(): Boolean {
        val context = appContext ?: return true
        if (!config.wifiOnly) return true
        return runCatching { context.activeNetworkState().isUnmetered }.getOrDefault(true)
    }

    /** The QR used to carry a single address; a phone can have Wi-Fi, VPN and hotspot at once. */
    private fun endpointsOf(target: DevicePairingMessage): List<String> =
        (target.endpoints + target.endpoint)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

    private fun requireStore(): DeviceSyncStore = store ?: error("Device sync is not initialized")

    private fun DeviceSyncPeer.toPairingTarget() = DevicePairingMessage(
        type = "PEER",
        from = deviceId,
        endpoint = endpoint,
        endpoints = endpoints,
        code = code,
        relayUrl = effectiveRelayUrl(),
    )
}
