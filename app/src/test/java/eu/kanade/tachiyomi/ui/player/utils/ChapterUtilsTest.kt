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

    @Test
    fun `a longer source ending is not cut by a shorter AniSkip ending`() {
        val source = ChapterUtils.mergeChapters(
            emptyList(),
            listOf(TimeStamp(1_300.0, 1_440.0, "Ending", ChapterType.Ending)),
            duration = 1_480,
        )
        val aniSkip = listOf(TimeStamp(1_350.0, 1_400.0, "Ending", ChapterType.Ending))

        val merged = ChapterUtils.mergeChapters(source, aniSkip, duration = 1_480)

        assertTrue(merged.none { kotlin.math.abs(it.start - 1_400f) < 0.1f })
        val action = ChapterSkipPlanner().onPosition(
            1L,
            1_439f,
            1_480f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.Off,
                endingMode = ChapterSkipMode.AutoSkip,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(1_440f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `a longer source opening keeps its tail when AniSkip ends earlier`() {
        val source = ChapterUtils.mergeChapters(
            emptyList(),
            listOf(TimeStamp(0.0, 135.0, "Opening", ChapterType.Opening)),
            duration = 1_440,
        )
        val aniSkip = listOf(TimeStamp(0.0, 90.0, "Opening", ChapterType.Opening))

        val merged = ChapterUtils.mergeChapters(source, aniSkip, duration = 1_440)

        assertTrue(merged.none { kotlin.math.abs(it.start - 90f) < 0.1f })
        val action = ChapterSkipPlanner().onPosition(
            1L,
            100f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.AutoSkip,
                endingMode = ChapterSkipMode.Off,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(135f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `same start keeps the longer ending end across layers`() {
        val source = ChapterUtils.mergeChapters(
            emptyList(),
            listOf(TimeStamp(1_300.0, 1_480.0, "Ending", ChapterType.Ending)),
            duration = 1_480,
        )
        val aniSkip = listOf(TimeStamp(1_300.0, 1_435.0, "Ending", ChapterType.Ending))

        val merged = ChapterUtils.mergeChapters(source, aniSkip, duration = 1_480)

        val action = ChapterSkipPlanner().onPosition(
            1L,
            1_470f,
            1_480f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.Off,
                endingMode = ChapterSkipMode.AutoSkip,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertTrue(action is ChapterSkipPlanner.Action.EndOfEpisode)
    }

    @Test
    fun `untyped stamps inside a typed opening do not shadow it`() {
        val stamps = listOf(
            TimeStamp(0.0, 90.0, "Opening", ChapterType.Opening),
            TimeStamp(20.0, 50.0, "Scene", ChapterType.Other),
        )

        val merged = ChapterUtils.mergeChapters(emptyList(), stamps, duration = 1_440)

        assertTrue(merged.none { kotlin.math.abs(it.start - 20f) < 0.1f })
        val action = ChapterSkipPlanner().onPosition(
            1L,
            30f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.AutoSkip,
                endingMode = ChapterSkipMode.Off,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(90f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `an untyped stamp named Opening is treated as an opening`() {
        val stamps = listOf(TimeStamp(0.0, 90.0, "Opening", ChapterType.Other))

        val merged = ChapterUtils.mergeChapters(emptyList(), stamps, duration = 1_440)

        assertEquals(ChapterType.Opening, merged.first().chapterType)
        val action = ChapterSkipPlanner().onPosition(
            1L,
            30f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.AutoSkip,
                endingMode = ChapterSkipMode.Off,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(90f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `an ending contained in an opening does not shadow the opening tail`() {
        val stamps = listOf(
            TimeStamp(0.0, 134.0, "Opening", ChapterType.Opening),
            TimeStamp(24.0, 114.0, "Ending", ChapterType.Ending),
        )

        val merged = ChapterUtils.mergeChapters(emptyList(), stamps, duration = 1_440)

        assertTrue(merged.none { kotlin.math.abs(it.start - 24f) < 0.1f })
        assertTrue(merged.none { kotlin.math.abs(it.start - 114f) < 0.1f })
        val action = ChapterSkipPlanner().onPosition(
            1L,
            120f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.AutoSkip,
                endingMode = ChapterSkipMode.Off,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(134f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `an ending between two same family intervals does not split their merge`() {
        val stamps = listOf(
            TimeStamp(0.0, 100.0, "Opening", ChapterType.Opening),
            TimeStamp(50.0, 60.0, "Ending", ChapterType.Ending),
            TimeStamp(70.0, 130.0, "Opening", ChapterType.Opening),
        )

        val merged = ChapterUtils.mergeChapters(emptyList(), stamps, duration = 1_440)

        assertTrue(merged.none { kotlin.math.abs(it.start - 50f) < 0.1f })
        assertTrue(merged.none { kotlin.math.abs(it.start - 100f) < 0.1f })
        val action = ChapterSkipPlanner().onPosition(
            1L,
            110f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.AutoSkip,
                endingMode = ChapterSkipMode.Off,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(130f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }

    @Test
    fun `a partially overlapping ending keeps its range after the opening`() {
        val stamps = listOf(
            TimeStamp(0.0, 100.0, "Opening", ChapterType.Opening),
            TimeStamp(80.0, 120.0, "Ending", ChapterType.Ending),
        )

        val merged = ChapterUtils.mergeChapters(emptyList(), stamps, duration = 1_440)

        assertEquals(listOf(0f, 100f, 120f), merged.map { it.start })
        assertEquals(ChapterType.Ending, merged[1].chapterType)
        val action = ChapterSkipPlanner().onPosition(
            1L,
            105f,
            1_440f,
            merged.map { ChapterSkipPlanner.Chapter(it.start, it.chapterType, it.name) },
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.Off,
                endingMode = ChapterSkipMode.AutoSkip,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        assertEquals(120f, (action as? ChapterSkipPlanner.Action.SkipTo)?.position)
    }
}
