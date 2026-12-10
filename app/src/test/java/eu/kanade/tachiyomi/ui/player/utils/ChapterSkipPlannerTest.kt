package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.animesource.model.ChapterType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterSkipPlannerTest {

    private val opening = ChapterSkipPlanner.Chapter(0f, ChapterType.Opening, "Opening")
    private val ending = ChapterSkipPlanner.Chapter(1_300f, ChapterType.Ending, "Ending")
    private val chapters = listOf(opening, ending)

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
