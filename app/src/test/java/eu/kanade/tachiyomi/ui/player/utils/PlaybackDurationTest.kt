package eu.kanade.tachiyomi.ui.player.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PlaybackDurationTest {

    @Test
    fun `episode duration in milliseconds is converted to seconds`() {
        assertEquals(1_440, episodeDurationSecondsFromMillis(1_440_000L))
        assertEquals(1_440, episodeDurationSecondsFromMillis(1_440_999L))
        assertEquals(0, episodeDurationSecondsFromMillis(999L))
        assertEquals(0, episodeDurationSecondsFromMillis(0L))
        assertEquals(0, episodeDurationSecondsFromMillis(-1L))
    }
}
