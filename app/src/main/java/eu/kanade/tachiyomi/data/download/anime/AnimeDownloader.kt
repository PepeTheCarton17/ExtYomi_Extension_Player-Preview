package eu.kanade.tachiyomi.data.download.anime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import aniyomi.core.common.torrent.TorrentPreferences
import aniyomi.core.common.torrent.TorrentServerApi
import aniyomi.core.common.torrent.TorrentServerUtils
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.Level
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.LogRedirectionStrategy
import com.arthenica.ffmpegkit.StatisticsCallback
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.UnmeteredSource
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.download.anime.model.AnimeDownload
import eu.kanade.tachiyomi.data.library.anime.AnimeLibraryUpdateNotifier
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.data.torrent.service.TorrentServerService
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.anime.ExternalVideoSource
import eu.kanade.tachiyomi.ui.player.cache.VideoCacheProxy
import eu.kanade.tachiyomi.ui.player.external.ExternalDownloadPolicy
import eu.kanade.tachiyomi.ui.player.external.ExternalPlaybackStore
import eu.kanade.tachiyomi.ui.player.external.ExternalResolverClient
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.utils.DownloadSegmentStamps.Companion.toSegmentType
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.toFFmpegString
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.items.episode.segment.interactor.SetEpisodeSegments
import tachiyomi.domain.items.episode.segment.model.EpisodeSegment
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.storage.service.ensureDirectory
import tachiyomi.i18n.aniyomi.AYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToLong

/**
 * This class is the one in charge of downloading episodes.
 *
 * Its queue contains the list of episodes to download. In order to download them, the downloader
 * subscription must be running and the list of episodes must be sent to them by [downloaderJob].
 *
 * The queue manipulation must be done in one thread (currently the main thread) to avoid unexpected
 * behavior, but it's safe to read it from multiple threads.
 */
class AnimeDownloader(
    private val context: Context,
    private val provider: AnimeDownloadProvider,
    private val cache: AnimeDownloadCache,
    private val sourceManager: AnimeSourceManager = Injekt.get(),
    private val torrentServerApi: TorrentServerApi = Injekt.get(),
    private val torrentServerUtils: TorrentServerUtils = Injekt.get(),
    private val torrentPreferences: TorrentPreferences = Injekt.get(),
    private val setEpisodeSegments: SetEpisodeSegments = Injekt.get(),
) {
    /**
     * Store for persisting downloads across restarts.
     */
    private val store = AnimeDownloadStore(context)

    /**
     * Queue where active downloads are kept.
     */
    private val _queueState = MutableStateFlow<List<AnimeDownload>>(emptyList())
    val queueState = _queueState.asStateFlow()

    // Completed downloads, emitted before the entry leaves the queue, so the player can move the
    // current episode to the downloaded file.
    private val _downloadCompleted = MutableSharedFlow<AnimeDownload>(extraBufferCapacity = 16)
    val downloadCompleted = _downloadCompleted.asSharedFlow()

    /**
     * Notifier for the downloader state and progress.
     */
    private val notifier by lazy { AnimeDownloadNotifier(context) }

    /**
     * Coroutine scope used for download job scheduling
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Job object for download queue management
     */
    private var downloaderJob: Job? = null

    /**
     * Preference for user's choice of external downloader
     */
    private val preferences: DownloadPreferences by injectLazy()

    /**
     * Whether the downloader is running.
     */
    val isRunning: Boolean
        get() = downloaderJob?.isActive ?: false

    init {
        scope.launch {
            val episodes = async { store.restore() }
            addAllToQueue(episodes.await())
        }
    }

    /**
     * Starts the downloader. It doesn't do anything if it's already running or there isn't anything
     * to download.
     *
     * @return true if the downloader is started, false otherwise.
     */
    fun start(): Boolean {
        if (isRunning || queueState.value.isEmpty()) {
            return false
        }

        val pending = queueState.value.filter { it.status != AnimeDownload.State.DOWNLOADED }
        pending.forEach { if (it.status != AnimeDownload.State.QUEUE) it.status = AnimeDownload.State.QUEUE }

        launchDownloaderJob()

        return pending.isNotEmpty()
    }

    /**
     * Stops the downloader.
     */
    fun stop(reason: String? = null) {
        cancelDownloaderJob()
        queueState.value
            .filter { it.status == AnimeDownload.State.DOWNLOADING }
            .forEach { it.status = AnimeDownload.State.ERROR }

        if (reason != null) {
            notifier.onWarning(reason)
            return
        }

        if (queueState.value.isNotEmpty()) {
            notifier.onPaused()
        } else {
            notifier.onComplete()
        }

        AnimeDownloadJob.stop(context)
    }

    /**
     * Pauses the downloader
     */
    fun pause() {
        cancelDownloaderJob()
        queueState.value
            .filter { it.status == AnimeDownload.State.DOWNLOADING }
            .forEach { it.status = AnimeDownload.State.QUEUE }
    }

    /**
     * Pauses the downloader because the network is unavailable, WITHOUT stopping the download worker,
     * so downloads resume automatically once the connection returns instead of erroring out and
     * requiring a manual resume (e.g. losing signal between cell towers on a train).
     */
    fun pauseForNetwork(reason: String) {
        cancelDownloaderJob()
        queueState.value
            .filter { it.status == AnimeDownload.State.DOWNLOADING }
            .forEach { it.status = AnimeDownload.State.QUEUE }
        notifier.onWarning(reason)
    }

    /**
     * Removes everything from the queue.
     */
    fun clearQueue() {
        cancelDownloaderJob()

        internalClearQueue()
        notifier.dismissProgress()
    }

    /**
     * Prepares the jobs to start downloading.
     */
    private fun launchDownloaderJob() {
        if (isRunning) return

        downloaderJob = scope.launch {
            val activeDownloadsFlow = queueState.transformLatest { queue ->
                while (true) {
                    val activeDownloads = queue.asSequence()
                        .filter {
                            it.status.value <= AnimeDownload.State.DOWNLOADING.value
                        } // Ignore completed downloads, leave them in the queue
                        .groupBy { it.source }
                        .toList().take(3) // Concurrently download from 5 different sources
                        .map { (_, downloads) -> downloads.first() }
                    emit(activeDownloads)

                    if (activeDownloads.isEmpty()) break

                    // Suspend until a download enters the ERROR state
                    val activeDownloadsErroredFlow =
                        combine(activeDownloads.map(AnimeDownload::statusFlow)) { states ->
                            states.contains(AnimeDownload.State.ERROR)
                        }.filter { it }
                    activeDownloadsErroredFlow.first()
                }

                if (areAllAnimeDownloadsFinished()) stop()
            }.distinctUntilChanged()

            // Use supervisorScope to cancel child jobs when the downloader job is cancelled
            supervisorScope {
                val downloadJobs = mutableMapOf<AnimeDownload, Job>()

                activeDownloadsFlow.collectLatest { activeDownloads ->
                    val downloadJobsToStop = downloadJobs.filter { it.key !in activeDownloads }
                    downloadJobsToStop.forEach { (download, job) ->
                        job.cancel()
                        downloadJobs.remove(download)
                    }

                    val downloadsToStart = activeDownloads.filter { it !in downloadJobs }
                    downloadsToStart.forEach { download ->
                        downloadJobs[download] = launchDownloadJob(download)
                    }
                }
            }
        }
    }

    /**
     * Launch the job responsible for download a single video
     */
    private fun CoroutineScope.launchDownloadJob(download: AnimeDownload) = launchIO {
        // This try-catch manages the job cancellation
        try {
            downloadEpisode(download)

            // Remove successful download from queue
            if (download.status == AnimeDownload.State.DOWNLOADED) {
                removeFromQueue(download)
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e)
            notifier.onError(e.message)
            stop()
        }
    }

    /**
     * Destroys the downloader subscriptions.
     */
    private fun cancelDownloaderJob() {
        downloaderJob?.cancel()
        downloaderJob = null
    }

    /**
     * Creates a download object for every episode and adds them to the downloads queue.
     *
     * @param anime the anime of the episodes to download.
     * @param episodes the list of episodes to download.
     * @param autoStart whether to start the downloader after enqueing the episodes.
     */
    fun queueEpisodes(
        anime: Anime,
        episodes: List<Episode>,
        autoStart: Boolean,
        changeDownloader: Boolean = false,
        video: Video? = null,
    ) {
        if (episodes.isEmpty()) return

        val source = sourceManager.get(anime.source) as? AnimeHttpSource ?: return
        val wasEmpty = queueState.value.isEmpty()

        val episodesToQueue = episodes.asSequence()
            // Filter out those already downloaded.
            .filter { provider.findEpisodeDir(it.name, it.scanlator, anime.title, source) == null }
            // Add episodes to queue from the start.
            .sortedByDescending { it.sourceOrder }
            // Filter out those already enqueued.
            .filter { episode -> queueState.value.none { it.episode.id == episode.id } }
            // Create a download for each one.
            .map { AnimeDownload(source, anime, it, changeDownloader, video) }
            .toList()

        if (episodesToQueue.isNotEmpty()) {
            addAllToQueue(episodesToQueue)

            // Start downloader if needed
            if (autoStart && wasEmpty) {
                val queuedDownloads =
                    queueState.value.count { it: AnimeDownload -> it.source !is UnmeteredSource }
                val maxDownloadsFromSource = queueState.value
                    .groupBy { it.source }
                    .filterKeys { it !is UnmeteredSource }
                    .maxOfOrNull { it.value.size }
                    ?: 0
                // TODO: show warnings in stable
                if (
                    queuedDownloads > DOWNLOADS_QUEUED_WARNING_THRESHOLD ||
                    maxDownloadsFromSource > EPISODES_PER_SOURCE_QUEUE_WARNING_THRESHOLD
                ) {
                    notifier.onWarning(
                        context.stringResource(AYMR.strings.download_queue_size_warning),
                        WARNING_NOTIF_TIMEOUT_MS,
                        NotificationHandler.openUrl(
                            context,
                            AnimeLibraryUpdateNotifier.HELP_WARNING_URL,
                        ),
                    )
                }
                AnimeDownloadJob.start(context)
            }
        }
    }

    /**
     * Download the video associated with download object
     *
     * @param download the episode to be downloaded.
     */
    private suspend fun downloadEpisode(download: AnimeDownload) {
        val animeDir = provider.getAnimeDir(download.anime.title, download.source)

        val availSpace = DiskUtil.getAvailableStorageSpace(animeDir)
        if (availSpace != -1L && availSpace < MIN_DISK_SPACE) {
            download.status = AnimeDownload.State.ERROR
            notifier.onError(
                context.stringResource(AYMR.strings.download_insufficient_space),
                download.episode.name,
                download.anime.title,
                download.anime.id,
            )
            return
        }

        if (download.anime.source == ExternalVideoSource.ID) {
            val sourceUrl = Injekt.get<ExternalPlaybackStore>().get(download.episode.url)?.sourceUrl
            val localPath = ExternalDownloadPolicy.localMediaPath(download.episode.url)
            if (localPath != null) {
                downloadLocalExternalEpisode(download, animeDir, File(localPath))
                return
            }
            if (ExternalDownloadPolicy.requiresResolverDownload(download.episode.url, sourceUrl) &&
                ExternalResolverClient.isInstalled(context)
            ) {
                downloadExternalEpisode(download, animeDir)
                return
            }
        }

        val episodeDirname = provider.getEpisodeDirName(download.episode.name, download.episode.scanlator)
        val tmpDir = animeDir.ensureDirectory(episodeDirname + TMP_DIR_SUFFIX, context)!!

        try {
            if (download.video == null) {
                // Pull video from network and add them to download object
                val hosters = EpisodeLoader.getHosters(download.episode, download.anime, download.source)
                if (hosters.isEmpty()) {
                    throw Exception(context.stringResource(AYMR.strings.video_list_empty_error))
                }
                val maxResolution = preferences.videoDownloadQuality().get().takeIf { it > 0 }
                val bestVideo = HosterLoader.getVideoForDownload(
                    source = download.source,
                    hosterList = hosters,
                    maxResolution = maxResolution,
                    episodeUrl = download.episode.url,
                )
                    ?: throw Exception(context.stringResource(AYMR.strings.video_list_empty_error))
                download.video = bestVideo
            }

            withIOContext {
                getOrDownloadVideoFile(download, tmpDir)
            }

            if (!isDownloadSuccessful(download, tmpDir)) {
                download.status = AnimeDownload.State.ERROR
                return
            }

            val filename = DiskUtil.buildValidFilename("${download.anime.title} - ${download.episode.name}")
            tmpDir.findFile("${filename}_tmp.mkv")?.delete()
            tmpDir.renameTo(episodeDirname)

            cache.addEpisode(episodeDirname, animeDir, download.anime)

            DiskUtil.createNoMediaFile(tmpDir, context)

            download.status = AnimeDownload.State.DOWNLOADED
            _downloadCompleted.tryEmit(download)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            // If the video threw, it will resume here
            logcat(LogPriority.ERROR, error)
            download.status = AnimeDownload.State.ERROR
            notifier.onError(
                error.message,
                download.episode.name,
                download.anime.title,
                download.anime.id,
            )
        }
    }

    /**
     * Downloads an external URL episode with URL Module's own yt-dlp/FFmpeg. The module writes
     * into a file descriptor owned by ExtYomi, and the finished file is imported into the normal
     * downloads directory/cache so the episode behaves like any other completed download.
     */
    private suspend fun downloadExternalEpisode(download: AnimeDownload, animeDir: UniFile) {
        val tempDir = File(context.cacheDir, "external_downloads").apply { mkdirs() }
        val tempFile = File(tempDir, "download_${download.episode.id}_${System.currentTimeMillis()}.part")
        try {
            download.status = AnimeDownload.State.DOWNLOADING
            val store = Injekt.get<ExternalPlaybackStore>()
            val pageUrl = store.get(download.episode.url)?.sourceUrl ?: download.episode.url
            val result = ExternalResolverClient.download(context, pageUrl, tempFile)
                ?: throw Exception(context.stringResource(AYMR.strings.external_download_url_module_failed))
            if (!tempFile.isFile || tempFile.length() <= 0L) {
                throw Exception(context.stringResource(AYMR.strings.external_download_url_module_failed))
            }
            finishExternalEpisodeDownload(download, animeDir, tempFile, result.ext)
        } catch (error: Throwable) {
            handleExternalDownloadFailure(download, error)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    /**
     * Copies a video shared from the device into the downloads directory without involving URL
     * Module or ffmpeg. Shared videos are already supported local files.
     */
    private suspend fun downloadLocalExternalEpisode(
        download: AnimeDownload,
        animeDir: UniFile,
        sourceFile: File,
    ) {
        try {
            download.status = AnimeDownload.State.DOWNLOADING
            if (!sourceFile.isFile || sourceFile.length() <= 0L) {
                throw Exception(context.stringResource(AYMR.strings.external_download_video_failed))
            }
            finishExternalEpisodeDownload(download, animeDir, sourceFile, sourceFile.extension)
        } catch (error: Throwable) {
            handleExternalDownloadFailure(download, error)
        }
    }

    private suspend fun finishExternalEpisodeDownload(
        download: AnimeDownload,
        animeDir: UniFile,
        sourceFile: File,
        extensionHint: String?,
    ) {
        val episodeDirName = provider.getEpisodeDirName(download.episode.name, download.episode.scanlator)
        val episodeDir = animeDir.ensureDirectory(episodeDirName, context)
            ?: throw Exception(context.stringResource(AYMR.strings.external_download_video_failed))
        val baseName = DiskUtil.buildValidFilename("${download.anime.title} - ${download.episode.name}")
        val extension = extensionHint
            ?.lowercase()
            ?.takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
            ?: "mp4"
        val target = episodeDir.createFile("$baseName.$extension")
            ?: throw Exception(context.stringResource(AYMR.strings.external_download_video_failed))
        sourceFile.inputStream().use { input ->
            target.openOutputStream().use { output -> input.copyTo(output) }
        }
        DiskUtil.createNoMediaFile(episodeDir, context)
        cache.addEpisode(episodeDirName, animeDir, download.anime)
        download.status = AnimeDownload.State.DOWNLOADED
        _downloadCompleted.tryEmit(download)
    }

    private fun handleExternalDownloadFailure(download: AnimeDownload, error: Throwable) {
        if (error is CancellationException) throw error
        logcat(LogPriority.ERROR, error)
        download.status = AnimeDownload.State.ERROR
        notifier.onError(
            error.message,
            download.episode.name,
            download.anime.title,
            download.anime.id,
        )
    }

    /**
     * Gets the video file if already downloaded, otherwise downloads it
     *
     * @param download the download of the video.
     * @param tmpDir the temporary directory of the download.
     */
    private suspend fun getOrDownloadVideoFile(
        download: AnimeDownload,
        tmpDir: UniFile,
    ) {
        val video = download.video!!

        video.status = Video.State.LOAD_VIDEO

        var progressJob: Job? = null
        var isExternal = false

        // Get filename from download info
        val filename = DiskUtil.buildValidFilename(download.episode.name)

        // Delete temp file if it exists
        tmpDir.findFile("$filename.tmp")?.delete()

        // Try to find the video file
        val videoFile = tmpDir.listFiles()?.firstOrNull { it.name!!.startsWith("$filename.mkv") }

        try {
            // If the video is already downloaded, do nothing. Otherwise download from network
            val file = when {
                videoFile != null -> videoFile
                else -> {
                    notifier.onProgressChange(download)

                    download.status = AnimeDownload.State.DOWNLOADING
                    download.progress = 0

                    // If videoFile is not existing then download it
                    if (preferences.useExternalDownloader().get() == download.changeDownloader) {
                        progressJob = scope.launch {
                            while (download.status == AnimeDownload.State.DOWNLOADING) {
                                delay(50)
                                notifier.onProgressChange(download)
                            }
                        }

                        // FFmpeg's bundled OpenSSL has no usable Android CA store, and its own
                        // HLS demuxer doesn't pass TLS options to segment requests. Fetch every
                        // remote URL through the app's local HTTP proxy (OkHttp trusts the
                        // Android certificate store) so HTTPS playlists, segments, audio and
                        // subtitles all work.
                        val proxy = createDownloadProxy()
                        if (proxy != null) {
                            val originalVideo = download.video
                            val headers = video.headers ?: download.source.headers
                            download.video = video.proxiedForDownload(proxy, headers)
                            try {
                                downloadVideo(download, tmpDir, filename)
                            } finally {
                                download.video = originalVideo
                                proxy.stop()
                            }
                        } else {
                            downloadVideo(download, tmpDir, filename)
                        }
                    } else {
                        isExternal = true
                        val betterFileName = DiskUtil.buildValidFilename(
                            "${download.anime.title} - ${download.episode.name}",
                        )
                        downloadVideoExternal(download.video!!, download.source, tmpDir, betterFileName)
                    }
                }
            }

            video.videoUrl = file.uri.path ?: ""
            download.progress = 100
            video.status = Video.State.READY
            if (!isExternal) {
                stopHttpServer(download)
            }
            progressJob?.cancel()
        } catch (e: Exception) {
            stopHttpServer(download)
            if (e is CancellationException) throw e
            video.status = Video.State.ERROR
            logcat(LogPriority.ERROR, e) {
                "Failed to download ${download.episode.name} (${download.anime.title}): ${e.message}"
            }
            notifier.onError(e.message, download.episode.name, download.anime.title, download.anime.id)
            progressJob?.cancel()
        }
    }

    private fun createDownloadProxy(): VideoCacheProxy? {
        return runCatching {
            VideoCacheProxy(
                client = Injekt.get<NetworkHelper>().client,
                store = VideoCacheProxy.sharedStore(context),
                prefetchEnabled = { false },
                cachingEnabled = { false },
                retryFailedParts = { false },
            )
        }.getOrNull()
    }

    private fun Video.proxiedForDownload(proxy: VideoCacheProxy, headers: okhttp3.Headers): Video {
        fun proxied(url: String): String {
            if (!url.startsWith("http", ignoreCase = true)) return url
            val host = url.toUri().host
            if (host == "127.0.0.1" || host == "localhost") return url
            return proxy.proxyUrl(url, requiredHeaders = headers) ?: url
        }
        return copy(
            videoUrl = proxied(videoUrl),
            subtitleTracks = subtitleTracks.map { it.copy(url = proxied(it.url)) },
            audioTracks = audioTracks.map { it.copy(url = proxied(it.url)) },
        )
    }

    /**
     * Define a retry routine in order to accommodate some errors that can be raised
     *
     * @param download the download reference
     * @param tmpDir the directory where placing the file
     * @param filename the name to give to download file
     */
    private suspend fun downloadVideo(
        download: AnimeDownload,
        tmpDir: UniFile,
        filename: String,
    ): UniFile {
        return flow {
            tmpDir.findFile("$filename.tmp")?.delete()
            val videoFile = tmpDir.createFile("$filename.tmp")!!
            try {
                if (torrentPreferences.torrServerEnable().get() && isTorrent(download.video)) {
                    torrentDownload(download, tmpDir, videoFile, filename)
                } else {
                    ffmpegDownload(download, tmpDir, videoFile, filename)
                }
            } catch (e: Exception) {
                videoFile.delete()
                throw e
            }

            emit(videoFile)
        }
            // Retry 3 times, waiting 2, 4 and 8 seconds between attempts.
            .retryWhen { _, attempt ->
                if (attempt < 3) {
                    delay((2L shl attempt.toInt()) * 1000)
                    true
                } else {
                    false
                }
            }
            .flowOn(Dispatchers.IO)
            .first()
    }

    private fun isTorrent(video: Video?): Boolean {
        val url = video?.videoUrl ?: return false
        return url.startsWith("magnet") || url.endsWith(".torrent") || url.startsWith(torrentServerApi.hostUrl)
    }

    private suspend fun torrentDownload(
        download: AnimeDownload,
        tmpDir: UniFile,
        videoFile: UniFile,
        filename: String,
    ) {
        val video = download.video!!
        TorrentServerService.start()
        if (video.videoUrl.startsWith(torrentServerApi.hostUrl)) {
            val hash = video.videoUrl.substringAfter("link=").substringBefore("&")
            val index = video.videoUrl.substringAfter("index=").substringBefore("&").toInt()
            val magnet = "magnet:?xt=urn:btih:$hash&index=$index"
            video.videoUrl = magnet
        }
        val currentTorrent = torrentServerApi.addTorrent(video.videoUrl, video.videoTitle, "", "", false)
        var index = 0
        if (video.videoUrl.contains("index=")) {
            index = try {
                video.videoUrl.substringAfter("index=")
                    .substringBefore("&").toInt()
            } catch (_: Exception) {
                0
            }
        }
        val torrentUrl = torrentServerUtils.getTorrentPlayLink(currentTorrent, index)
        video.videoUrl = torrentUrl
        ffmpegDownload(download, tmpDir, videoFile, filename)
    }

    // ffmpeg is always on safe mode
    private suspend fun ffmpegDownload(
        download: AnimeDownload,
        tmpDir: UniFile,
        videoFile: UniFile,
        filename: String,
    ) {
        val video = download.video!!

        // Resolve the current temp file (it may be recreated before a retry).
        val ffmpegFilename = { (tmpDir.findFile("$filename.tmp") ?: videoFile).uri.toFFmpegString(context) }

        val headers = video.headers ?: download.source.headers
        val headerOptions = if (headers.size == 0) {
            ""
        } else {
            headers.joinToString("", "-headers '", "'") {
                "${it.first}: ${it.second}\r\n"
            }
        }

        // ffmpeg-kit-next's OpenSSL has no Android CA store path: hand it a CA bundle built from
        // the system roots, and only fall back to skipping verification if no bundle is available.
        val caBundle = FfmpegTls.caBundleFile(context)
        var tlsOption = caBundle?.let { "-ca_file \"${it.absolutePath}\"" } ?: "-tls_verify 0"
        val httpOptions = { url: String ->
            buildList {
                if (url.startsWith("http", ignoreCase = true) && headerOptions.isNotBlank()) {
                    add(headerOptions)
                }
                if (url.startsWith("https", ignoreCase = true)) {
                    add(tlsOption)
                }
            }.joinToString(" ")
        }

        FFmpegKitConfig.setLogRedirectionStrategy(LogRedirectionStrategy.ALWAYS_PRINT_LOGS)
        val ffmpegOptions = getFFmpegOptions(video, httpOptions, ffmpegFilename())
        val ffprobeCommand = { file: String, options: String ->
            FFmpegKitConfig.parseArguments(
                "${options.takeIf { it.isNotBlank() }?.plus(" ") ?: ""}-v error -show_entries " +
                    "format=duration -of default=noprint_wrappers=1:nokey=1 \"$file\"",
            )
        }

        var duration = 0L
        var lastLogs = ""

        val logCallback = LogCallback { log ->
            if (log.level <= Level.AV_LOG_WARNING) {
                log.message?.let { message ->
                    lastLogs = (lastLogs + message + "\n").takeLast(4000)
                    logcat(LogPriority.ERROR) { message }
                }
            }
        }

        val statCallback = StatisticsCallback { s ->
            val outTime = (s.time / 1000.0).toLong()

            if (duration != 0L && outTime > 0) {
                download.progress = (100 * outTime / duration).toInt()
            }
        }

        // Duration is only used for the progress percentage: a probe failure (e.g. a host that
        // rejects HEAD/range requests) must not abort the download itself.
        duration = runCatching {
            getDuration(ffprobeCommand(video.videoUrl, httpOptions(video.videoUrl)))
        }.getOrElse { e ->
            logcat(LogPriority.ERROR, e) { "Failed to probe duration of ${download.episode.name}: ${e.message}" }
            null
        }?.toLong() ?: 0L

        suspend fun runFfmpeg(options: Array<String>): Pair<Boolean, String> =
            suspendCancellableCoroutine { continuation ->
                val session = FFmpegKit.executeWithArgumentsAsync(
                    options,
                    {
                        if (it.getReturnCode()?.isValueSuccess() == true) {
                            tmpDir.findFile("$filename.tmp")?.apply {
                                renameTo("$filename.mkv")
                            }
                            continuation.resume(true to "")
                        } else {
                            val error = it.getOutput().orEmpty()
                                .ifBlank { lastLogs }
                                .ifBlank { it.getFailStackTrace().orEmpty() }
                            continuation.resume(false to error)
                        }
                    },
                    logCallback,
                    statCallback,
                )
                continuation.invokeOnCancellation {
                    session.cancel()
                }
            }

        var (success, error) = runFfmpeg(ffmpegOptions)
        if (success) return

        val lowerError = error.lowercase()
        val tlsFailure = lowerError.contains("certificate") ||
            lowerError.contains("issuer") ||
            lowerError.contains("ssl") ||
            lowerError.contains("tls") ||
            lowerError.contains("ca_file")
        if (caBundle != null && tlsFailure) {
            // A host with an incomplete chain or an unsupported option name: retry without
            // certificate verification so the episode still downloads.
            logcat(LogPriority.WARN) {
                "Retrying download of ${download.episode.name} without TLS verification: ${error.take(300)}"
            }
            tlsOption = "-tls_verify 0"
            tmpDir.findFile("$filename.tmp")?.delete()
            tmpDir.createFile("$filename.tmp")
            val retryOptions = getFFmpegOptions(video, httpOptions, ffmpegFilename())
            val retry = runFfmpeg(retryOptions)
            success = retry.first
            error = retry.second
            if (success) return
        }

        val hasExtraTracks = video.subtitleTracks.isNotEmpty() || video.audioTracks.isNotEmpty()
        val retryLower = error.lowercase()
        val trackFailure = retryLower.contains("error opening input") ||
            retryLower.contains("server returned") ||
            retryLower.contains("http error") ||
            retryLower.contains("invalid data found") ||
            retryLower.contains("could not find codec parameters")
        if (hasExtraTracks && trackFailure) {
            // One of the external subtitle/audio inputs failed; retry with just the main video
            // (which still carries its embedded tracks) instead of failing the whole episode.
            logcat(LogPriority.WARN) {
                "Retrying download of ${download.episode.name} without external tracks: ${error.take(300)}"
            }
            tmpDir.findFile("$filename.tmp")?.delete()
            tmpDir.createFile("$filename.tmp")
            val fallbackVideo = video.copy(subtitleTracks = emptyList(), audioTracks = emptyList())
            val fallbackOptions = getFFmpegOptions(fallbackVideo, httpOptions, ffmpegFilename())
            val (fallbackSuccess, fallbackError) = runFfmpeg(fallbackOptions)
            if (fallbackSuccess) return
            throw Exception(fallbackError.ifBlank { "Error in ffmpeg!" })
        }

        throw Exception(error.ifBlank { "Error in ffmpeg!" })
    }

    private fun getFFmpegOptions(
        video: Video,
        networkOptions: (String) -> String,
        ffmpegFilename: String,
    ): Array<String> {
        val subtitleTracks = video.subtitleTracks.filter { it.url.isNotBlank() }
        val audioTracks = video.audioTracks.filter { it.url.isNotBlank() }

        fun formatInputs(tracks: List<Track>) = tracks.joinToString(" ", postfix = " ") {
            buildList {
                networkOptions(it.url).takeIf { options -> options.isNotBlank() }?.let(::add)
                add("-i")
                add("\"${it.url}\"")
            }.joinToString(" ")
        }

        fun formatMaps(tracks: List<Track>, type: String, offset: Int = 0) = tracks.indices.joinToString(" ") {
            "-map ${it + 1 + offset}:$type"
        }

        fun formatMetadata(tracks: List<Track>, type: String) = tracks.mapIndexed { i, track ->
            "-metadata:s:$type:$i \"title=${track.lang}\""
        }.joinToString(" ")

        val subtitleInputs = formatInputs(subtitleTracks)
        val subtitleMaps = formatMaps(subtitleTracks, "s")
        val subtitleMetadata = formatMetadata(subtitleTracks, "s")

        val audioInputs = formatInputs(audioTracks)
        val audioMaps = formatMaps(audioTracks, "a", subtitleTracks.size)
        val audioMetadata = formatMetadata(audioTracks, "a")

        val sourceStreamOptions = video.ffmpegStreamArgs.joinToString(" ") { (key, value) ->
            "-$key \"$value\""
        }
        val sourceVideoOptions = video.ffmpegVideoArgs.joinToString(" ") { (key, value) ->
            "-$key \"$value\""
        }

        val videoInput = buildList {
            networkOptions(video.videoUrl).takeIf { it.isNotBlank() }?.let(::add)
            add(sourceStreamOptions)
            add("-i")
            add("\"${video.videoUrl}\"")
        }.filter { it.isNotBlank() }.joinToString(" ")

        val command = listOf(
            videoInput, subtitleInputs, audioInputs,
            "-map 0:v", audioMaps, "-map 0:a?", subtitleMaps, "-map 0:s? -map 0:t?",
            "-f matroska -c:a copy -c:v copy -c:s copy",
            subtitleMetadata, audioMetadata, sourceVideoOptions,
            "\"$ffmpegFilename\" -y",
        )
            .filter(String::isNotBlank)
            .joinToString(" ")

        return FFmpegKitConfig.parseArguments(command)
    }

    private suspend fun getDuration(ffprobeCommand: Array<String>): Float? {
        return suspendCancellableCoroutine { continuation ->
            val session = FFprobeKit.executeWithArgumentsAsync(ffprobeCommand) {
                if (it.getReturnCode()?.isValueSuccess() == true) {
                    continuation.resume(it)
                } else {
                    val output = it.getOutput().orEmpty().trim()
                        .ifBlank { it.getFailStackTrace().orEmpty().trim() }
                        .ifBlank { "ffprobe failed" }
                    continuation.resumeWithException(Exception(output))
                }
            }
            continuation.invokeOnCancellation { session.cancel() }
        }.getOutput().toFloatOrNull()
    }

    private fun stopHttpServer(download: AnimeDownload) {
        val server = download.source.server ?: return
        if (server.isRunning()) {
            server.stop()
        }
    }

    /**
     * Returns the observable which downloads the video with an external downloader.
     *
     * @param video the video to download.
     * @param source the source of the video.
     * @param tmpDir the temporary directory of the download.
     * @param filename the filename of the video.
     */
    private suspend fun downloadVideoExternal(
        video: Video,
        source: AnimeHttpSource,
        tmpDir: UniFile,
        filename: String,
    ): UniFile {
        try {
            val file = tmpDir.createFile("${filename}_tmp.mkv")!!
            withUIContext {
                context.copyToClipboard("Episode download location", tmpDir.filePath!!.substringBeforeLast("_tmp"))
            }

            // TODO: support other file formats!!
            // start download with intent
            val pm = context.packageManager
            val pkgName = preferences.externalDownloaderSelection().get()
            val intent: Intent
            if (pkgName.isNotEmpty()) {
                intent = pm.getLaunchIntentForPackage(pkgName) ?: throw Exception(
                    "Launch intent not found",
                )
                when {
                    // 1DM
                    pkgName.startsWith("idm.internet.download.manager") -> {
                        val headers = (video.headers ?: source.headers).toMap()
                        val bundle = Bundle()
                        for ((key, value) in headers) {
                            bundle.putString(key, value)
                        }

                        intent.apply {
                            component = ComponentName(
                                pkgName,
                                "idm.internet.download.manager.Downloader",
                            )
                            action = Intent.ACTION_VIEW
                            data = video.videoUrl.toUri()

                            putExtra("extra_filename", "$filename.mkv")
                            putExtra("extra_headers", bundle)
                        }
                    }
                    // ADM
                    pkgName.startsWith("com.dv.adm") -> {
                        val headers = (video.headers ?: source.headers).toList()
                        val bundle = Bundle()
                        headers.forEach { a ->
                            bundle.putString(
                                a.first,
                                a.second.replace("http", "h_ttp"),
                            )
                        }

                        intent.apply {
                            component = ComponentName(pkgName, "$pkgName.AEditor")
                            action = Intent.ACTION_VIEW
                            putExtra(
                                "com.dv.get.ACTION_LIST_ADD",
                                "${video.videoUrl.toUri()}<info>$filename.mkv",
                            )
                            putExtra(
                                "com.dv.get.ACTION_LIST_PATH",
                                tmpDir.filePath!!.substringBeforeLast("_"),
                            )
                            putExtra("android.media.intent.extra.HTTP_HEADERS", bundle)
                        }
                        file.delete()
                        tmpDir.delete()
                        queueState.value.find { anime -> anime.video == video }?.let { download ->
                            download.status = AnimeDownload.State.DOWNLOADED
                            // Delete successful downloads from queue
                            if (download.status == AnimeDownload.State.DOWNLOADED) {
                                // Remove downloaded episode from queue
                                removeFromQueue(download)
                            }
                            if (areAllAnimeDownloadsFinished()) {
                                stop()
                            }
                        }
                    }
                }
            } else {
                intent = Intent(Intent.ACTION_VIEW).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    setDataAndType(video.videoUrl.toUri(), "video/*")
                    putExtra("extra_filename", filename)
                }
            }
            context.startActivity(intent)
            return file
        } catch (e: Exception) {
            tmpDir.findFile("${filename}_tmp.mkv")?.delete()
            throw e
        }
    }

    /**
     * Checks if the download was successful.
     *
     * @param download the download to check.
     * @param tmpDir the directory where the download is currently stored.
     */
    private fun isDownloadSuccessful(
        download: AnimeDownload,
        tmpDir: UniFile,
    ): Boolean {
        val downloadedVideo = tmpDir.listFiles().orEmpty().filterNot { it.extension == ".tmp" }
        return downloadedVideo.size == 1
    }

    /**
     * Checks if the download was successful.
     *
     * @param download the download to check.
     * @param animeDir the anime directory of the download.
     * @param tmpDir the directory where the download is currently stored.
     * @param dirname the real (non temporary) directory name of the download.
     */
    private suspend fun ensureSuccessfulAnimeDownload(
        download: AnimeDownload,
        animeDir: UniFile,
        tmpDir: UniFile,
        dirname: String,
    ) {
        // Ensure that the episode folder has the full video
        val downloadedVideo = tmpDir.listFiles().orEmpty().filterNot { it.extension == ".tmp" }

        download.status = if (downloadedVideo.size == 1) {
            // Only rename the directory if it's downloaded
            val filename = DiskUtil.buildValidFilename("${download.anime.title} - ${download.episode.name}")
            tmpDir.findFile("${filename}_tmp.mkv")?.delete()
            tmpDir.renameTo(dirname)

            cache.addEpisode(dirname, animeDir, download.anime)

            DiskUtil.createNoMediaFile(tmpDir, context)

            saveSourceSegments(download, downloadedVideo.first().length())

            AnimeDownload.State.DOWNLOADED
        } else {
            throw Exception("Unable to finalize download")
        }
    }

    /**
     * Saves the source's opening/ending timestamps of the downloaded video, which the file doesn't
     * carry, so the player can skip them offline. Replaces those of an earlier download.
     */
    private suspend fun saveSourceSegments(download: AnimeDownload, fileSize: Long) {
        val video = download.video ?: return
        val now = System.currentTimeMillis()
        // Without the file's size the segments couldn't be matched to it; still clear the old ones
        val segments = video.timestamps
            .filter { fileSize > 0 && it.end > it.start }
            .mapNotNull { stamp ->
                EpisodeSegment(
                    episodeId = download.episode.id,
                    type = stamp.type.toSegmentType() ?: return@mapNotNull null,
                    source = EpisodeSegment.Source.Source,
                    startMs = (stamp.start * 1000).roundToLong(),
                    endMs = (stamp.end * 1000).roundToLong(),
                    fileSize = fileSize,
                    updatedAt = now,
                )
            }
            .distinctBy { it.type }
        try {
            setEpisodeSegments.await(download.episode.id, EpisodeSegment.Source.Source, segments)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Failed to save the source's timestamps of ${download.episode.name}" }
        }
    }

    /**
     * Returns true if all the queued downloads are in DOWNLOADED or ERROR state.
     */
    private fun areAllAnimeDownloadsFinished(): Boolean {
        return queueState.value.none { it.status.value <= AnimeDownload.State.DOWNLOADING.value }
    }

    private fun addAllToQueue(downloads: List<AnimeDownload>) {
        _queueState.update {
            downloads.forEach { download ->
                download.status = AnimeDownload.State.QUEUE
            }
            store.addAll(downloads)
            it + downloads
        }
    }

    private fun removeFromQueue(download: AnimeDownload) {
        _queueState.update {
            store.remove(download)
            if (download.status == AnimeDownload.State.DOWNLOADING || download.status == AnimeDownload.State.QUEUE) {
                download.status = AnimeDownload.State.NOT_DOWNLOADED
            }
            it - download
        }
    }

    private inline fun removeFromQueueIf(predicate: (AnimeDownload) -> Boolean) {
        _queueState.update { queue ->
            val downloads = queue.filter { predicate(it) }
            store.removeAll(downloads)
            downloads.forEach { download ->
                if (download.status == AnimeDownload.State.DOWNLOADING ||
                    download.status == AnimeDownload.State.QUEUE
                ) {
                    download.status = AnimeDownload.State.NOT_DOWNLOADED
                }
            }
            queue - downloads.toSet()
        }
    }

    fun removeFromQueue(episodes: List<Episode>) {
        val episodeIds = episodes.map { it.id }
        removeFromQueueIf { it.episode.id in episodeIds }
    }

    fun removeFromQueue(anime: Anime) {
        removeFromQueueIf { it.anime.id == anime.id }
    }

    private fun internalClearQueue() {
        _queueState.update {
            it.forEach { download ->
                if (download.status == AnimeDownload.State.DOWNLOADING ||
                    download.status == AnimeDownload.State.QUEUE
                ) {
                    download.status = AnimeDownload.State.NOT_DOWNLOADED
                }
            }
            store.clear()
            emptyList()
        }
    }

    fun updateQueue(downloads: List<AnimeDownload>) {
        if (queueState == downloads) return

        if (downloads.isEmpty()) {
            clearQueue()
            stop()
            return
        }

        val wasRunning = isRunning

        pause()
        internalClearQueue()
        addAllToQueue(downloads)

        if (wasRunning) {
            start()
        }
    }

    companion object {
        const val TMP_DIR_SUFFIX = "_tmp"
        const val WARNING_NOTIF_TIMEOUT_MS = 30_000L
        const val EPISODES_PER_SOURCE_QUEUE_WARNING_THRESHOLD = 10
        private const val DOWNLOADS_QUEUED_WARNING_THRESHOLD = 20
    }
}

// Arbitrary minimum required space to start a download: 200 MB
private const val MIN_DISK_SPACE = 200L * 1024 * 1024
