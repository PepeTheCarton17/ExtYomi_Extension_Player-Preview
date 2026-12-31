package eu.kanade.tachiyomi.ui.player.loader

import android.content.Context
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.items.episode.model.toSEpisode
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Loader used to retrieve the hosters for a given episode.
 */
class EpisodeLoader {
    companion object {

        /**
         * Returns a list of hosters of an [episode] based on the type of [source] used.
         *
         * @param episode the episode being parsed.
         * @param anime the anime of the episode.
         * @param source the source of the anime.
         */
        suspend fun getHosters(
            episode: Episode,
            anime: Anime,
            source: AnimeSource,
            useCache: Boolean = true,
        ): List<Hoster> {
            val isDownloaded = isDownload(episode, anime)
            val hosters = when {
                isDownloaded -> getHostersOnDownloaded(episode, anime, source)
                source is AnimeHttpSource -> getHostersOnHttp(episode, source, useCache)
                source is LocalAnimeSource -> getHostersOnLocal(episode)
                else -> error("source not supported")
            }
            return applyHosterPriority(
                hosters,
                source.id,
                recordNames = !isDownloaded && source is AnimeHttpSource,
            )
        }

        /**
         * Compatibility entry point for the cast sources ported from Animetail. Shares the cache
         * and priority handling of [getHosters]; [useCache] false drops the cached episode first.
         */
        suspend fun getHosters(
            context: Context,
            episode: Episode,
            anime: Anime,
            source: AnimeSource,
            useCache: Boolean = true,
        ): List<Hoster> {
            if (!useCache && source is AnimeHttpSource) {
                HosterCache.shared().invalidateEpisode(source.id, episode.url)
            }
            return getHosters(episode, anime, source)
        }

        /** Drops the cached hoster and video lists of [episode], so the next load hits the source. */
        fun invalidateCache(episode: Episode, source: AnimeSource) {
            HosterCache.shared().invalidateEpisode(source.id, episode.url)
        }

        /** Drops the cached video list of [hoster], e.g. after one of its links failed. */
        fun invalidateCache(hoster: Hoster, source: AnimeSource) {
            HosterCache.shared().invalidateVideos(source.id, hoster)
        }

        /** Drops the cached hoster and video lists of [episode], so the next load hits the source. */
        fun invalidateCache(context: Context, episode: Episode, source: AnimeSource) {
            HosterCache.shared().invalidateEpisode(source.id, episode.url)
        }

        /** Drops the cached video list of [hoster], e.g. after one of its links failed to play. */
        fun invalidateCache(context: Context, hoster: Hoster, source: AnimeSource) {
            HosterCache.shared().invalidateVideos(source.id, hoster)
        }

        /** Applies the global and per-source hoster priority to an already loaded list. */
        fun prioritizedHosters(hosters: List<Hoster>, sourceId: Long): List<Hoster> =
            applyHosterPriority(hosters, sourceId)

        /**
         * Reorders hosters/videos by the user's server priority and marks disabled ones as lazy so
         * they are only extracted when nothing else works. Also learns the names for the editor.
         */
        private fun applyHosterPriority(
            hosters: List<Hoster>,
            sourceId: Long,
            recordNames: Boolean = true,
        ): List<Hoster> {
            if (hosters.isEmpty()) return hosters
            val priority = priorityFor(sourceId)

            if (recordNames) {
                val names = hosters.flatMap { hoster ->
                    if (hoster.hosterName == Hoster.NO_HOSTER_LIST) {
                        // Extensions without hosters put the server in the video title.
                        hoster.videoList.orEmpty().map { HosterPriority.serverName(it.videoTitle) }
                    } else {
                        listOf(hoster.hosterName)
                    }
                }.filter { it.isNotBlank() && it != Hoster.NO_HOSTER_LIST }
                    .distinctBy { it.lowercase() }
                if (names.isNotEmpty()) {
                    Injekt.get<PlayerPreferences>().knownHosters().getAndSet { it + names }
                }
            }

            if (priority.isEmpty) return hosters

            return priority.sort(hosters) { it.hosterName }.map { hoster ->
                val sortedVideos = hoster.videoList?.let { priority.sortVideosWithoutHosters(it) }
                val withVideos = hoster.copy(videoList = sortedVideos)
                if (priority.isDisabled(hoster.hosterName)) withVideos.copy(lazy = true) else withVideos
            }
        }

        /** Saved order for [sourceId]: its own override when present, else the global player order. */
        private fun priorityFor(sourceId: Long): HosterPriority {
            val preferences: PlayerPreferences = Injekt.get()
            val sourcePreferences: SourcePreferences = Injekt.get()
            return HosterPriority(
                sourcePreferences.hosterPriorityForSource(sourceId) ?: preferences.hosterPriority().get(),
                sourcePreferences.hosterDisabledForSource(sourceId) ?: preferences.disabledHosters().get(),
            )
        }

        /**
         * Returns true if the given [episode] is downloaded.
         *
         * @param episode the episode being parsed.
         * @param anime the anime of the episode.
         */
        fun isDownload(episode: Episode, anime: Anime): Boolean {
            val downloadManager: AnimeDownloadManager = Injekt.get()
            return downloadManager.isEpisodeDownloaded(
                episode.name,
                episode.scanlator,
                episode.url,
                anime.title,
                anime.source,
                skipCache = true,
            )
        }

        private fun checkHasHosters(source: AnimeHttpSource): Boolean {
            var current: Class<in AnimeHttpSource> = source.javaClass
            while (true) {
                if (current == ParsedAnimeHttpSource::class.java ||
                    current == AnimeHttpSource::class.java ||
                    current == AnimeSource::class.java
                ) {
                    return false
                }
                if (current.declaredMethods.any {
                        it.name in
                            listOf("getHosterList", "hosterListRequest", "hosterListParse")
                    }
                ) {
                    return true
                }
                current = current.superclass ?: return false
            }
        }

        /**
         * Returns a list of hosters when the [episode] is online.
         *
         * @param episode the episode being parsed.
         * @param source the online source of the episode.
         */
        private suspend fun getHostersOnHttp(
            episode: Episode,
            source: AnimeHttpSource,
            useCache: Boolean,
        ): List<Hoster> {
            val cache = HosterCache.shared()
            val persist = !Injekt.get<BasePreferences>().incognitoMode().get()
            val hasUsableVideos: (Hoster) -> Boolean = { hoster ->
                val videos = hoster.videoList
                videos == null || videos.isNotEmpty()
            }
            if (useCache) {
                cache.getHosters(source.id, episode.url)?.let { cached ->
                    // Extensions without a hoster list wrap their videos in a placeholder hoster. An
                    // empty video list must never be reused forever: drop it and ask the source again.
                    if (cached.any(hasUsableVideos)) return cached
                    cache.invalidateEpisode(source.id, episode.url)
                }
            }

            // TODO(1.6): Remove else block when dropping support for ext lib <1.6
            val hosters = if (checkHasHosters(source)) {
                source.getHosterList(episode.toSEpisode())
                    .let { source.run { it.sortHosters() } }
            } else {
                source.getVideoList(episode.toSEpisode())
                    .let { source.run { it.sortVideos() } }
                    .toHosterList()
            }
            if (hosters.any(hasUsableVideos)) {
                cache.putHosters(source.id, episode.url, hosters, persist)
            }
            return hosters
        }

        /**
         * Returns the hoster when the [episode] is downloaded.
         *
         * @param episode the episode being parsed.
         * @param anime the anime of the episode.
         * @param source the source of the anime.
         */
        private fun getHostersOnDownloaded(
            episode: Episode,
            anime: Anime,
            source: AnimeSource,
        ): List<Hoster> {
            val downloadManager: AnimeDownloadManager = Injekt.get()
            return try {
                val video = downloadManager.buildVideo(source, anime, episode)
                listOf(video).toHosterList()
            } catch (e: Throwable) {
                emptyList()
            }
        }

        /**
         * Returns the hoster when the [episode] is from local source.
         *
         * @param episode the episode being parsed.
         */
        private fun getHostersOnLocal(
            episode: Episode,
        ): List<Hoster> {
            return try {
                val (animeDirName, episodeName) = episode.url.split('/', limit = 2)
                val fileSystem: LocalAnimeSourceFileSystem = Injekt.get()
                val videoFile = fileSystem.getBaseDirectory()
                    ?.findFile(animeDirName)
                    ?.findFile(episodeName)
                val videoUri = videoFile!!.uri

                val video = Video(
                    videoUri.toString(),
                    "Local source: ${episode.url}",
                )
                listOf(video).toHosterList()
            } catch (e: Exception) {
                emptyList()
            }
        }

        /**
         * Returns a list of videos of a [hoster] based on the type of [source] used.
         * Note that for every type of episode except non-downloaded online, `videoList`
         * will be set to null.
         *
         * @param source the source of the anime.
         * @param hoster the hoster.
         */
        private suspend fun getVideos(
            source: AnimeSource,
            hoster: Hoster,
            force: Boolean = false,
            episodeUrl: String = "",
            useCache: Boolean = true,
        ): List<Video> {
            val cache = HosterCache.shared()
            val persist = !Injekt.get<BasePreferences>().incognitoMode().get()
            if (!force && useCache) {
                // Cached lists were stored in the order of the priority at that time; apply the
                // current one so a changed server/quality order is visible without re-extracting.
                cache.getVideos(source.id, hoster, episodeUrl)?.let { cached ->
                    return priorityFor(source.id).sortVideosWithoutHosters(cached)
                }
            }

            val videos = when {
                hoster.videoList != null && source is AnimeHttpSource -> hoster.videoList!!.parseVideoUrls(source)
                hoster.videoList != null -> hoster.videoList!!
                source is AnimeHttpSource -> getVideosOnHttp(source, hoster)
                else -> error("source not supported")
            }

            val sorted = if (source is AnimeHttpSource) {
                source.run { videos.sortVideos() }
            } else {
                videos
            }
            val ordered = priorityFor(source.id).sortVideosWithoutHosters(sorted)
            // The cache stays independent from the priority so removing it reverts the order.
            cache.putVideos(source.id, hoster, sorted, persist, episodeUrl)
            return ordered
        }

        /**
         * Returns a list of hosters when the [episode] is online.
         *
         * @param source the online source of the episode.
         * @param hoster the hoster.
         */
        private suspend fun getVideosOnHttp(source: AnimeHttpSource, hoster: Hoster): List<Video> {
            return source.getVideoList(hoster)
                .parseVideoUrls(source)
        }

        // TODO(1.6): Remove after ext lib bump
        private suspend fun List<Video>.parseVideoUrls(source: AnimeHttpSource): List<Video> {
            return this.map { video ->
                if (video.videoUrl != "null") return@map video

                val newVideoUrl = source.getVideoUrl(video)
                video.copy(videoUrl = newVideoUrl)
            }
        }

        suspend fun loadHosterVideos(
            source: AnimeSource,
            hoster: Hoster,
            force: Boolean = false,
            episodeUrl: String = "",
            useCache: Boolean = true,
        ): HosterState {
            if (!force && hoster.lazy) {
                return HosterState.Idle(hoster.hosterName)
            }

            return try {
                val videos = getVideos(source, hoster, force, episodeUrl, useCache)
                HosterState.Ready(hoster.hosterName, videos, List(videos.size) { Video.State.QUEUE })
            } catch (e: Exception) {
                if (e is CancellationException) {
                    throw e
                }

                HosterState.Error(hoster.hosterName)
            }
        }
    }
}
