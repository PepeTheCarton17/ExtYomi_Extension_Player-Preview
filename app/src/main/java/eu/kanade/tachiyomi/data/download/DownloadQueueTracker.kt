package eu.kanade.tachiyomi.data.download

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DownloadQueueKind {
    ANIME,
    MANGA,
    NOVEL,
}

data class DownloadQueueTrackerState(
    val lastQueuedKind: DownloadQueueKind? = null,
    val order: Map<DownloadQueueKind, Long> = emptyMap(),
)

/**
 * Keeps track of the last kind of download enqueued by the user and of the enqueue order per kind.
 *
 * Only real queue additions are marked here; restoring the persisted queue on startup is not an
 * enqueue and intentionally leaves the tracker untouched.
 */
object DownloadQueueTracker {
    private val lock = Any()
    private var sequence = 0L

    private val _state = MutableStateFlow(DownloadQueueTrackerState())
    val state: StateFlow<DownloadQueueTrackerState> = _state.asStateFlow()

    fun markQueued(kind: DownloadQueueKind) {
        synchronized(lock) {
            val stamp = ++sequence
            val current = _state.value
            _state.value = current.copy(
                lastQueuedKind = kind,
                order = current.order + (kind to stamp),
            )
        }
    }

    fun markQueued(kinds: Iterable<DownloadQueueKind>) {
        kinds.distinct().forEach { markQueued(it) }
    }

    fun reset() {
        synchronized(lock) {
            sequence = 0L
            _state.value = DownloadQueueTrackerState()
        }
    }
}

/**
 * Picks the pending queue kind that was enqueued most recently.
 *
 * Ties (for example queues restored after a process restart, which have no tracker stamps) prefer
 * the last queued kind and then the tab order.
 */
fun selectPendingQueueKind(
    pendingKinds: Set<DownloadQueueKind>,
    lastQueuedKind: DownloadQueueKind?,
    order: Map<DownloadQueueKind, Long>,
): DownloadQueueKind? {
    if (pendingKinds.isEmpty()) return null
    return pendingKinds.maxWithOrNull(
        compareBy<DownloadQueueKind>(
            { order[it] ?: 0L },
            { if (it == lastQueuedKind) 1 else 0 },
            { -it.ordinal },
        ),
    )
}

/**
 * Returns the page that should be shown when opening the download queue.
 */
fun selectInitialQueuePage(
    pendingKinds: Set<DownloadQueueKind>,
    lastQueuedKind: DownloadQueueKind?,
    order: Map<DownloadQueueKind, Long>,
): Int {
    return selectPendingQueueKind(pendingKinds, lastQueuedKind, order)?.ordinal ?: 0
}
