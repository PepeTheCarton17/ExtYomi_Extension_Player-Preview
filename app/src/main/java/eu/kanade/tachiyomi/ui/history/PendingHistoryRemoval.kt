// Ported from Animetail (Apache-2.0).
package eu.kanade.tachiyomi.ui.history

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * History rows that were removed from the list while the undo snackbar is visible.
 *
 * They stay hidden until the caller releases them: Undo restores them from the saved snapshot and
 * releases them, otherwise the removal is already persisted and they are simply released.
 */
class PendingHistoryRemoval {

    private val hidden = MutableStateFlow<Set<Long>>(emptySet())
    val hiddenIds: StateFlow<Set<Long>> = hidden.asStateFlow()

    fun hide(historyIds: Collection<Long>) {
        hidden.update { it + historyIds }
    }

    fun release(historyIds: Collection<Long>) {
        hidden.update { it - historyIds.toSet() }
    }
}
