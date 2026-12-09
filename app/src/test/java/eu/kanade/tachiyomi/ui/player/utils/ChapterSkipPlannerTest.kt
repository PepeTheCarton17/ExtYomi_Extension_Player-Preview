package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.animesource.model.ChapterType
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
}
