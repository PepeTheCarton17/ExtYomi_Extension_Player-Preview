package eu.kanade.tachiyomi.ui.player.cache

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VideoCacheProxyCheckedInfoTest {

    @Test
    fun `a confirmed different positive length deletes the cached file`() {
        assertEquals(
            CheckedInfoVerdict.DELETE,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = 2_000, start = StartComparison.UNKNOWN),
        )
        assertEquals(
            CheckedInfoVerdict.DELETE,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = 2_000, start = StartComparison.MATCH),
        )
    }

    @Test
    fun `an unknown or non positive length keeps the cache untouched`() {
        assertEquals(
            CheckedInfoVerdict.SYNC_RETAIN,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = null, start = StartComparison.UNKNOWN),
        )
        assertEquals(
            CheckedInfoVerdict.SYNC_RETAIN,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = null, start = StartComparison.DIFFERENT),
        )
        assertEquals(
            CheckedInfoVerdict.SYNC_RETAIN,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = 0, start = StartComparison.DIFFERENT),
        )
        assertEquals(
            CheckedInfoVerdict.SYNC_RETAIN,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = -1, start = StartComparison.DIFFERENT),
        )
    }

    @Test
    fun `a same length with different leading bytes deletes the cached file`() {
        assertEquals(
            CheckedInfoVerdict.DELETE,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = 1_000, start = StartComparison.DIFFERENT),
        )
    }

    @Test
    fun `a same length with matching leading bytes only updates the stored URL`() {
        assertEquals(
            CheckedInfoVerdict.UPDATE,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = 1_000, start = StartComparison.MATCH),
        )
    }

    @Test
    fun `a same length whose leading bytes could not be compared keeps the cache untouched`() {
        assertEquals(
            CheckedInfoVerdict.SYNC_RETAIN,
            checkedInfoVerdict(cachedLength = 1_000, probedLength = 1_000, start = StartComparison.UNKNOWN),
        )
    }
}
