package eu.kanade.tachiyomi.ui.player.utils

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class PlaybackEarlyEndDetectorTest {

    private val detector = PlaybackEarlyEndDetector(maxJumpSeconds = 30f, endMarginSeconds = 60f)

    @BeforeEach
    fun resumeAt326() {
        detector.start()
        detector.onPlaybackRestart(326f)
    }

    @Test
    fun `playing to the end is a real end`() {
        (327..1419).forEach { assertTrue(detector.onPosition(it.toFloat())) }

        assertFalse(detector.endedEarly(duration = 1419.6f))
    }

    @Test
    fun `mpv jumping to the last frame by itself is an early end`() {
        detector.onPosition(329f)

        assertFalse(detector.onPosition(1419f, duration = 1419.6f))
        assertFalse(detector.onPosition(1419f, duration = 1419.6f))
        assertTrue(detector.endedEarly(duration = 1419.6f))
    }

    @Test
    fun `the jump is caught when its playback restart comes first`() {
        detector.onPosition(329f)
        detector.onPlaybackRestart(1419f, duration = 1419.6f)

        assertFalse(detector.onPosition(1419f))
        assertTrue(detector.endedEarly(duration = 1419.6f))
    }

    @Test
    fun `a first playback restart read after the jump is still a jump`() {
        detector.start()
        detector.onStartPosition(26f)
        detector.onPlaybackRestart(1419f, duration = 1419.6f)

        assertTrue(detector.endedEarly(duration = 1419.6f))
    }

    @Test
    fun `a stream that stops long before the end is an early end`() {
        (327..400).forEach { detector.onPosition(it.toFloat()) }

        assertTrue(detector.endedEarly(duration = 1419.6f))
    }

    @Test
    fun `a seek the app asked for is not a jump`() {
        detector.onSeekRequested()
        assertTrue(detector.onPosition(1400f))
        detector.onPlaybackRestart(1400f)
        (1401..1419).forEach { detector.onPosition(it.toFloat()) }

        assertFalse(detector.endedEarly(duration = 1419.6f))
    }

    @Test
    fun `a new video starts clean`() {
        detector.onPosition(1419f)
        detector.start()
        detector.onPlaybackRestart(0f)

        assertTrue(detector.onPosition(1f))
        assertFalse(detector.endedEarly(duration = 0f))
    }

    @Test
    fun `an hls resume without reported duration is not rejected`() {
        detector.start()
        detector.onStartPosition(610f)
        detector.onPlaybackRestart(0f)

        assertTrue(detector.onPosition(610f))
        (611..1419).forEach { assertTrue(detector.onPosition(it.toFloat())) }

        assertFalse(detector.endedEarly(duration = 1419.6f))
    }

    @Test
    fun `a false rejected jump clears once playback continues from its landing`() {
        detector.start()
        detector.onStartPosition(100f)
        detector.onPlaybackRestart(100f, duration = 1440f)

        assertFalse(detector.onPosition(1419f, duration = 1440f))
        assertTrue(detector.onPosition(1425f, duration = 1440f))
        assertFalse(detector.endedEarly(duration = 1440f))
    }

    @Test
    fun `an ending seek to the end is not an early end without a restart event`() {
        detector.onPosition(1350f, duration = 1440f)
        detector.onSeekRequested(target = 1440f, duration = 1440f)

        assertFalse(detector.endedEarly(duration = 1440f))
    }

    @Test
    fun `a different cut ending before metadata duration is not an early end`() {
        detector.start()
        detector.onStartPosition(0f)
        (1..1380).forEach { detector.onPosition(it.toFloat(), duration = 1500f) }

        assertFalse(detector.endedEarly(duration = 1500f, trustedDuration = false))
        assertTrue(detector.endedEarly(duration = 1500f, trustedDuration = true))
    }

    @Test
    fun `a broken stream without real duration is still detected when much shorter`() {
        detector.start()
        detector.onStartPosition(0f)
        (1..300).forEach { detector.onPosition(it.toFloat(), duration = 1500f) }

        assertTrue(detector.endedEarly(duration = 1500f, trustedDuration = false))
    }
}
