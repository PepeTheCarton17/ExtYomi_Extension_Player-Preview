package eu.kanade.tachiyomi.ui.history

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryRemovalCoordinatorTest {

    private val first = RemovedHistoryEntry(historyId = 1L, itemId = 11L, viewedAt = 1_000L)
    private val second = RemovedHistoryEntry(historyId = 2L, itemId = 22L, viewedAt = 2_000L)

    @Test
    fun `delete hides the rows and persists them right away without waiting for the snackbar`() = runTest {
        val pending = PendingHistoryRemoval()
        val deleted = mutableListOf<List<Long>>()
        val restored = mutableListOf<RemovedHistoryEntry>()
        val coordinator = HistoryRemovalCoordinator(
            scope = backgroundScope,
            pendingRemoval = pending,
            deleteEntries = { deleted += it.toList() },
            restoreEntry = { restored += it },
            onError = { throw it },
        )

        coordinator.delete(listOf(1L, 2L), listOf(first, second))
        assertEquals(setOf(1L, 2L), pending.hiddenIds.value)
        advanceUntilIdle()
        assertEquals(listOf(listOf(1L, 2L)), deleted)
        assertTrue(pending.hiddenIds.value.isNotEmpty())

        coordinator.commit(listOf(1L, 2L))
        advanceUntilIdle()
        assertTrue(pending.hiddenIds.value.isEmpty())
        assertTrue(restored.isEmpty())
    }

    @Test
    fun `undo runs after the pending delete and restores every removed entry`() = runTest {
        val pending = PendingHistoryRemoval()
        val events = mutableListOf<String>()
        val coordinator = HistoryRemovalCoordinator(
            scope = backgroundScope,
            pendingRemoval = pending,
            deleteEntries = { events += "delete:${it.joinToString(",")}" },
            restoreEntry = { events += "restore:${it.historyId}:${it.itemId}:${it.viewedAt}" },
            onError = { throw it },
        )

        coordinator.delete(listOf(1L, 2L), listOf(first, second))
        coordinator.restore(listOf(1L, 2L))
        advanceUntilIdle()

        assertEquals(
            listOf(
                "delete:1,2",
                "restore:1:11:1000",
                "restore:2:22:2000",
            ),
            events,
        )
        assertTrue(pending.hiddenIds.value.isEmpty())
    }

    @Test
    fun `undo only restores the entries that were removed`() = runTest {
        val pending = PendingHistoryRemoval()
        val restored = mutableListOf<RemovedHistoryEntry>()
        val coordinator = HistoryRemovalCoordinator(
            scope = backgroundScope,
            pendingRemoval = pending,
            deleteEntries = {},
            restoreEntry = { restored += it },
            onError = { throw it },
        )

        coordinator.delete(listOf(1L, 2L), listOf(first, second))
        coordinator.restore(listOf(2L))
        advanceUntilIdle()

        assertEquals(listOf(second), restored)
        assertEquals(setOf(1L), pending.hiddenIds.value)

        coordinator.commit(listOf(1L))
        advanceUntilIdle()
        assertTrue(pending.hiddenIds.value.isEmpty())
    }
}
