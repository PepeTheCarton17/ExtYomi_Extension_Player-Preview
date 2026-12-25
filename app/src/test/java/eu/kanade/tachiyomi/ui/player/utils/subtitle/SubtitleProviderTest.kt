package eu.kanade.tachiyomi.ui.player.utils.subtitle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SubtitleProviderTest {

    @Test
    fun `detects subtitle formats including MicroDVD`() {
        assertEquals(
            "srt",
            detectSubtitleExtension("1\n00:00:01,000 --> 00:00:02,000\nHola\n".toByteArray()),
        )
        assertEquals(
            "vtt",
            detectSubtitleExtension("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHi\n".toByteArray()),
        )
        assertEquals(
            "ass",
            detectSubtitleExtension("[Script Info]\nTitle: Test\n".toByteArray()),
        )
        assertEquals(
            "sub",
            detectSubtitleExtension("{0}{25}Hello\n".toByteArray()),
        )
    }

    @Test
    fun `search URL is canonical and lowercases the query`() {
        val url = OpenSubtitlesProvider.searchUrl(
            query = " One Piece ",
            languages = listOf("ES", "en"),
            season = null,
            episode = 1,
        )
        assertEquals(
            "https://api.opensubtitles.com/api/v1/subtitles" +
                "?episode_number=1&languages=en%2Ces&per_page=100&query=one%20piece",
            url,
        )
    }

    @Test
    fun `search URL includes season and keeps parameters canonical`() {
        val url = OpenSubtitlesProvider.searchUrl(
            query = "Jujutsu Kaisen",
            languages = listOf("es", "en"),
            season = 2,
            episode = 1,
        )
        assertEquals(
            "https://api.opensubtitles.com/api/v1/subtitles" +
                "?episode_number=1&languages=en%2Ces&per_page=100" +
                "&query=jujutsu%20kaisen&season_number=2",
            url,
        )
    }
}
