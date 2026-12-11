package eu.kanade.tachiyomi.ui.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.domain.items.episode.model.Episode

class HeroEpisodeChoiceTest {

    private fun episode(
        id: Long,
        number: Double,
        seen: Boolean = false,
        lastSecondSeen: Long = 0,
    ) = Episode.create().copy(
        id = id,
        animeId = 1,
        seen = seen,
        episodeNumber = number,
        sourceOrder = id,
        lastSecondSeen = lastSecondSeen,
        totalSeconds = 1_440,
    )

    @Test
    fun `an unfinished episode resumes at its last position`() {
        val episodes = listOf(episode(1, 1.0, lastSecondSeen = 42_000), episode(2, 2.0))
        val choice = chooseHeroEpisode(episodes, lastHistoryEpisodeId = 1, ongoing = false)
        assertEquals(1L, choice?.episodeId)
        assertEquals(42L, choice?.startSeconds)
    }

    @Test
    fun `a finished episode advances to the next one`() {
        val episodes = listOf(episode(1, 1.0, seen = true), episode(2, 2.0))
        val choice = chooseHeroEpisode(episodes, lastHistoryEpisodeId = 1, ongoing = false)
        assertEquals(2L, choice?.episodeId)
        assertEquals(0L, choice?.startSeconds)
    }

    @Test
    fun `a finished last episode on an airing anime keeps the newest available`() {
        val episodes = listOf(episode(1, 1.0, seen = true), episode(2, 2.0, seen = true))
        val choice = chooseHeroEpisode(episodes, lastHistoryEpisodeId = 2, ongoing = true)
        assertEquals(2L, choice?.episodeId)
    }

    @Test
    fun `a finished series without a next episode starts from the first`() {
        val episodes = listOf(episode(1, 1.0, seen = true), episode(2, 2.0, seen = true))
        val choice = chooseHeroEpisode(episodes, lastHistoryEpisodeId = 2, ongoing = false)
        assertEquals(1L, choice?.episodeId)
        assertEquals(0L, choice?.startSeconds)
    }

    @Test
    fun `an airing anime without history uses the newest episode`() {
        val episodes = listOf(episode(1, 1.0), episode(2, 2.0))
        val choice = chooseHeroEpisode(episodes, lastHistoryEpisodeId = null, ongoing = true)
        assertEquals(2L, choice?.episodeId)
    }

    @Test
    fun `a completed anime without history uses the first episode`() {
        val episodes = listOf(episode(1, 1.0), episode(2, 2.0))
        val choice = chooseHeroEpisode(episodes, lastHistoryEpisodeId = null, ongoing = false)
        assertEquals(1L, choice?.episodeId)
    }

    @Test
    fun `a deleted history episode falls back to the current rule`() {
        val episodes = listOf(episode(1, 1.0), episode(2, 2.0))
        val choice = chooseHeroEpisode(episodes, lastHistoryEpisodeId = 99, ongoing = true)
        assertEquals(2L, choice?.episodeId)
    }
}
