package eu.kanade.tachiyomi.ui.history

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What is needed to put a removed history entry back when the user taps Undo. */
data class RemovedHistoryEntry(
    val historyId: Long,
    val itemId: Long,
    val viewedAt: Long,
)

/**
 * Persists history removals immediately instead of waiting for the undo snackbar to close.
 *
 * [PendingHistoryRemoval] still hides the rows right away so they disappear without a flash, but the
 * database reset is queued on [scope] as soon as the rows are removed. Undo restores the saved
 * timestamps through [restoreEntry]; letting the snackbar time out only releases the hidden rows.
 * Commands run in queue order, so tapping Undo right after deleting cannot race the delete.
 */
class HistoryRemovalCoordinator(
    private val scope: CoroutineScope,
    private val pendingRemoval: PendingHistoryRemoval,
    private val deleteEntries: suspend (Collection<Long>) -> Unit,
    private val restoreEntry: suspend (RemovedHistoryEntry) -> Unit,
    private val onError: (Throwable) -> Unit = {},
) {
    private val removedEntries = mutableMapOf<Long, RemovedHistoryEntry>()
    private var lastJob: Job? = null

    private fun enqueue(block: suspend () -> Unit) {
        val previous = lastJob
        lastJob = scope.launch {
            previous?.join()
            block()
        }
    }

    fun delete(historyIds: List<Long>, entries: List<RemovedHistoryEntry>) {
        if (historyIds.isEmpty()) return
        entries.forEach { removedEntries[it.historyId] = it }
        pendingRemoval.hide(historyIds)
        enqueue {
            try {
                deleteEntries(historyIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }

    fun restore(historyIds: List<Long>) {
        if (historyIds.isEmpty()) return
        val entries = historyIds.mapNotNull { removedEntries.remove(it) }
        enqueue {
            entries.forEach { entry ->
                try {
                    restoreEntry(entry)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onError(e)
                }
            }
            pendingRemoval.release(historyIds)
        }
    }

    fun commit(historyIds: List<Long>) {
        if (historyIds.isEmpty()) return
        historyIds.forEach { removedEntries.remove(it) }
        enqueue {
            pendingRemoval.release(historyIds)
        }
    }
}
