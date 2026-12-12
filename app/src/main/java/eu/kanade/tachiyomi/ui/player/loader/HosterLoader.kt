package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.getChangedAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

class HosterLoader {
    companion object {
        /**
         * Check for the best video from the current hosterState.
         *
         * The first video with the `preferred` attribute is selected, however
         * if no such video is selected the first video with a non-empty url is selected.
         * If there are no viable videos at all, an error is thrown.
         *
         * @return the indices of the hoster & video
         */
        fun selectBestVideo(hosterState: List<HosterState>): Pair<Int, Int> {
            val availableHosters = hosterState.withIndex()
                .filter { (_, state) -> state is HosterState.Ready }

            // Check for first preferred
            val isPreferred: (Pair<Video, Video.State>) -> Boolean = { (v, s) ->
                v.preferred && (s == Video.State.READY || s == Video.State.QUEUE)
            }
            val prefHosterIdx = availableHosters.indexOfFirst {
                (it.value as HosterState.Ready).let { hoster ->
                    hoster.videoList zip hoster.videoState
                }.any(isPreferred)
            }
            if (prefHosterIdx != -1) {
                val videoList = (availableHosters[prefHosterIdx].value as HosterState.Ready).let { hoster ->
                    hoster.videoList zip hoster.videoState
                }
                val prefVideoIdx = videoList.indexOfFirst(isPreferred)
                return availableHosters[prefHosterIdx].index to prefVideoIdx
            }

            // Check for first video with non-empty url
            val firstValid: (Pair<Video, Video.State>) -> Boolean = { (v, s) ->
                v.videoUrl.isNotEmpty() && (s == Video.State.READY || s == Video.State.QUEUE)
            }
            val firstAvailableHosterIdx = availableHosters.indexOfFirst {
                (it.value as HosterState.Ready).let { hoster ->
                    hoster.videoList zip hoster.videoState
                }.any(firstValid)
            }
            if (firstAvailableHosterIdx != -1) {
                val videoList = (availableHosters[firstAvailableHosterIdx].value as HosterState.Ready).let { hoster ->
                    hoster.videoList zip hoster.videoState
                }
                val firstVideoIdx = videoList.indexOfFirst(firstValid)
                return availableHosters[firstAvailableHosterIdx].index to firstVideoIdx
            }

            // No success
            return Pair(-1, -1)
        }

        class EarlyReturnException(val video: Video) : Exception()

        /**
         * Picks the video to play next while hosters are still loading, honouring the hoster order.
         *
         * A `preferred` video is returned as soon as its hoster is ready. Otherwise the first
         * playable video is taken from the first hoster that is ready, but only once every hoster
         * before it has settled, so a fast hoster never jumps ahead of a higher priority one.
         *
         * @return the indices of the hoster & video, `null` when an earlier hoster is still
         * loading, or `(-1, -1)` when every hoster settled without a playable video.
         */
        fun selectNextInOrder(hosterState: List<HosterState>): Pair<Int, Int>? {
            hosterState.forEachIndexed { hosterIdx, state ->
                if (state !is HosterState.Ready) return@forEachIndexed
                val videoIdx = state.indexOfFirstPlayable { it.preferred }
                if (videoIdx != -1) return hosterIdx to videoIdx
            }

            hosterState.forEachIndexed { hosterIdx, state ->
                when (state) {
                    is HosterState.Loading -> return null

                    is HosterState.Ready -> {
                        val videoIdx = state.indexOfFirstPlayable { it.canPlay() }
                        if (videoIdx != -1) return hosterIdx to videoIdx
                    }

                    is HosterState.Idle, is HosterState.Error -> {}
                }
            }
            return -1 to -1
        }

        // Links such as file downloads only get their url from resolveVideo, right before playing
        private fun Video.canPlay(): Boolean = videoUrl.isNotEmpty() || !initialized

        /**
         * Whether mpv's [errorMessage] means the hoster sends something that isn't media, such as a
         * playlist only an updated extension could decrypt, or that it is rate limiting. The
         * hoster's other videos would fail the same way, so trying each one only sends the host a
         * burst of requests that keeps it rate limiting.
         */
        fun failsWholeHoster(errorMessage: String): Boolean =
            errorMessage.contains("unrecognized file format", ignoreCase = true) ||
                isRateLimited(errorMessage)

        /** Whether the host answered 429: asking it again for fresh links only extends the limit. */
        fun isRateLimited(errorMessage: String): Boolean =
            RATE_LIMITED.containsMatchIn(errorMessage) || errorMessage.contains("Too Many Requests", ignoreCase = true)

        // A bare "429" also shows up in the ports and URLs of the failing link
        private val RATE_LIMITED = Regex("""\bHTTP error 429\b""", RegexOption.IGNORE_CASE)

        /** [state] with every video not tried yet marked as failed, so the next hoster is picked. */
        fun withUntriedFailed(state: HosterState.Ready): HosterState.Ready = state.copy(
            videoState = state.videoState.map { videoState ->
                if (videoState == Video.State.QUEUE || videoState == Video.State.READY) {
                    Video.State.ERROR
                } else {
                    videoState
                }
            },
        )

        private fun HosterState.Ready.indexOfFirstPlayable(predicate: (Video) -> Boolean): Int {
            return videoList.indices.firstOrNull { idx ->
                val state = videoState[idx]
                (state == Video.State.QUEUE || state == Video.State.READY) && predicate(videoList[idx])
            } ?: -1
        }

        /**
         * Return the first loaded and valid "best" video, based on the criteria in the function `selectBestVideo` above.
         *
         * @param source The source for the episode
         * @param hosterList the list of hosters
         * @return the video, or null if no valid video was found
         */
        suspend fun getBestVideo(
            source: AnimeSource,
            hosterList: List<Hoster>,
            episodeUrl: String = "",
        ): Video? {
            val hosterStates = MutableList<HosterState>(hosterList.size) { HosterState.Idle("") }

            return try {
                withContext(Dispatchers.IO) {
                    hosterList.mapIndexed { hosterIdx, hoster ->
                        async {
                            val hosterState = EpisodeLoader.loadHosterVideos(source, hoster, episodeUrl = episodeUrl)
                            hosterStates[hosterIdx] = hosterState

                            if (hosterState is HosterState.Ready) {
                                val prefIndex = hosterState.videoList.indexOfFirst { it.preferred && !it.initialized }
                                if (prefIndex != -1) {
                                    val video = hosterState.videoList[prefIndex]
                                    hosterStates[hosterIdx] =
                                        (hosterStates[hosterIdx] as HosterState.Ready).getChangedAt(
                                            prefIndex,
                                            video,
                                            Video.State.LOAD_VIDEO,
                                        )

                                    val resolvedVideo = getResolvedVideo(source, video)
                                    if (resolvedVideo?.videoUrl?.isNotEmpty() == true) {
                                        coroutineContext.cancelChildren()
                                        throw EarlyReturnException(resolvedVideo)
                                    }

                                    hosterStates[hosterIdx] =
                                        (hosterStates[hosterIdx] as HosterState.Ready).getChangedAt(
                                            prefIndex,
                                            video,
                                            Video.State.ERROR,
                                        )
                                }
                            }
                        }
                    }.awaitAll()

                    var (hosterIdx, videoIdx) = selectBestVideo(hosterStates)
                    while (hosterIdx != -1) {
                        val hosterState = hosterStates[hosterIdx] as HosterState.Ready
                        val video = hosterState.videoList[videoIdx]
                        hosterStates[hosterIdx] =
                            (hosterStates[hosterIdx] as HosterState.Ready).getChangedAt(
                                videoIdx,
                                video,
                                Video.State.LOAD_VIDEO,
                            )

                        val resolvedVideo = getResolvedVideo(source, video)
                        if (resolvedVideo?.videoUrl?.isNotEmpty() == true) {
                            coroutineContext.cancelChildren()
                            return@withContext resolvedVideo
                        }

                        hosterStates[hosterIdx] =
                            (hosterStates[hosterIdx] as HosterState.Ready).getChangedAt(
                                videoIdx,
                                video,
                                Video.State.ERROR,
                            )
                        val newResult = selectBestVideo(hosterStates)
                        hosterIdx = newResult.first
                        videoIdx = newResult.second
                    }

                    coroutineContext.cancelChildren()
                    return@withContext null
                }
            } catch (e: EarlyReturnException) {
                e.video
            }
        }

        /**
         * Chooses the video to download, honouring the user's quality preference.
         *
         * [maxResolution] is a height cap (e.g. 720). The closest stream at or below the cap wins;
         * if every stream is above it, the lowest one is used. `null`/`0` keeps the usual "best
         * available" behaviour so existing installations don't change until the user picks a cap.
         */
        suspend fun getVideoForDownload(
            source: AnimeSource,
            hosterList: List<Hoster>,
            maxResolution: Int?,
            episodeUrl: String = "",
        ): Video? {
            if (maxResolution == null || maxResolution <= 0) {
                return getBestVideo(source, hosterList, episodeUrl)
            }

            val states = withContext(Dispatchers.IO) {
                hosterList.map { async { EpisodeLoader.loadHosterVideos(source, it, episodeUrl = episodeUrl) } }
                    .awaitAll()
            }
            val candidates = states.filterIsInstance<HosterState.Ready>()
                .flatMap { hoster -> hoster.videoList.zip(hoster.videoState) }
                .filter { (video, state) ->
                    video.videoUrl.isNotEmpty() &&
                        (state == Video.State.READY || state == Video.State.QUEUE)
                }
                .map { it.first }
                .distinctBy { it.videoUrl }

            if (candidates.isEmpty()) return null

            val underCap = candidates
                .filter { (it.resolution ?: 0) in 1..maxResolution }
                .maxByOrNull { it.resolution ?: 0 }
            val aboveCap = candidates
                .filter { (it.resolution ?: 0) > maxResolution }
                .minByOrNull { it.resolution ?: 0 }

            val ordered = (listOfNotNull(underCap, aboveCap) + candidates).distinctBy { it.videoUrl }
            for (video in ordered) {
                val resolved = getResolvedVideo(source, video)
                if (resolved?.videoUrl?.isNotEmpty() == true) {
                    return resolved
                }
            }
            return null
        }

        suspend fun getResolvedVideo(source: AnimeSource?, video: Video): Video? {
            val resolvedVideo = if (source is AnimeHttpSource && !video.initialized) {
                try {
                    source.resolveVideo(video)
                } catch (e: Exception) {
                    if (e is CancellationException) {
                        throw e
                    }

                    null
                }
            } else {
                video
            }

            return resolvedVideo?.copy(initialized = true)
        }
    }
}
