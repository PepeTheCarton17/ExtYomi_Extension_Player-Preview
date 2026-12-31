package eu.kanade.presentation.entries.components

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LibraryActionsPopupPositionTest {

    private fun position(
        anchorLeft: Int = 300,
        anchorTop: Int = 500,
        anchorRight: Int = 540,
        anchorBottom: Int = 800,
        windowWidth: Int = 1080,
        windowHeight: Int = 2400,
        popupWidth: Int = 400,
        popupHeight: Int = 500,
        bottomLimit: Int = 2100,
        gapPx: Int = 12,
        marginPx: Int = 12,
    ) = calculateLibraryActionsPopupPosition(
        anchorLeft = anchorLeft,
        anchorTop = anchorTop,
        anchorRight = anchorRight,
        anchorBottom = anchorBottom,
        windowWidth = windowWidth,
        windowHeight = windowHeight,
        popupWidth = popupWidth,
        popupHeight = popupHeight,
        bottomLimit = bottomLimit,
        gapPx = gapPx,
        marginPx = marginPx,
    )

    @Test
    fun `places the box below the entry when there is room above the bottom bar`() {
        val result = position()
        assertEquals(220, result.x)
        assertEquals(812, result.y)
    }

    @Test
    fun `places the box to the right of the entry when it does not fit below`() {
        val result = position(
            anchorLeft = 50,
            anchorRight = 350,
            anchorTop = 1500,
            anchorBottom = 1800,
        )
        assertEquals(362, result.x)
        assertEquals(1500, result.y)
    }

    @Test
    fun `places the box to the left of the entry when the right side is out of room`() {
        val result = position(
            anchorLeft = 700,
            anchorRight = 1000,
            anchorTop = 1500,
            anchorBottom = 1800,
        )
        assertEquals(288, result.x)
        assertEquals(1500, result.y)
    }

    @Test
    fun `keeps the box next to the entry instead of jumping above it when there is no room`() {
        val result = position(
            anchorLeft = 300,
            anchorRight = 540,
            anchorTop = 1600,
            anchorBottom = 1900,
            popupWidth = 600,
            popupHeight = 500,
        )
        assertEquals(120, result.x)
        assertEquals(1588, result.y)
        assertTrue(result.y > 2400 / 2)
    }

    @Test
    fun `ignores an unmeasured bottom limit`() {
        val result = position(bottomLimit = 0)
        assertEquals(812, result.y)
    }
}
