package eu.kanade.tachiyomi.ui.player.loader

import android.content.Context
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.download.anime.LinkTimeoutException
import eu.kanade.tachiyomi.data.download.anime.withLinkTimeout
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.getChangedAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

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
        fun selectNextInOrder(
            hosterState: List<HosterState>,
            excluded: (Int, Video) -> Boolean = { _, _ -> false },
        ): Pair<Int, Int>? {
            hosterState.forEachIndexed { hosterIdx, state ->
                if (state !is HosterState.Ready) return@forEachIndexed
                val videoIdx = state.indexOfFirstPlayable { video ->
                    video.preferred && !excluded(hosterIdx, video)
                }
                if (videoIdx != -1) return hosterIdx to videoIdx
            }

            hosterState.forEachIndexed { hosterIdx, state ->
                when (state) {
                    is HosterState.Loading -> return null

                    is HosterState.Ready -> {
                        val videoIdx = state.indexOfFirstPlayable { video ->
                            video.canPlay() && !excluded(hosterIdx, video)
                        }
                        if (videoIdx != -1) return hosterIdx to videoIdx
                    }

                    is HosterState.Idle, is HosterState.Error -> {}
                }
            }
            return -1 to -1
        }

        /**
         * Name shown while switching videos after a failure: the hoster name, or the video title
         * (server/quality) for sources without a hoster list, whose holder name is internal.
         */
        fun switchTargetName(state: HosterState.Ready, video: Video?): String {
            if (state.name != Hoster.NO_HOSTER_LIST) return state.name
            return video?.videoTitle?.trim()?.takeIf { it.isNotEmpty() } ?: state.name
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
                errorMessage.contains("recognize file format", ignoreCase = true) ||
                isRateLimited(errorMessage)

        /** Whether the host answered 429: asking it again for fresh links only extends the limit. */
        fun isRateLimited(errorMessage: String): Boolean =
            RATE_LIMITED.containsMatchIn(errorMessage) || errorMessage.contains("Too Many Requests", ignoreCase = true)

        // A bare "429" also shows up in the ports and URLs of the failing link
        private val RATE_LIMITED = Regex("""\bHTTP error 429\b""", RegexOption.IGNORE_CASE)

        /**
         * [state] with the untried videos marked as failed for this failover chain. Qualities that
         * already played (`READY`) keep their state: one quality failing must never mark a working
         * quality as broken.
         */
        fun withUntriedFailed(state: HosterState.Ready): HosterState.Ready = state.copy(
            videoState = state.videoState.map { videoState ->
                if (videoState == Video.State.QUEUE) Video.State.ERROR else videoState
            },
        )

        /**
         * Combines a freshly extracted [refreshed] list with the previously [previous] state.
         * The fresh links are always kept (signed URLs expire, especially HLS ones): the failed
         * title is marked `ERROR` when [markFailedError] is true and every other fresh quality
         * starts as `QUEUE` so stale failures from an earlier attempt cannot poison it. A manual
         * retry (markFailedError = false) revives only the clicked title and keeps the other
         * previously failed qualities as `ERROR`.
         */
        fun mergeRefreshedState(
            previous: HosterState.Ready?,
            refreshed: HosterState.Ready,
            failedTitle: String?,
            markFailedError: Boolean = true,
        ): HosterState.Ready {
            val oldByTitle = mutableMapOf<String, Int>()
            previous?.videoList?.forEachIndexed { index, video ->
                oldByTitle.putIfAbsent(video.videoTitle.trim().lowercase(), index)
            }
            val failedKey = failedTitle?.trim()?.lowercase()
            val states = MutableList(refreshed.videoList.size) { Video.State.QUEUE }
            for (index in refreshed.videoList.indices) {
                val titleKey = refreshed.videoList[index].videoTitle.trim().lowercase()
                if (failedKey != null && titleKey == failedKey) {
                    states[index] = if (markFailedError) Video.State.ERROR else Video.State.QUEUE
                    continue
                }
                if (!markFailedError) {
                    val oldIndex = oldByTitle[titleKey]
                    if (oldIndex != null && previous?.videoState?.getOrNull(oldIndex) == Video.State.ERROR) {
                        states[index] = Video.State.ERROR
                    }
                }
            }
            return refreshed.copy(videoState = states)
        }

        private fun HosterState.Ready.indexOfFirstPlayable(predicate: (Video) -> Boolean): Int {
            return videoList.indices.firstOrNull { idx ->
                val state = videoState[idx]
                (state == Video.State.QUEUE || state == Video.State.READY) && predicate(videoList[idx])
            } ?: -1
        }

        /**
         * Compatibility entry point for the cast sources ported from Animetail. Tries hosters in
         * priority order, skipping videos rejected by [isExcluded], and resolves the first one
         * that works. Uses the same hoster cache, lazy hosters and resolution as [getBestVideo].
         */
        suspend fun getBestHosterVideo(
            context: Context,
            source: AnimeSource,
            hosterList: List<Hoster>,
            useCache: Boolean = true,
            isExcluded: (Hoster, Video) -> Boolean = { _, _ -> false },
        ): Pair<Hoster, Video>? {
            hosterList.forEach { hoster ->
                if (!useCache) HosterCache.shared().invalidateVideos(source.id, hoster)
                val hosterState = EpisodeLoader.loadHosterVideos(source, hoster)
                if (hosterState !is HosterState.Ready) return@forEach
                val candidates = hosterState.videoList.indices
                    .filter { index ->
                        hosterState.videoState[index] == Video.State.QUEUE &&
                            !isExcluded(hoster, hosterState.videoList[index])
                    }
                    .sortedByDescending { hosterState.videoList[it].preferred }
                candidates.forEach { videoIdx ->
                    val resolvedVideo = getResolvedVideo(source, hosterState.videoList[videoIdx])
                    if (resolvedVideo?.videoUrl?.isNotEmpty() == true) return hoster to resolvedVideo
                }
            }
            return null
        }

        suspend fun getBestVideo(context: Context, source: AnimeSource, hosterList: List<Hoster>): Video? =
            getBestHosterVideo(context, source, hosterList)?.second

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
        private val RESOLUTION_IN_TITLE = Regex("""\b(\d{3,4})p\b""", RegexOption.IGNORE_CASE)

        /** Audio-only entries ("DASH solo audio") use a still image as their video stream. */
        private fun Video.isAudioOnlyPlaceholder(): Boolean =
            videoTitle.contains("solo audio", ignoreCase = true) ||
                ffmpegVideoArgs.any { (key, value) -> key == "map" && value == "-0:v" }

        private fun Video.effectiveResolution(): Int =
            resolution?.takeIf { it > 0 }
                ?: RESOLUTION_IN_TITLE.find(videoTitle)?.groupValues?.get(1)?.toIntOrNull()
                ?: 0

        /**
         * Like [getBestVideo], but returns the hoster too and tries hosters one at a time in
         * priority order, skipping videos that already failed. Used by the downloader so it can
         * retry with a fresh link from the same hoster or move on to the next one.
         *
         * @param useCache whether cached video lists can be reused.
         * @param stepTimeout limits each extraction, so one stuck server doesn't use up the time the
         * others need.
         * @param isExcluded skips videos that already failed, e.g. in a previous download attempt.
         * It receives the video before it's resolved.
         * @param maxResolution optional height cap from the video download quality preference.
         */
        suspend fun getBestHosterVideo(
            source: AnimeSource,
            hosterList: List<Hoster>,
            useCache: Boolean = true,
            stepTimeout: Duration? = null,
            isExcluded: (Hoster, Video) -> Boolean = { _, _ -> false },
            maxResolution: Int? = null,
        ): Pair<Hoster, Video>? {
            suspend fun <T> step(block: suspend () -> T): T? {
                if (stepTimeout == null) return block()
                return try {
                    withLinkTimeout(stepTimeout, block)
                } catch (_: LinkTimeoutException) {
                    null
                }
            }

            val cap = maxResolution?.takeIf { it > 0 }
            hosterList.forEach { hoster ->
                val hosterState = step {
                    EpisodeLoader.loadHosterVideos(source, hoster, useCache = useCache)
                }?.markExcluded { isExcluded(hoster, it) }
                if (hosterState !is HosterState.Ready) return@forEach

                val available = hosterState.videoList.indices
                    .filter { hosterState.videoState[it] == Video.State.QUEUE }
                    .map { hosterState.videoList[it] }
                val candidates = if (cap == null) {
                    available.sortedByDescending { it.preferred }
                } else {
                    // Never download an audio-only placeholder when a real video stream is available.
                    val videos = available.filterNot { it.isAudioOnlyPlaceholder() }
                    val pool = videos.ifEmpty { available }
                    val underCap = pool
                        .filter { it.effectiveResolution() in 1..cap }
                        .sortedWith(
                            compareByDescending<Video> { it.effectiveResolution() }
                                .thenByDescending { it.preferred },
                        )
                    val aboveCap = pool
                        .filter { it.effectiveResolution() > cap }
                        .sortedWith(
                            compareBy<Video> { it.effectiveResolution() }
                                .thenByDescending { it.preferred },
                        )
                    val unknown = pool
                        .filter { it.effectiveResolution() == 0 && !it.isAudioOnlyPlaceholder() }
                        .sortedByDescending { it.preferred }
                    (underCap + aboveCap + unknown).distinctBy { it.videoUrl }
                }
                candidates.forEach { video ->
                    val resolvedVideo = step { getResolvedVideo(source, video) }
                    if (resolvedVideo?.videoUrl?.isNotEmpty() == true) return hoster to resolvedVideo
                }
            }
            return null
        }

        private fun HosterState.markExcluded(isExcluded: (Video) -> Boolean): HosterState {
            if (this !is HosterState.Ready) return this
            return copy(
                videoState = videoState.mapIndexed { idx, state ->
                    if (isExcluded(videoList[idx])) Video.State.ERROR else state
                },
            )
        }

        suspend fun getVideoForDownload(
            source: AnimeSource,
            hosterList: List<Hoster>,
            maxResolution: Int?,
            episodeUrl: String = "",
        ): Video? {
            val capped = maxResolution != null && maxResolution > 0
            if (!capped) {
                val best = getBestVideo(source, hosterList, episodeUrl)
                if (best == null || !best.isAudioOnlyPlaceholder()) return best
                // The first entry was an audio-only still; if a real video entry exists prefer it.
                return findDownloadCandidate(source, hosterList, episodeUrl, maxResolution = null) ?: best
            }

            return findDownloadCandidate(source, hosterList, episodeUrl, maxResolution!!)
        }

        private suspend fun findDownloadCandidate(
            source: AnimeSource,
            hosterList: List<Hoster>,
            episodeUrl: String,
            maxResolution: Int?,
        ): Video? {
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

            // Never download an audio-only placeholder when a real video stream is available.
            val videos = candidates.filterNot { it.isAudioOnlyPlaceholder() }
            val pool = videos.ifEmpty { candidates }

            val ordered = if (maxResolution == null) {
                pool
            } else {
                val underCap = pool
                    .filter { it.effectiveResolution() in 1..maxResolution }
                    .maxByOrNull { it.effectiveResolution() }
                val aboveCap = pool
                    .filter { it.effectiveResolution() > maxResolution }
                    .minByOrNull { it.effectiveResolution() }
                (listOfNotNull(underCap, aboveCap) + pool).distinctBy { it.videoUrl }
            }
            for (video in ordered) {
                val resolved = getResolvedVideo(source, video)
                if (resolved?.videoUrl?.isNotEmpty() == true) {
                    return resolved
                }
            }
            return null
        }

        suspend fun getResolvedVideo(source: AnimeSource?, video: Video): Video? {
            if (source is AnimeHttpSource && !video.initialized) {
                // Resolving can hit a transient network/signing failure; one retry avoids marking
                // a working HLS quality as broken on a single blip.
                repeat(2) { attempt ->
                    try {
                        val resolved = source.resolveVideo(video)
                        val playableUrl = normalizePlayableVideoUrl(resolved?.videoUrl)
                        if (resolved != null && playableUrl != null) {
                            return resolved.copy(videoUrl = playableUrl, initialized = true)
                        }
                        if (resolved != null) {
                            logcat(LogPriority.WARN) {
                                "Video '${video.videoTitle}' resolved to an unplayable URL; skipping it"
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        logcat(LogPriority.WARN, e) {
                            "Failed to resolve video '${video.videoTitle}' (attempt ${attempt + 1})"
                        }
                    }
                    if (attempt == 0) delay(250)
                }
                return null
            }
            val playableUrl = normalizePlayableVideoUrl(video.videoUrl)
            if (playableUrl == null) {
                logcat(LogPriority.WARN) {
                    "Video '${video.videoTitle}' has an unplayable URL; skipping it"
                }
                return null
            }
            return video.copy(videoUrl = playableUrl, initialized = true)
        }

        /**
         * Returns a URL mpv can open, or null for placeholders some hosters return when a video is
         * unavailable (relative paths such as `/embed/novideo.mp4`, the literal `null`, etc.).
         * Rejecting them here lets playback move to the next quality immediately instead of
         * handing an invalid path to mpv.
         */
        internal fun normalizePlayableVideoUrl(url: String?): String? {
            val trimmed = url?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val candidate = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
            val lower = candidate.lowercase()
            if (lower == "null" || lower.startsWith("about:") || lower.startsWith("javascript:")) {
                return null
            }
            if (candidate.startsWith("/")) return null
            val scheme = candidate.substringBefore(':', missingDelimiterValue = "")
            if (
                scheme.isEmpty() ||
                !scheme.first().isLetter() ||
                scheme.any { !it.isLetterOrDigit() && it !in "+-." }
            ) {
                return null
            }
            val path = lower.substringBefore('?').substringBefore('#')
            if (path == "novideo.mp4" || path.endsWith("/novideo.mp4")) return null
            return candidate
        }
    }
}
