package eu.kanade.tachiyomi.util.devicesync

/**
 * One bounded exchange. OPENING waits for START_ACK, ACTIVE sends the deltas, CLOSING waits for
 * END_ACK. Only a new local/inbound change opens another session, so a link with nothing to say is
 * quiet instead of polling and heartbeating every couple of seconds.
 */
internal enum class SyncSessionState { OPENING, ACTIVE, CLOSING }

internal data class SyncSession(
    val id: String,
    var state: SyncSessionState = SyncSessionState.OPENING,
    val startedAt: Long = System.currentTimeMillis(),
    var lastSentAt: Long = startedAt,
    var attempts: Int = 0,
    var peerDigest: String = "",
    var stateMatches: Boolean = false,
    /** Older peers ignore SYNC_* control messages and keep the legacy event pump. */
    var legacy: Boolean = false,
    /** Each delta is offered at most once per session; ACKs prune it before the next one. */
    val sentOpIds: MutableSet<String> = mutableSetOf(),
)

/** Pure timing rules, kept separate from the engine so they can be tested without Android. */
internal object DeviceSyncSessionRules {

    /** A mailbox reply can need one full WSA poll cycle; shorter windows reported false failure. */
    const val ACK_TIMEOUT_MS = 12_000L
    const val MAX_ATTEMPTS = 3

    /** Hard ceiling: a half-delivered batch must not keep the pumps awake indefinitely. */
    const val MAX_DURATION_MS = 90_000L

    /** A link that never answers is not retried on every tick until a real change wakes it. */
    const val RETRY_COOLDOWN_MS = 60_000L

    const val FAST_POLL_MS = 3_000L
    const val IDLE_POLL_MS = 20_000L
    const val FAST_SYNC_MS = 2_000L
    const val IDLE_SYNC_MS = 20_000L

    fun isTimedOut(now: Long, lastSentAt: Long): Boolean = now - lastSentAt >= ACK_TIMEOUT_MS

    fun isExpired(now: Long, startedAt: Long): Boolean = now - startedAt >= MAX_DURATION_MS

    fun shouldRetry(now: Long, lastSentAt: Long, attempts: Int): Boolean =
        isTimedOut(now, lastSentAt) && attempts + 1 < MAX_ATTEMPTS

    fun isExhausted(now: Long, lastSentAt: Long, attempts: Int): Boolean =
        isTimedOut(now, lastSentAt) && attempts + 1 >= MAX_ATTEMPTS

    fun canOpen(now: Long, cooldownUntil: Long, linkFailed: Boolean): Boolean =
        !linkFailed && now >= cooldownUntil

    fun pollDelay(active: Boolean): Long = if (active) FAST_POLL_MS else IDLE_POLL_MS

    fun syncDelay(active: Boolean): Long = if (active) FAST_SYNC_MS else IDLE_SYNC_MS
}
