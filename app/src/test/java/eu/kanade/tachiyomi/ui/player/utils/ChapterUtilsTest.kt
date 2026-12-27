package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterUtilsTest {

    @Test
    fun `untyped chapters inside an AniSkip opening do not shadow it`() {
        val embedded = listOf(
            IndexedSegment(name = "Chapter 1", start = 0f),
            IndexedSegment(name = "Chapter 2", start = 60f),
        )
        val aniSkip = listOf(TimeStamp(0.0, 120.0, "Opening", ChapterType.Opening))

        val merged = ChapterUtils.mergeChapters(embedded, aniSkip, duration = 1_440)

        val opening = merged.firstOrNull { it.chapterType == ChapterType.Opening }
        assertEquals(0f, opening?.start)
        assertTrue(merged.none { kotlin.math.abs(it.start - 60f) < 0.1f })

        val action = ChapterSkipPlanner().onPosition(
            1L,
            61f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.AutoSkip,
                endingMode = ChapterSkipMode.Off,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(120f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `an untyped chapter just before the typed end does not shadow the opening`() {
        val embedded = listOf(
            IndexedSegment(name = "Chapter 1", start = 0f),
            IndexedSegment(name = "Chapter 2", start = 119.7f),
        )
        val aniSkip = listOf(TimeStamp(0.0, 120.0, "Opening", ChapterType.Opening))

        val merged = ChapterUtils.mergeChapters(embedded, aniSkip, duration = 1_440)

        assertTrue(merged.none { kotlin.math.abs(it.start - 119.7f) < 0.1f })
        val action = ChapterSkipPlanner().onPosition(
            1L,
            119.8f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.AutoSkip,
                endingMode = ChapterSkipMode.Off,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(120f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }
}
