package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.animesource.model.ChapterType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterSkipPlannerTest {

    private val opening = ChapterSkipPlanner.Chapter(0f, ChapterType.Opening, "Opening")
    private val ending = ChapterSkipPlanner.Chapter(1_300f, ChapterType.Ending, "Ending")
    private val chapters = listOf(opening, ending)
    private val timedOpening = ChapterSkipPlanner.Chapter(75f, ChapterType.Opening, "Opening")
    private val timedEndShim = ChapterSkipPlanner.Chapter(135f, ChapterType.Other, "")
    private val timedChaptersWithOpening = listOf(timedOpening, timedEndShim, ending)

    private fun settings(
        openingMode: ChapterSkipMode = ChapterSkipMode.AutoSkip,
        endingMode: ChapterSkipMode = ChapterSkipMode.Off,
        countdownSeconds: Int = 5,
    ) = ChapterSkipPlanner.Settings(
        openingMode = openingMode,
        endingMode = endingMode,
        countdownSeconds = countdownSeconds,
        hasNextEpisode = true,
    )

    @Test
    fun `auto skip still runs after a quality change resets the planner`() {
        val planner = ChapterSkipPlanner()

        assertTrue(planner.onPosition(1L, 0f, 1_440f, chapters, settings()) is ChapterSkipPlanner.Action.SkipTo)
        planner.reset()

        // Same episode and timestamps, as when mpv reloads another quality of the same episode.
        assertTrue(planner.onPosition(1L, 0f, 1_440f, chapters, settings()) is ChapterSkipPlanner.Action.SkipTo)
    }

    @Test
    fun `button mode only offers the button`() {
        val planner = ChapterSkipPlanner()

        val action = planner.onPosition(
            1L,
            0f,
            1_440f,
            chapters,
            settings(openingMode = ChapterSkipMode.Button),
        )

        assertTrue(action is ChapterSkipPlanner.Action.ShowSkipButton)
    }

    @Test
    fun `countdown skips once the configured seconds elapse`() {
        val planner = ChapterSkipPlanner()

        assertTrue(
            planner.onPosition(1L, 0f, 1_440f, chapters, settings(ChapterSkipMode.Countdown)) is
                ChapterSkipPlanner.Action.CountingDown,
        )
        var action: ChapterSkipPlanner.Action = ChapterSkipPlanner.Action.None
        // Playback reports once per second; a larger jump is treated as a user seek.
        for (position in 1..6) {
            action = planner.onPosition(
                1L,
                position.toFloat(),
                1_440f,
                chapters,
                settings(ChapterSkipMode.Countdown),
            )
            if (action is ChapterSkipPlanner.Action.SkipTo) break
        }
        assertTrue(action is ChapterSkipPlanner.Action.SkipTo)
    }

    @Test
    fun `a typed opening wins over an untyped shim at the same start`() {
        val planner = ChapterSkipPlanner()
        val shim = ChapterSkipPlanner.Chapter(0f, ChapterType.Other, "")
        val openingEnd = ChapterSkipPlanner.Chapter(90f, ChapterType.Other, "")
        val withShim = listOf(shim, opening, openingEnd, ending)

        val action = planner.onPosition(
            1L,
            10f,
            1_440f,
            withShim,
            settings(openingMode = ChapterSkipMode.Button),
        )

        val button = action as? ChapterSkipPlanner.Action.ShowSkipButton
        assertEquals(ChapterType.Opening, button?.chapter?.type)
    }

    @Test
    fun `auto skip retries when the duration is reported after the opening starts`() {
        val planner = ChapterSkipPlanner()

        // Without a duration the end of an opening with no following chapter is unknown.
        val early = planner.onPosition(1L, 10f, 0f, listOf(opening), settings())
        assertTrue(early is ChapterSkipPlanner.Action.ShowSkipButton)

        // Once the duration exists the same opening is skipped instead of staying a button.
        val action = planner.onPosition(1L, 11f, 1_440f, listOf(opening), settings())
        assertTrue(action is ChapterSkipPlanner.Action.EndOfEpisode)
    }

    @Test
    fun `auto skip retries while playback stays inside the chapter and stops once outside`() {
        val planner = ChapterSkipPlanner()
        val openingAt75 = ChapterSkipPlanner.Chapter(75f, ChapterType.Opening, "Opening")
        val openingEnd = ChapterSkipPlanner.Chapter(135f, ChapterType.Other, "")
        val endingAt1300 = ChapterSkipPlanner.Chapter(1_300f, ChapterType.Ending, "Ending")
        val timedChapters = listOf(openingAt75, openingEnd, endingAt1300)

        val first = planner.onPosition(1L, 75f, 1_440f, timedChapters, settings())
        assertEquals(135f, (first as? ChapterSkipPlanner.Action.SkipTo)?.position)

        // The seek was ignored or landed before the chapter end: keep retrying.
        val retry = planner.onPosition(1L, 80f, 1_440f, timedChapters, settings())
        assertEquals(135f, (retry as? ChapterSkipPlanner.Action.SkipTo)?.position)

        // Once playback is past the opening it is not skipped again.
        val after = planner.onPosition(1L, 135f, 1_440f, timedChapters, settings())
        assertTrue(after is ChapterSkipPlanner.Action.None)

        // Seeking back into an already skipped opening only offers the button.
        val back = planner.onPosition(1L, 80f, 1_440f, timedChapters, settings())
        assertTrue(back is ChapterSkipPlanner.Action.ShowSkipButton)
    }

    @Test
    fun `auto skip ignores transient positions before the target and stays handled after it`() {
        val planner = ChapterSkipPlanner()

        val first = planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings())
        assertEquals(135f, (first as? ChapterSkipPlanner.Action.SkipTo)?.position)

        // Stale samples from before the opening while the precise seek is still in flight.
        assertTrue(
            planner.onPosition(1L, 0f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.None,
        )
        assertTrue(
            planner.onPosition(1L, 20f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.None,
        )

        // Reaching the target marks the opening handled instead of skipping it again.
        assertTrue(
            planner.onPosition(1L, 136f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.None,
        )
        assertTrue(
            planner.onPosition(1L, 80f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.ShowSkipButton,
        )
    }

    @Test
    fun `auto skip retries toward the same target while still inside the pending chapter`() {
        val planner = ChapterSkipPlanner()
        val first = planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings())
        assertEquals(135f, (first as? ChapterSkipPlanner.Action.SkipTo)?.position)

        val smallAdvance = planner.onPosition(1L, 77f, 1_440f, timedChaptersWithOpening, settings())
        assertEquals(135f, (smallAdvance as? ChapterSkipPlanner.Action.SkipTo)?.position)

        val nearEnd = planner.onPosition(1L, 134f, 1_440f, timedChaptersWithOpening, settings())
        assertEquals(135f, (nearEnd as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `a transient backwards sample while auto skip is pending does not show the button`() {
        val planner = ChapterSkipPlanner()
        assertTrue(
            planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.SkipTo,
        )
        assertTrue(
            planner.onPosition(1L, 80f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.SkipTo,
        )

        val transient = planner.onPosition(1L, 77f, 1_440f, timedChaptersWithOpening, settings())
        assertTrue(transient is ChapterSkipPlanner.Action.None)

        // The pending skip survived the backwards sample and retries after advancing again.
        val retried = planner.onPosition(1L, 82f, 1_440f, timedChaptersWithOpening, settings())
        assertEquals(135f, (retried as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `seeking back after leaving a skipped opening only shows the skip button`() {
        val planner = ChapterSkipPlanner()
        assertTrue(
            planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.SkipTo,
        )
        assertTrue(
            planner.onPosition(1L, 136f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.None,
        )

        val back = planner.onPosition(1L, 80f, 1_440f, timedChaptersWithOpening, settings())
        assertTrue(back is ChapterSkipPlanner.Action.ShowSkipButton)
    }

    @Test
    fun `auto skip stops retrying after the attempt limit instead of looping forever`() {
        val planner = ChapterSkipPlanner()
        val actions = mutableListOf<ChapterSkipPlanner.Action>()
        actions += planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings())
        var position = 75f
        repeat(20) {
            position += 2f
            actions += planner.onPosition(1L, position, 1_440f, timedChaptersWithOpening, settings())
        }

        val skips = actions.filterIsInstance<ChapterSkipPlanner.Action.SkipTo>()
        assertEquals(ChapterSkipPlanner.AUTO_SKIP_MAX_ATTEMPTS, skips.size)
        assertTrue(skips.all { it.position == 135f })
        val firstButton = actions.indexOfFirst { it is ChapterSkipPlanner.Action.ShowSkipButton }
        assertTrue(firstButton > 0)
        assertTrue(actions.drop(firstButton).all { it is ChapterSkipPlanner.Action.ShowSkipButton })
    }

    @Test
    fun `a manual user seek cancels a pending auto skip and offers the button`() {
        val planner = ChapterSkipPlanner()
        assertTrue(
            planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.SkipTo,
        )

        planner.onUserSeek()

        val back = planner.onPosition(1L, 80f, 1_440f, timedChaptersWithOpening, settings())
        assertTrue(back is ChapterSkipPlanner.Action.ShowSkipButton)
    }

    @Test
    fun `a slow seek in flight does not consume retries or fall back to the button`() {
        val planner = ChapterSkipPlanner()
        val startNanos = 1_000_000_000L
        assertTrue(
            planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings(), startNanos) is
                ChapterSkipPlanner.Action.SkipTo,
        )
        planner.onSeekStarted(startNanos)

        var position = 75f
        repeat(20) {
            position += 1f
            assertTrue(
                planner.onPosition(
                    1L,
                    position,
                    1_440f,
                    timedChaptersWithOpening,
                    settings(),
                    startNanos + 100_000_000L,
                ) is ChapterSkipPlanner.Action.None,
            )
        }

        // When mpv finally reports the seek finished, a still-inside position retries.
        planner.onSeekFinished()
        val retry = planner.onPosition(1L, 96f, 1_440f, timedChaptersWithOpening, settings())
        assertEquals(135f, (retry as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `a seek whose restart event never arrives is retried after the timeout`() {
        val planner = ChapterSkipPlanner()
        val startNanos = 1_000_000_000L
        assertTrue(
            planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings(), startNanos) is
                ChapterSkipPlanner.Action.SkipTo,
        )
        planner.onSeekStarted(startNanos)

        // Old positions arriving shortly after the seek do not cancel it.
        assertTrue(
            planner.onPosition(
                1L,
                96f,
                1_440f,
                timedChaptersWithOpening,
                settings(),
                startNanos + 1_000_000_000L,
            ) is ChapterSkipPlanner.Action.None,
        )

        val retriedAt = startNanos + ChapterSkipPlanner.SEEK_IN_FLIGHT_TIMEOUT_MS * 1_000_000L
        val retry = planner.onPosition(
            1L,
            97f,
            1_440f,
            timedChaptersWithOpening,
            settings(),
            retriedAt,
        )
        assertEquals(135f, (retry as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `stale positions advancing for seconds mean the seek was ignored`() {
        val planner = ChapterSkipPlanner()
        val startNanos = 1_000_000_000L
        assertTrue(
            planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings(), startNanos) is
                ChapterSkipPlanner.Action.SkipTo,
        )
        planner.onSeekStarted(startNanos)

        val retry = planner.onPosition(
            1L,
            80f,
            1_440f,
            timedChaptersWithOpening,
            settings(),
            startNanos + 7_000_000_000L,
        )
        assertEquals(135f, (retry as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `a seek that lands one second short of the target does not relaunch at once`() {
        val planner = ChapterSkipPlanner()
        val startNanos = 1_000_000_000L
        assertTrue(
            planner.onPosition(1L, 90f, 1_440f, timedChaptersWithOpening, settings(), startNanos) is
                ChapterSkipPlanner.Action.SkipTo,
        )
        planner.onSeekStarted(startNanos)
        planner.onSeekFinished(134f)

        assertTrue(
            planner.onPosition(1L, 134f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.None,
        )
        assertTrue(
            planner.onPosition(1L, 135f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.None,
        )
    }

    @Test
    fun `changing the episode clears a pending auto skip`() {
        val planner = ChapterSkipPlanner()
        assertTrue(
            planner.onPosition(1L, 75f, 1_440f, timedChaptersWithOpening, settings()) is
                ChapterSkipPlanner.Action.SkipTo,
        )

        val nextEpisode = planner.onPosition(2L, 75f, 1_440f, timedChaptersWithOpening, settings())
        assertEquals(135f, (nextEpisode as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `an ending that reaches the end does not show its skip button again at the final frame`() {
        val planner = ChapterSkipPlanner()
        val endingAtEnd = ChapterSkipPlanner.Chapter(1_355f, ChapterType.Ending, "Ending")
        val settings = settings(openingMode = ChapterSkipMode.Off, endingMode = ChapterSkipMode.AutoSkip)

        val skip = planner.onPosition(1L, 1_355f, 1_440f, listOf(endingAtEnd), settings)
        assertTrue(skip is ChapterSkipPlanner.Action.EndOfEpisode)

        val atEnd = planner.onPosition(1L, 1_440f, 1_440f, listOf(endingAtEnd), settings)
        assertTrue(atEnd is ChapterSkipPlanner.Action.None)
    }

    @Test
    fun `an ending closed at the end stays hidden while stale positions arrive`() {
        val planner = ChapterSkipPlanner()
        val endingAtEnd = ChapterSkipPlanner.Chapter(1_355f, ChapterType.Ending, "Ending")
        val settings = settings(openingMode = ChapterSkipMode.Off, endingMode = ChapterSkipMode.AutoSkip)

        val skip = planner.onPosition(1L, 1_355f, 1_440f, listOf(endingAtEnd), settings)
        assertTrue(skip is ChapterSkipPlanner.Action.EndOfEpisode)

        // A slow end seek can keep reporting positions inside the ending: no button flash.
        assertTrue(
            planner.onPosition(1L, 1_360f, 1_440f, listOf(endingAtEnd), settings) is
                ChapterSkipPlanner.Action.None,
        )

        // A manual seek back into the ending offers the button again.
        planner.onUserSeek()
        assertTrue(
            planner.onPosition(1L, 1_360f, 1_440f, listOf(endingAtEnd), settings) is
                ChapterSkipPlanner.Action.ShowSkipButton,
        )
    }

    @Test
    fun `the skip button still skips an opening after its chapter list changes`() {
        val planner = ChapterSkipPlanner()
        val openingEnd = ChapterSkipPlanner.Chapter(90f, ChapterType.Other, "")
        val shim = ChapterSkipPlanner.Chapter(0f, ChapterType.Other, "")
        planner.onPosition(
            1L,
            10f,
            1_440f,
            listOf(opening, openingEnd, ending),
            settings(openingMode = ChapterSkipMode.Button),
        )

        val action = planner.onButtonPressed(
            10f,
            1_440f,
            listOf(shim, openingEnd, ending),
        )

        val skip = action as? ChapterSkipPlanner.Action.SkipTo
        assertEquals(90f, skip?.position)
    }
}
