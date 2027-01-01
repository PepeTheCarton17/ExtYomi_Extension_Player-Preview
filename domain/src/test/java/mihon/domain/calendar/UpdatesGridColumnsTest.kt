package mihon.domain.calendar

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UpdatesGridColumnsTest {

    @Test
    fun `the chosen count follows the orientation`() {
        assertEquals(
            4,
            updatesColumnsFor(landscape = false, portraitColumns = 4, landscapeColumns = 6, screenWidthDp = 360),
        )
        assertEquals(
            6,
            updatesColumnsFor(landscape = true, portraitColumns = 4, landscapeColumns = 6, screenWidthDp = 800),
        )
    }

    @Test
    fun `automatic gives two columns on portrait phones`() {
        assertEquals(2, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 360))
        assertEquals(2, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 400))
        assertEquals(2, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 411))
        assertEquals(2, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 511))
        assertEquals(2, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 200))
    }

    @Test
    fun `automatic scales up on wider portrait screens`() {
        assertEquals(3, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 512))
        assertEquals(4, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 800))
        assertEquals(7, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 1200))
        assertEquals(12, updatesColumnsFor(false, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 2200))
    }

    @Test
    fun `automatic landscape follows the width`() {
        assertEquals(3, updatesColumnsFor(true, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 400))
        assertEquals(6, updatesColumnsFor(true, AUTOMATIC_COLUMNS, AUTOMATIC_COLUMNS, 800))
    }

    @Test
    fun `a stored value below one counts as automatic`() {
        assertEquals(2, updatesColumnsFor(false, portraitColumns = 0, landscapeColumns = 6, screenWidthDp = 400))
        assertEquals(6, updatesColumnsFor(true, portraitColumns = 4, landscapeColumns = -2, screenWidthDp = 800))
    }

    @Test
    fun `a stored value outside the options is still offered`() {
        assertEquals(listOf(0, 2, 3, 4, 5, 6), updatesColumnOptions(landscape = false, stored = 4))
        assertEquals(listOf(0, 2, 3, 4, 5, 6, 9), updatesColumnOptions(landscape = false, stored = 9))
        assertEquals(listOf(0, 1, 3, 4, 5, 6, 7, 8), updatesColumnOptions(landscape = true, stored = 1))
    }

    @Test
    fun `automatic previews a typical row`() {
        assertEquals(2, updatesPreviewColumns(landscape = false, columns = AUTOMATIC_COLUMNS))
        assertEquals(5, updatesPreviewColumns(landscape = true, columns = AUTOMATIC_COLUMNS))
        assertEquals(4, updatesPreviewColumns(landscape = true, columns = 4))
    }
}
