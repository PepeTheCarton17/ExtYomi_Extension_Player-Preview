package eu.kanade.tachiyomi.ui.player.utils.subtitle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OpenSubtitlesSearchTest {

    @Test
    fun `cleans season suffixes and extracts the season number`() {
        assertEquals(
            "Jujutsu Kaisen",
            OpenSubtitlesSearch.cleanTitle("Jujutsu Kaisen 2nd Season"),
        )
        assertEquals(2, OpenSubtitlesSearch.parseSeason("Jujutsu Kaisen 2nd Season") ?: -1)
        assertEquals("Attack on Titan", OpenSubtitlesSearch.cleanTitle("Attack on Titan Season 4"))
        assertEquals(4, OpenSubtitlesSearch.parseSeason("Attack on Titan Season 4") ?: -1)
        assertEquals("Frieren", OpenSubtitlesSearch.cleanTitle("Frieren (2023)"))
    }

    @Test
    fun `title variants try the full title before the colon prefix`() {
        assertEquals(
            listOf("Frieren: Beyond Journey's End", "Frieren"),
            OpenSubtitlesSearch.titleVariants("Frieren: Beyond Journey's End"),
        )
        assertEquals(
            listOf("Kimetsu no Yaiba: Yuukaku-hen", "Kimetsu no Yaiba"),
            OpenSubtitlesSearch.titleVariants("Kimetsu no Yaiba: Yuukaku-hen"),
        )
        assertEquals(
            listOf("Jujutsu Kaisen"),
            OpenSubtitlesSearch.titleVariants("Jujutsu Kaisen 2nd Season"),
        )
    }

    @Test
    fun `keeps the x connector so titles like Hunter x Hunter stay specific`() {
        assertEquals(
            setOf("hunter", "x"),
            OpenSubtitlesSearch.tokens("Hunter x Hunter"),
        )
    }

    @Test
    fun `parses episode numbers from release names`() {
        assertEquals(1, OpenSubtitlesSearch.parseEpisode("Jujutsu.Kaisen.S03E01.1080p.WEB-DL") ?: -1)
        assertEquals(12, OpenSubtitlesSearch.parseEpisode("Show Episode 12") ?: -1)
        assertEquals(5, OpenSubtitlesSearch.parseEpisode(null, "Ep. 5") ?: -1)
    }

    @Test
    fun `rejects unrelated titles with only a partial word match`() {
        val score = OpenSubtitlesSearch.score(
            info = OpenSubtitlesSearch.MatchInfo(
                release = "Attack No. 1 - 089",
                parentTitle = "Attack No. 1",
                language = "en",
                seasonNumber = 1,
                episodeNumber = 89,
            ),
            queryTokens = OpenSubtitlesSearch.tokens("Attack on Titan"),
            languages = listOf("es", "en"),
            wantedSeason = 1,
            wantedEpisode = 89,
        )
        assertNull(score)
    }

    @Test
    fun `prefers the exact show over a sequel for one-word titles`() {
        val queryTokens = OpenSubtitlesSearch.tokens("Naruto")
        val exact = OpenSubtitlesSearch.MatchInfo(
            release = "Naruto 01",
            parentTitle = "Naruto",
            language = "en",
            episodeNumber = 1,
        )
        val sequel = OpenSubtitlesSearch.MatchInfo(
            release = "Naruto Shippuden Season 1 Episode 1 - Homecoming",
            parentTitle = "Naruto Shippuden",
            language = "en",
            episodeNumber = 1,
        )
        val exactScore = OpenSubtitlesSearch.score(
            info = exact,
            queryTokens = queryTokens,
            languages = listOf("en"),
            wantedSeason = null,
            wantedEpisode = null,
        )!!
        val sequelScore = OpenSubtitlesSearch.score(
            info = sequel,
            queryTokens = queryTokens,
            languages = listOf("en"),
            wantedSeason = null,
            wantedEpisode = null,
        )!!
        assertTrue(exactScore > sequelScore)
    }

    @Test
    fun `prefers the matching season over a wrong season in the device language`() {
        val queryTokens = OpenSubtitlesSearch.tokens("Jujutsu Kaisen")
        val correctSeason = OpenSubtitlesSearch.MatchInfo(
            release = "Jujutsu Kaisen 2nd Season - 01",
            parentTitle = "Jujutsu Kaisen",
            language = "en",
            seasonNumber = 1,
            episodeNumber = 1,
        )
        val wrongSeason = OpenSubtitlesSearch.MatchInfo(
            release = "[CR][LAT] Jujutsu Kaisen - S01E01",
            parentTitle = "Jujutsu Kaisen",
            language = "es",
            seasonNumber = 1,
            episodeNumber = 1,
        )
        val correctScore = OpenSubtitlesSearch.score(
            info = correctSeason,
            queryTokens = queryTokens,
            languages = listOf("es", "en"),
            wantedSeason = 2,
            wantedEpisode = 1,
        )
        val wrongScore = OpenSubtitlesSearch.score(
            info = wrongSeason,
            queryTokens = queryTokens,
            languages = listOf("es", "en"),
            wantedSeason = 2,
            wantedEpisode = 1,
        )
        assertTrue(correctScore != null && wrongScore != null && correctScore > wrongScore)
    }

    @Test
    fun `prefers the device language when season and episode match`() {
        val queryTokens = OpenSubtitlesSearch.tokens("Jujutsu Kaisen")
        val spanish = OpenSubtitlesSearch.MatchInfo(
            release = "Jujutsu Kaisen S02E01",
            parentTitle = "Jujutsu Kaisen",
            language = "es",
            episodeNumber = 1,
        )
        val english = spanish.copy(language = "en")
        val spanishScore = OpenSubtitlesSearch.score(
            info = spanish,
            queryTokens = queryTokens,
            languages = listOf("es", "en"),
            wantedSeason = 2,
            wantedEpisode = 1,
        )!!
        val englishScore = OpenSubtitlesSearch.score(
            info = english,
            queryTokens = queryTokens,
            languages = listOf("es", "en"),
            wantedSeason = 2,
            wantedEpisode = 1,
        )!!
        assertTrue(spanishScore > englishScore)
    }
}
