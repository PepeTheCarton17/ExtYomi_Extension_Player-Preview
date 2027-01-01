package eu.kanade.tachiyomi.data.watchparty.episode

import eu.kanade.domain.entries.anime.interactor.SyncSeasonsWithSource
import eu.kanade.domain.entries.anime.model.toSAnime
import eu.kanade.domain.items.episode.interactor.SyncEpisodesWithSource
import eu.kanade.domain.items.episode.model.toSEpisode
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.items.season.interactor.GetAnimeSeasonsByParentId
import tachiyomi.domain.source.anime.service.AnimeSourceManager

/**
 * Updates the episodes and seasons of an anime from its source, the same way the library does,
 * so the watch party can find what a room watches even when it wasn't fetched before.
 */
class PartyRemoteUpdates(
    private val sourceManager: AnimeSourceManager,
    private val getEpisodes: GetEpisodesByAnimeId,
    private val getSeasons: GetAnimeSeasonsByParentId,
    private val syncEpisodes: SyncEpisodesWithSource,
    private val syncSeasons: SyncSeasonsWithSource,
) {
    suspend fun awaitEpisodesUpdate(
        anime: Anime,
        fetchDetails: Boolean = false,
        fetchEpisodes: Boolean = false,
    ): Unit = withIOContext {
        try {
            val source = sourceManager.getOrStub(anime.source)
            val update = source.getAnimeEpisodeUpdate(
                anime = anime.toSAnime(),
                episodes = getEpisodes.await(anime.id).map { it.toSEpisode() },
                fetchDetails = fetchDetails,
                fetchEpisodes = fetchEpisodes,
            )
            syncEpisodes.await(update.episodes, anime, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "The episodes of the watch party couldn't be updated" }
        }
        Unit
    }

    suspend fun awaitSeasonsUpdate(
        anime: Anime,
        fetchDetails: Boolean = false,
        fetchSeasons: Boolean = false,
    ): Unit = withIOContext {
        try {
            val source = sourceManager.getOrStub(anime.source)
            val update = source.getAnimeSeasonUpdate(
                anime = anime.toSAnime(),
                seasons = getSeasons.await(anime.id).map { it.anime.toSAnime() },
                fetchDetails = fetchDetails,
                fetchSeasons = fetchSeasons,
            )
            syncSeasons.await(update.seasons, anime, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "The seasons of the watch party couldn't be updated" }
        }
        Unit
    }
}
