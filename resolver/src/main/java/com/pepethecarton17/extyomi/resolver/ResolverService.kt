package com.pepethecarton17.extyomi.resolver

import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

/**
 * Bound service behind ExtYomi's generic URL resolver. yt-dlp handles video pages and gallery-dl
 * covers image/audio galleries; a redirect/OpenGraph fallback handles share links that those
 * extractors reject. Media extraction stays generic; hosts rejected by the default extractor
 * retry with an alternative extractor mode and a public embed metadata fallback when needed.
 */
class ResolverService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private val fallbackExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "ExtYomiResolverFallback").apply { isDaemon = true }
    }
    private val activeRequests = ConcurrentHashMap<String, ResolveCancellation>()
    private val replyHandler = Handler(Looper.getMainLooper()) { message ->
        // Capture replyTo before the Looper recycles this Message; reading it inside the
        // worker would see null and the client would wait until its timeout.
        val replyTo = message.replyTo
        val url = message.data?.getString(KEY_URL).orEmpty()
        when (message.what) {
            MSG_RESOLVE -> {
                if (url.isBlank()) {
                    reply(replyTo, error(ResolverErrors.fromRaw("URL vacía")))
                } else {
                    val requestId = message.data?.getString(KEY_REQUEST_ID).orEmpty()
                    val cancellation = ResolveCancellation()
                    if (requestId.isNotBlank()) activeRequests[requestId] = cancellation
                    worker.execute {
                        try {
                            resolve(replyTo, url, cancellation)
                        } finally {
                            if (requestId.isNotBlank()) {
                                activeRequests.remove(requestId, cancellation)
                            }
                        }
                    }
                }
            }
            MSG_CANCEL -> {
                val requestId = message.data?.getString(KEY_REQUEST_ID).orEmpty()
                if (requestId.isNotBlank()) {
                    activeRequests[requestId]?.cancel()
                }
            }
            MSG_DOWNLOAD -> {
                if (url.isBlank()) {
                    reply(replyTo, error(ResolverErrors.fromRaw("URL vacía")))
                } else {
                    val fd = message.data?.parcelableFileDescriptor(KEY_FD)
                    worker.execute { download(replyTo, url, fd) }
                }
            }
        }
        true
    }
    private val messenger = Messenger(replyHandler)

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        activeRequests.values.forEach { it.cancel() }
        activeRequests.clear()
        worker.shutdownNow()
        fallbackExecutor.shutdownNow()
        super.onDestroy()
    }

    /**
     * Downloads [url] with the module's own yt-dlp/FFmpeg and copies the finished file into the
     * file descriptor supplied by ExtYomi, so no external downloader app is needed.
     */
    private fun download(replyTo: Messenger?, url: String, pfd: ParcelFileDescriptor?) {
        if (pfd == null) {
            reply(replyTo, error(ResolverErrors.generic("No se pudo descargar el video")))
            return
        }
        val workDir = File(cacheDir, "download-${System.currentTimeMillis()}").apply { mkdirs() }
        val cookieFile = File(workDir, "cookies.txt")
        try {
            YoutubeDL.getInstance().init(applicationContext)
            YtDlpMaintenance.ensureFresh(applicationContext)
            var lastFailure: Throwable? = null
            fun attempt(targetUrl: String, syndication: Boolean = false): File? {
                val attemptDir = File(workDir, "attempt-${System.nanoTime()}").apply { mkdirs() }
                return try {
                    downloadWithYtDlp(targetUrl, cookieFile, attemptDir, syndication)
                } catch (e: Throwable) {
                    lastFailure = e
                    Log.w(TAG, "download attempt failed for $targetUrl", e)
                    null
                }
            }

            var media = attempt(url)
            if (media == null && isTwitterUrl(url)) {
                // Sensitive/age-restricted X/Twitter posts reject yt-dlp's API, but their public
                // embed metadata still points at the direct MP4, which downloads like any video.
                val fallbackUrl = runCatching { fetchVxTwitter(url, null) }
                    .onFailure { Log.w(TAG, "X/Twitter download metadata failed", it) }
                    .getOrNull()
                    ?.videoItems
                    ?.firstNotNullOfOrNull { item ->
                        item.optString("url").takeIf {
                            it.startsWith("http://") || it.startsWith("https://")
                        }
                    }
                if (fallbackUrl != null) {
                    media = attempt(fallbackUrl)
                }
                if (media == null) {
                    media = attempt(url, syndication = true)
                }
            }
            if (media == null) {
                val failure = lastFailure
                    ?.let(ResolverErrors::fromThrowable)
                    ?: ResolverErrors.unsupported("No se pudo descargar el video")
                reply(replyTo, error(failure))
                return
            }
            FileInputStream(media).use { input ->
                FileOutputStream(pfd.fileDescriptor).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
            val extension = media.extension.lowercase().takeIf { it.isNotBlank() } ?: "mp4"
            reply(
                replyTo,
                JSONObject().apply {
                    put("status", "ok")
                    put("ext", extension)
                },
            )
        } catch (e: Throwable) {
            Log.e(TAG, "download failed", e)
            reply(replyTo, error(ResolverErrors.fromThrowable(e)))
        } finally {
            runCatching { pfd.close() }
            runCatching { workDir.deleteRecursively() }
        }
    }

    private fun downloadWithYtDlp(
        targetUrl: String,
        cookieFile: File,
        outDir: File,
        syndication: Boolean,
    ): File {
        val request = YoutubeDLRequest(targetUrl)
        request.addOption("-f", "bv*+ba/b")
        request.addOption("-S", "res:720")
        request.addOption("--merge-output-format", "mp4")
        request.addOption("--no-playlist")
        request.addOption("--no-warnings")
        request.addOption("--cookies", cookieFile.absolutePath)
        if (syndication) {
            request.addOption("--extractor-args", "twitter:api=syndication")
        }
        request.addOption("-o", File(outDir, "video.%(ext)s").absolutePath)
        YoutubeDL.getInstance().execute(request, "extyomi-dl-${System.nanoTime()}")
        val media = outDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("video.") && !it.name.endsWith(".part") }
            ?.maxByOrNull { it.length() }
        if (media == null || media.length() <= 0L) {
            throw IllegalStateException("No se pudo descargar el video")
        }
        return media
    }

    private fun resolve(replyTo: Messenger?, url: String, cancellation: ResolveCancellation) {
        val cookieFile = File(cacheDir, "resolve-cookies-${System.nanoTime()}.txt")
        var galleryToken: ResolveCancellation? = null
        var playlistToken: ResolveCancellation? = null
        try {
            runCatching { YoutubeDL.getInstance().init(applicationContext) }
                .onFailure { Log.w(TAG, "yt-dlp init failed", it) }
            YtDlpMaintenance.ensureFresh(applicationContext)
            runCatching { cookieFile.delete() }
            cancellation.throwIfCancelled()
            val isTwitter = isTwitterUrl(url)

            // yt-dlp is tried first. A speculative gallery-dl run starts a short time later if
            // yt-dlp is still working, so image/photo links do not have to wait for a full
            // yt-dlp failure before their gallery extraction begins. Video links cancel it.
            val primarySucceeded = AtomicBoolean(false)
            val primaryFailed = AtomicBoolean(false)
            val galleryRan = AtomicBoolean(false)
            val speculativeToken = cancellation.child()
            galleryToken = speculativeToken
            val galleryFuture: Future<GalleryDlRunner.GalleryMedia?> = fallbackExecutor.submit(
                Callable {
                    val deadline = System.currentTimeMillis() + SPECULATIVE_GALLERY_DELAY_MS
                    while (
                        System.currentTimeMillis() < deadline &&
                        !primarySucceeded.get() &&
                        !primaryFailed.get() &&
                        !speculativeToken.isCancelled
                    ) {
                        try {
                            Thread.sleep(50)
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@Callable null
                        }
                    }
                    if (speculativeToken.isCancelled || primarySucceeded.get()) {
                        return@Callable null
                    }
                    galleryRan.set(true)
                    runCatching {
                        GalleryDlRunner.extract(applicationContext, url, cookieFile, speculativeToken)
                    }.onFailure {
                        if (!speculativeToken.isCancelled) {
                            Log.e(TAG, "gallery-dl speculative resolve failed", it)
                        }
                    }.getOrNull()
                },
            )

            var ytdlpFailure: ResolverFailure? = null
            val ytdlpResult = runCatching { resolveWithYtDlp(url, cookieFile, cancellation) }
            val ytdlpResponse = ytdlpResult.getOrNull()
            if (ytdlpResponse == null) {
                val failure = ytdlpResult.exceptionOrNull()
                if (failure != null && failure !is ResolveCancelledException && !cancellation.isCancelled) {
                    Log.e(TAG, "yt-dlp resolve failed", failure)
                    ytdlpFailure = ResolverErrors.fromThrowable(failure)
                }
            }
            if (cancellation.isCancelled) return
            if (ytdlpResponse != null) {
                if (ytdlpResponse.images.isNotEmpty()) {
                    primarySucceeded.set(true)
                    speculativeToken.cancel()
                    val title = ytdlpResponse.title.takeIf { it.isNotBlank() }
                    if (ytdlpResponse.videoItems.isNotEmpty()) {
                        reply(
                            replyTo,
                            galleryWithVideosJson(
                                title = title.orEmpty(),
                                images = ytdlpResponse.images,
                                videos = ytdlpResponse.videoItems,
                                audio = emptyList(),
                            ),
                        )
                    } else {
                        reply(
                            replyTo,
                            galleryJson(
                                GalleryDlRunner.GalleryMedia(
                                    title = title,
                                    images = ytdlpResponse.images,
                                    videos = emptyList(),
                                    audio = emptyList(),
                                    ext = null,
                                ),
                            ),
                        )
                    }
                    return
                }
                if (!ytdlpResponse.audioOnly && !isTwitter) {
                    primarySucceeded.set(true)
                    speculativeToken.cancel()
                    reply(replyTo, ytdlpResponse.json)
                    return
                }
                primarySucceeded.set(true)
                if (isTwitter && !ytdlpResponse.audioOnly) {
                    // X/Twitter posts can mix videos with photos. Ask the lightweight public
                    // metadata fallback first; this avoids running gallery-dl for ordinary
                    // single-video links and also covers posts gallery-dl cannot read.
                    val vx = runCatching { fetchVxTwitter(url, cancellation) }
                        .onFailure { Log.w(TAG, "X/Twitter metadata fallback failed", it) }
                        .getOrNull()
                    if (cancellation.isCancelled) return
                    if (vx != null) {
                        speculativeToken.cancel()
                        if (vx.images.isNotEmpty()) {
                            reply(
                                replyTo,
                                galleryWithVideosJson(
                                    title = vx.title ?: ytdlpResponse.title,
                                    images = vx.images,
                                    videos = ytdlpResponse.videoItems,
                                    audio = emptyList(),
                                ),
                            )
                        } else {
                            reply(replyTo, ytdlpResponse.json)
                        }
                        return
                    }
                }
                // A slideshow/photo post can make yt-dlp return only its music track. If
                // gallery-dl finds the pictures, prefer the gallery with the audio attached.
                // X/Twitter posts can mix videos with photos, so gallery-dl is also awaited
                // (or run now if the speculative task stopped early) when metadata was unavailable.
                var gallery = awaitFuture(galleryFuture, GALLERY_WAIT_SECONDS)
                if (cancellation.isCancelled) return
                if (gallery == null && !galleryRan.get() && !speculativeToken.isCancelled) {
                    gallery = runCatching {
                        GalleryDlRunner.extract(applicationContext, url, cookieFile, speculativeToken)
                    }.onFailure {
                        if (!speculativeToken.isCancelled) {
                            Log.e(TAG, "gallery-dl audio fallback failed", it)
                        }
                    }.getOrNull()
                }
                if (cancellation.isCancelled) return
                if (gallery != null && gallery.images.isNotEmpty()) {
                    if (
                        isTwitter &&
                        !ytdlpResponse.audioOnly &&
                        ytdlpResponse.videoItems.isNotEmpty()
                    ) {
                        val title = gallery.title?.takeIf { it.isNotBlank() }
                            ?: ytdlpResponse.title
                        reply(
                            replyTo,
                            galleryWithVideosJson(
                                title = title,
                                images = gallery.images,
                                videos = ytdlpResponse.videoItems,
                                audio = gallery.audio,
                            ),
                        )
                    } else {
                        reply(replyTo, galleryJson(gallery))
                    }
                } else {
                    reply(replyTo, ytdlpResponse.json)
                }
                return
            }

            // X/Twitter age-restricted/sensitive posts can reject both yt-dlp APIs while their
            // media metadata is still available through the public embed service. Try it before
            // the generic fallbacks; failure falls through to gallery-dl/page/OpenGraph.
            if (isTwitter) {
                val vx = runCatching { fetchVxTwitter(url, cancellation) }
                    .onFailure { Log.w(TAG, "X/Twitter fallback metadata failed", it) }
                    .getOrNull()
                if (cancellation.isCancelled) return
                val vxJson = vx?.let { twitterFallbackJson(it) }
                if (vxJson != null) {
                    speculativeToken.cancel()
                    reply(replyTo, vxJson)
                    return
                }
            }

            // yt-dlp rejected the link. Run the rest of the fallbacks in parallel instead of
            // chaining several Python startups one after another.
            primaryFailed.set(true)
            val pageFuture = fallbackExecutor.submit(Callable { fetchPage(url, cancellation) })
            val fallbackPlaylistToken = cancellation.child()
            playlistToken = fallbackPlaylistToken
            val playlistFuture = fallbackExecutor.submit(
                Callable {
                    runCatching {
                        ytDlpPlaylistImages(url, cookieFile, fallbackPlaylistToken)
                    }.onFailure {
                        if (!fallbackPlaylistToken.isCancelled) {
                            Log.e(TAG, "yt-dlp playlist image fallback failed", it)
                        }
                    }.getOrNull()
                },
            )

            // 1. gallery-dl on the original link (already running speculatively).
            val gallery = awaitFuture(galleryFuture, GALLERY_WAIT_SECONDS)
            if (cancellation.isCancelled) return
            if (gallery != null) {
                fallbackPlaylistToken.cancel()
                reply(replyTo, galleryJson(gallery))
                return
            }
            // 2. Share/short links (e.g. /share/...) often redirect to the canonical post URL
            // that gallery-dl understands. Follow redirects and retry gallery-dl there.
            val page = awaitFuture(pageFuture, PAGE_WAIT_SECONDS)
            if (cancellation.isCancelled) return
            if (page != null && page.finalUrl != url) {
                val redirectedToken = cancellation.child()
                val redirected = runCatching {
                    GalleryDlRunner.extract(applicationContext, page.finalUrl, cookieFile, redirectedToken)
                }.onFailure {
                    if (!redirectedToken.isCancelled) {
                        Log.e(TAG, "gallery-dl redirected resolve failed", it)
                    }
                }.getOrNull()
                if (cancellation.isCancelled) return
                if (redirected != null) {
                    fallbackPlaylistToken.cancel()
                    reply(replyTo, galleryJson(redirected))
                    return
                }
            }
            // 3. Posts mixing image carousel entries with other media: yt-dlp can list the
            // entries with --ignore-no-formats-error even when the standard call fails. Entries
            // without any playable format are photos; their thumbnails are the full images.
            val playlistGallery = awaitFuture(playlistFuture, PLAYLIST_WAIT_SECONDS)
            if (cancellation.isCancelled) return
            if (playlistGallery != null) {
                reply(replyTo, galleryJson(playlistGallery))
                return
            }
            // 4. Generic OpenGraph metadata: single-image posts whose extractor only exposes
            // og:image/og:title on the final page.
            if (page != null) {
                val openGraph = openGraphMedia(page.html, page.finalUrl)
                if (openGraph != null) {
                    reply(replyTo, openGraph)
                    return
                }
            }
            reply(replyTo, error(ytdlpFailure ?: ResolverErrors.generic()))
        } catch (e: ResolveCancelledException) {
            Log.d(TAG, "resolve cancelled")
        } catch (e: Throwable) {
            if (!cancellation.isCancelled) {
                Log.e(TAG, "resolve failed", e)
                reply(replyTo, error(ResolverErrors.fromThrowable(e)))
            }
        } finally {
            galleryToken?.cancel()
            playlistToken?.cancel()
            runCatching { cookieFile.delete() }
        }
    }

    private fun <T> awaitFuture(future: Future<T>?, timeoutSeconds: Long): T? {
        if (future == null) return null
        return try {
            future.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            null
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            future.cancel(true)
            null
        } catch (e: Throwable) {
            Log.d(TAG, "fallback task failed", e)
            null
        }
    }

    private fun resolveWithYtDlp(
        url: String,
        cookieFile: File,
        cancellation: ResolveCancellation,
    ): YtDlpResult {
        return try {
            resolveWithYtDlpAttempt(url, cookieFile, cancellation, syndication = false)
        } catch (e: ResolveCancelledException) {
            throw e
        } catch (firstFailure: Throwable) {
            if (cancellation.isCancelled) throw ResolveCancelledException()
            if (!isTwitterUrl(url)) throw firstFailure
            // X/Twitter age-restricted or sensitive posts often fail with the default API.
            // Retry with yt-dlp's syndication extractor argument before giving up; generic
            // sites never take this path.
            Log.w(TAG, "yt-dlp failed for X/Twitter, retrying with syndication API", firstFailure)
            try {
                resolveWithYtDlpAttempt(url, cookieFile, cancellation, syndication = true)
            } catch (e: ResolveCancelledException) {
                throw e
            } catch (secondFailure: Throwable) {
                if (cancellation.isCancelled) throw ResolveCancelledException()
                Log.w(TAG, "yt-dlp syndication retry failed", secondFailure)
                throw pickLastFailure(firstFailure, secondFailure)
            }
        }
    }

    private fun resolveWithYtDlpAttempt(
        url: String,
        cookieFile: File,
        cancellation: ResolveCancellation,
        syndication: Boolean,
    ): YtDlpResult {
        val request = YoutubeDLRequest(url)
        request.addOption("--dump-json")
        // Prefer HLS at up to 720p. On some sites yt-dlp returns a video-only + audio-only pair;
        // the app adds the second URL as an external audio track. Progressive MP4s on those CDNs
        // can answer HTTP 500, so they must not be selected as the only stream.
        request.addOption("-S", "res:720,+proto:m3u8")
        request.addOption("--cookies", cookieFile.absolutePath)
        request.addOption("--quiet")
        request.addOption("--no-warnings")
        if (syndication) {
            request.addOption("--extractor-args", "twitter:api=syndication")
        }
        val processId = "extyomi-resolve-${System.nanoTime()}"
        cancellation.attachYtDlp(processId)
        val response = try {
            YoutubeDL.getInstance().execute(request, processId)
        } finally {
            cancellation.detachYtDlp(processId)
        }
        cancellation.throwIfCancelled()
        val parsed = parseYtDlpInfos(response.out)
        val items = mutableListOf<YtDlpVideoItem>()
        val images = mutableListOf<String>()
        var lastFailure: Throwable? = null
        for (entry in parsed.entries) {
            cancellation.throwIfCancelled()
            if (looksLikeImageEntry(entry)) {
                val imageUrl = entry.nonNullString("url")?.takeIf { looksLikeImageUrl(it) }
                    ?: pickImageFromEntry(entry)
                if (!imageUrl.isNullOrBlank()) {
                    images += imageUrl
                    continue
                }
            }
            val item = try {
                buildVideoItem(entry, cookieFile)
            } catch (e: ResolveCancelledException) {
                throw e
            } catch (e: Throwable) {
                lastFailure = e
                Log.w(TAG, "yt-dlp entry skipped: ${e.message}")
                null
            }
            if (item != null) items += item
        }
        val distinctImages = images.distinct()
        if (items.isEmpty() && distinctImages.isEmpty()) {
            throw lastFailure ?: IllegalStateException("yt-dlp no devolvió una URL reproducible")
        }
        val title = parsed.title?.takeIf { it.isNotBlank() }
            ?: items.firstOrNull()?.json?.optString("title")?.takeIf { it.isNotBlank() }
            ?: parsed.entries.firstNotNullOfOrNull { it.nonNullString("title")?.takeIf(String::isNotBlank) }
            ?: ""
        if (items.isEmpty()) {
            return YtDlpResult(
                json = JSONObject(),
                audioOnly = false,
                videoItems = emptyList(),
                title = title,
                images = distinctImages,
            )
        }
        if (items.size == 1) {
            val only = items.first()
            return YtDlpResult(
                json = singleVideoJson(only.json),
                audioOnly = only.audioOnly,
                videoItems = listOf(only.json),
                title = only.json.optString("title").takeIf { it.isNotBlank() } ?: title,
                images = distinctImages,
            )
        }
        val itemJsons = items.map { it.json }
        return YtDlpResult(
            json = playlistJson(title, itemJsons),
            audioOnly = items.all { it.audioOnly },
            videoItems = itemJsons,
            title = title,
            images = distinctImages,
        )
    }

    private fun hasPlayableVideoFormat(entry: JSONObject): Boolean {
        for (key in listOf("requested_formats", "formats")) {
            val array = entry.optJSONArray(key) ?: continue
            for (index in 0 until array.length()) {
                val format = array.optJSONObject(index) ?: continue
                val url = format.nonNullString("url").orEmpty()
                    .ifBlank { format.nonNullString("manifest_url").orEmpty() }
                if (url.startsWith("http") && format.nonNullString("vcodec").normalizeCodec().isNotEmpty()) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Carousel/playlist entries for photos have no playable video formats and only a thumbnail.
     * Entries that do carry video metadata must not be downgraded to images when extraction fails.
     */
    private fun looksLikeImageEntry(entry: JSONObject): Boolean {
        if (hasPlayableVideoFormat(entry)) return false
        val url = entry.nonNullString("url")
        val ext = entry.nonNullString("ext")?.lowercase().orEmpty()
        if (ext in IMAGE_EXTENSIONS || (url != null && looksLikeImageUrl(url))) return true
        if (url?.startsWith("http") == true) return false
        if (ext in VIDEO_EXTENSIONS) return false
        if (entry.nonNullString("vcodec").normalizeCodec().isNotEmpty()) return false
        if (entry.optDouble("duration", 0.0) > 0.0) return false
        val hasThumbnail = entry.nonNullString("thumbnail")?.startsWith("http") == true ||
            (entry.optJSONArray("thumbnails")?.length() ?: 0) > 0
        return hasThumbnail
    }

    private fun looksLikeImageUrl(url: String): Boolean =
        extensionFromUrl(url)?.lowercase().orEmpty() in IMAGE_EXTENSIONS

    private fun looksLikeVideoUrl(url: String): Boolean {
        val lower = url.lowercase().substringBefore('?').substringBefore('#')
        return extensionFromUrl(url)?.lowercase().orEmpty() in VIDEO_EXTENSIONS ||
            lower.contains(".m3u8") ||
            lower.contains(".mpd")
    }

    private fun buildVideoItem(root: JSONObject, cookieFile: File): YtDlpVideoItem {
        val infoHeaders = root.optJSONObject("http_headers").toStringMap()
        val requestedFormats = parseFormats(root.optJSONArray("requested_formats"))
        val formats = parseFormats(root.optJSONArray("formats"))
        val playableRequested = requestedFormats.filter { it.playableUrl.isNotBlank() }
        val selectedVideo = playableRequested.firstOrNull { it.hasVideo } ?: playableRequested.firstOrNull()
        val selectedAudio = playableRequested.firstOrNull { !it.hasVideo && it.hasAudio }
            ?: playableRequested.drop(1).firstOrNull { !it.hasVideo }
        val combined = formats.lastOrNull { it.playableUrl.isNotBlank() && it.combined }
        val rootExt = root.nonNullString("ext")?.lowercase().orEmpty()
        val rootUrl = root.nonNullString("url")
            ?.takeIf { rootExt !in IMAGE_EXTENSIONS && !looksLikeImageUrl(it) }
        val mediaUrl = selectedVideo?.playableUrl?.takeIf { it.isNotBlank() && !looksLikeImageUrl(it) }
            ?: rootUrl
            ?: combined?.playableUrl
            ?: formats.lastOrNull { it.playableUrl.isNotBlank() && !looksLikeImageUrl(it.playableUrl) }?.playableUrl
        if (mediaUrl.isNullOrBlank()) {
            throw IllegalStateException("yt-dlp no devolvió una URL reproducible")
        }
        val baseHeaders = if (selectedVideo?.headers?.isNotEmpty() == true) {
            selectedVideo?.headers.orEmpty()
        } else {
            infoHeaders
        }
        val headers = buildHeaders(baseHeaders, emptyMap(), mediaUrl, cookieFile)
        val videoIsSilent = selectedVideo?.hasAudio != true
        val audioUrl = selectedAudio?.playableUrl?.takeIf {
            videoIsSilent && it.isNotBlank() && it != mediaUrl
        }
        val audioOnly = selectedVideo != null && !selectedVideo.hasVideo
        val thumbnail = root.nonNullString("thumbnail")?.takeIf { it.startsWith("http") }
            ?: root.optJSONArray("thumbnails")
                ?.let { parseJsonObjects(it) }
                ?.lastOrNull { it.nonNullString("url")?.isNotBlank() == true }
                ?.nonNullString("url")
        val json = JSONObject().apply {
            put("url", mediaUrl)
            put("title", root.nonNullString("title") ?: root.nonNullString("fulltitle") ?: "")
            put(
                "ext",
                selectedVideo?.ext?.takeIf { it.isNotBlank() }
                    ?: root.nonNullString("ext")
                    ?: combined?.ext
                    ?: "",
            )
            put("duration", root.optInt("duration", 0))
            if (headers.isNotEmpty()) {
                put("headers", JSONObject(headers as Map<*, *>))
            }
            if (!thumbnail.isNullOrBlank()) {
                put("thumbnail", thumbnail)
            }
            if (audioUrl != null) {
                put("audio", audioArray(listOf(audioUrl)))
            }
            val qualities = if (audioOnly) {
                emptyList()
            } else {
                buildQualities(
                    infoHeaders = infoHeaders,
                    formats = formats,
                    requestedFormats = requestedFormats,
                    selectedVideo = selectedVideo,
                    selectedAudio = selectedAudio,
                    defaultFormat = selectedVideo ?: combined,
                    mediaUrl = mediaUrl,
                    audioUrl = audioUrl,
                    cookieFile = cookieFile,
                )
            }
            if (qualities.size > 1) {
                put("qualities", JSONArray().apply { qualities.forEach { put(it) } })
            }
        }
        return YtDlpVideoItem(json = json, audioOnly = audioOnly)
    }

    private fun singleVideoJson(item: JSONObject): JSONObject = JSONObject().apply {
        put("status", "ok")
        val keys = item.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (item.has(key) && !item.isNull(key)) put(key, item.get(key))
        }
    }

    /**
     * Builds a multi-video response. The first item's media fields are copied to the root so
     * older clients that only understand the single-video shape can still play the first video.
     */
    private fun playlistJson(title: String, items: List<JSONObject>): JSONObject {
        val first = items.firstOrNull()
        return JSONObject().apply {
            put("status", "ok")
            put("type", "playlist")
            put("title", title)
            put("items", JSONArray().apply { items.forEach { put(it) } })
            if (first != null) {
                for (key in PLAYLIST_ROOT_COPY_KEYS) {
                    if (first.has(key) && !first.isNull(key)) put(key, first.get(key))
                }
            }
        }
    }

    private fun pickLastFailure(first: Throwable, second: Throwable): Throwable {
        val secondMessage = second.message?.trim().orEmpty()
        return if (secondMessage.isNotEmpty()) second else first
    }

    private fun isTwitterUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val candidates = listOf(
            trimmed,
            if (trimmed.contains("://")) trimmed else "https://$trimmed",
        )
        for (candidate in candidates) {
            val host = runCatching { URI(candidate).host }.getOrNull()
                ?: runCatching { URL(candidate).host }.getOrNull()
                ?: continue
            val normalized = host.lowercase().trimEnd('.')
            if (
                normalized == "x.com" ||
                normalized == "twitter.com" ||
                normalized.endsWith(".x.com") ||
                normalized.endsWith(".twitter.com")
            ) {
                return true
            }
        }
        return false
    }

    private data class TwitterFallback(
        val title: String?,
        val images: List<String>,
        val videoItems: List<JSONObject>,
    )

    private fun twitterFallbackJson(fallback: TwitterFallback): JSONObject? {
        if (fallback.images.isEmpty() && fallback.videoItems.isEmpty()) return null
        if (fallback.images.isNotEmpty()) {
            return galleryWithVideosJson(
                title = fallback.title.orEmpty(),
                images = fallback.images,
                videos = fallback.videoItems,
                audio = emptyList(),
            )
        }
        if (fallback.videoItems.size == 1) return singleVideoJson(fallback.videoItems.first())
        return playlistJson(fallback.title.orEmpty(), fallback.videoItems)
    }

    /**
     * Public X/Twitter embed metadata fallback (api.vxtwitter.com). Only the status id is sent;
     * it exposes media of age-restricted/sensitive posts that the logged-out GraphQL API hides.
     */
    private fun fetchVxTwitter(
        url: String,
        cancellation: ResolveCancellation?,
    ): TwitterFallback? {
        if (cancellation?.isCancelled == true) return null
        val statusId = Regex("""/status(?:es)?/(\d+)""")
            .find(url)
            ?.groupValues
            ?.getOrNull(1)
            ?: return null
        val endpoint = "https://api.vxtwitter.com/Twitter/status/$statusId"
        val conn = try {
            (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", VX_TWITTER_UA)
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Accept-Encoding", "gzip")
            }
        } catch (e: Throwable) {
            Log.d(TAG, "vxtwitter could not open $endpoint", e)
            return null
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val encoding = conn.contentEncoding.orEmpty().lowercase()
            val stream = if (encoding.contains("gzip")) GZIPInputStream(conn.inputStream) else conn.inputStream
            val body = stream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                val sb = StringBuilder()
                val buffer = CharArray(4096)
                while (sb.length < 1_000_000) {
                    if (cancellation?.isCancelled == true) return null
                    val read = reader.read(buffer)
                    if (read <= 0) break
                    sb.append(buffer, 0, minOf(read, 1_000_000 - sb.length))
                }
                sb.toString()
            }
            val trimmed = body.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("<")) return null
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val userName = root.optString("user_name").takeIf { it.isNotBlank() }
            val text = root.optString("text")
                .lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
            val title = when {
                userName != null && text.isNotEmpty() -> "$userName - $text"
                userName != null -> userName
                text.isNotEmpty() -> text
                else -> null
            }
            val images = mutableListOf<String>()
            val videos = mutableListOf<JSONObject>()
            val media = root.optJSONArray("media_extended")
            if (media != null) {
                for (index in 0 until media.length()) {
                    val entry = media.optJSONObject(index) ?: continue
                    val mediaUrl = entry.optString("url")
                        .takeIf { it.startsWith("http://") || it.startsWith("https://") }
                        ?: continue
                    when (entry.optString("type").lowercase()) {
                        "image", "photo" -> images += mediaUrl
                        "video", "gif", "animated_gif" -> {
                            val item = JSONObject().apply {
                                put("url", mediaUrl)
                                if (title != null) put("title", title)
                                put("ext", extensionFromUrl(mediaUrl) ?: "mp4")
                                val thumb = entry.optString("thumbnail_url")
                                    .takeIf { it.startsWith("http") }
                                if (thumb != null) put("thumbnail", thumb)
                                val durationMs = entry.optLong("duration_millis", 0L)
                                if (durationMs > 0) put("duration", durationMs / 1000.0)
                            }
                            videos += item
                        }
                    }
                }
            }
            if (images.isEmpty() && videos.isEmpty()) {
                val urls = root.optJSONArray("mediaURLs")
                if (urls != null) {
                    for (index in 0 until urls.length()) {
                        val mediaUrl = urls.optString(index)
                            .takeIf { it.startsWith("http://") || it.startsWith("https://") }
                            ?: continue
                        val ext = extensionFromUrl(mediaUrl).orEmpty()
                        if (ext in VIDEO_EXTENSIONS) {
                            videos += JSONObject().apply {
                                put("url", mediaUrl)
                                if (title != null) put("title", title)
                                put("ext", ext)
                            }
                        } else {
                            images += mediaUrl
                        }
                    }
                }
            }
            val result = TwitterFallback(
                title = title,
                images = images.distinct(),
                videoItems = videos.distinctBy { it.optString("url") },
            )
            return result.takeIf { twitterFallbackJson(it) != null }
        } catch (e: Throwable) {
            Log.d(TAG, "vxtwitter fetch failed for $statusId", e)
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun buildQualities(
        infoHeaders: Map<String, String>,
        formats: List<YtFormat>,
        requestedFormats: List<YtFormat>,
        selectedVideo: YtFormat?,
        selectedAudio: YtFormat?,
        defaultFormat: YtFormat?,
        mediaUrl: String,
        audioUrl: String?,
        cookieFile: File,
    ): List<JSONObject> {
        val pool = (formats + requestedFormats)
            .filter { it.playableUrl.isNotBlank() }
            .distinctBy { it.playableUrl }
        val audioOnlyFormats = pool
            .filter { it.audioOnly && it.playableUrl.startsWith("http") }
            .sortedWith(audioFormatComparator())
        val bestAudio = audioOnlyFormats.firstOrNull()
            ?: selectedAudio?.takeIf { !it.hasVideo && it.playableUrl.startsWith("http") }
        val defaultHeight = defaultFormat?.height?.takeIf { it > 0 }
            ?: defaultFormat?.let { heightFromLabel(it) }
        val defaultLabel = qualityLabel(defaultFormat, defaultHeight)
        val entries = mutableListOf<QualityEntry>()
        val usedLabels = mutableSetOf(defaultLabel)
        entries += QualityEntry(
            label = defaultLabel,
            url = mediaUrl,
            ext = defaultFormat?.ext.orEmpty(),
            height = defaultHeight,
            audioOnly = false,
            preferred = true,
            headers = buildHeaders(
                if (selectedVideo?.headers?.isNotEmpty() == true) emptyMap() else infoHeaders,
                selectedVideo?.headers.orEmpty(),
                mediaUrl,
                cookieFile,
            ),
            audio = listOfNotNull(audioUrl).filter { it != mediaUrl },
            sortKey = defaultHeight ?: Int.MAX_VALUE,
        )

        val groups = LinkedHashMap<String, MutableList<YtFormat>>()
        for (format in pool) {
            if (!format.hasVideo) continue
            val height = format.height.takeIf { it > 0 } ?: heightFromLabel(format)
            val label = qualityLabel(format, height)
            val key = if (height != null && height > 0) "h:$height" else "l:$label"
            groups.getOrPut(key) { mutableListOf() } += format
        }
        val sortedGroups = groups.entries.sortedWith(
            compareByDescending<Map.Entry<String, MutableList<YtFormat>>> { entry ->
                entry.value.firstNotNullOfOrNull { it.height.takeIf { h -> h > 0 } ?: heightFromLabel(it) } ?: -1
            }.thenBy { it.key },
        )
        for ((key, candidates) in sortedGroups) {
            // The default entry already represents this height, preserving the exact stream
            // chosen by -S (and avoiding a duplicate quality label).
            if (key.startsWith("h:") && defaultHeight != null && key == "h:$defaultHeight") continue
            val height = candidates.firstNotNullOfOrNull {
                it.height.takeIf { h -> h > 0 } ?: heightFromLabel(it)
            }
            val label = if (height != null && height > 0) "${height}p" else qualityLabel(candidates.first(), null)
            if (label in usedLabels) continue
            if (candidates.any { it.playableUrl == mediaUrl }) continue
            val chosen = chooseQuality(candidates, bestAudio) ?: continue
            val (videoFormat, pairAudio) = chosen
            if (label in usedLabels) continue
            usedLabels += label
            entries += QualityEntry(
                label = label,
                url = videoFormat.playableUrl,
                ext = videoFormat.ext,
                height = height,
                audioOnly = false,
                preferred = false,
                headers = buildHeaders(infoHeaders, videoFormat.headers, videoFormat.playableUrl, cookieFile),
                audio = listOfNotNull(pairAudio?.playableUrl?.takeIf { it != videoFormat.playableUrl }),
                sortKey = height ?: Int.MAX_VALUE,
            )
        }

        val audioChoice = bestAudio ?: audioUrl?.takeIf { it != mediaUrl }?.let { url ->
            YtFormat(
                index = -1,
                formatId = "",
                formatNote = "",
                ext = selectedAudio?.ext.orEmpty().ifBlank { "m4a" },
                protocol = "",
                vcodec = "",
                acodec = "audio",
                width = 0,
                height = 0,
                fps = 0,
                tbr = 0.0,
                abr = selectedAudio?.abr ?: 0.0,
                url = url,
                manifestUrl = "",
                headers = selectedAudio?.headers.orEmpty(),
                resolution = "",
            )
        }
        if (audioChoice != null && audioChoice.playableUrl != mediaUrl) {
            val label = audioQualityLabel(audioChoice)
            if (label !in usedLabels) {
                usedLabels += label
                entries += QualityEntry(
                    label = label,
                    url = audioChoice.playableUrl,
                    ext = audioChoice.ext,
                    height = null,
                    audioOnly = true,
                    preferred = false,
                    headers = buildHeaders(
                        infoHeaders,
                        audioChoice.headers,
                        audioChoice.playableUrl,
                        cookieFile,
                    ),
                    audio = emptyList(),
                    sortKey = -1,
                )
            }
        }
        return entries
            .sortedWith(
                compareBy<QualityEntry> { it.audioOnly }
                    .thenByDescending { it.sortKey }
                    .thenBy { it.label },
            )
            .map { qualityJson(it) }
    }

    private fun chooseQuality(
        candidates: List<YtFormat>,
        bestAudio: YtFormat?,
    ): Pair<YtFormat, YtFormat?>? {
        val usable = candidates.filter { it.playableUrl.startsWith("http") }
        if (usable.isEmpty()) return null
        val combined = usable.filter { it.combined }
        val videoOnly = usable.filter { it.videoOnly }
        // 1. A combined HLS stream (with audio embedded) is the most reliable single URL.
        combined.filter { it.isHls }.bestByVideoScore()?.let { return it to null }
        // 2. Separate video-only + audio-only streams, the path that makes Meta/Facebook/
        // Instagram HLS qualities work (their progressive MP4s answer HTTP 500).
        val bestVideoOnly = videoOnly.bestByVideoScore()
        if (bestVideoOnly != null && bestVideoOnly.protocolRank <= 1 && bestAudio != null) {
            return bestVideoOnly to bestAudio
        }
        // 3. Any combined stream.
        combined.bestByVideoScore()?.let { return it to null }
        // 4. Video-only without a usable audio track (better than dropping the quality).
        if (bestVideoOnly != null) return bestVideoOnly to bestAudio
        return null
    }

    private fun List<YtFormat>.bestByVideoScore(): YtFormat? = maxWithOrNull(
        compareBy<YtFormat> { -it.protocolRank }
            .thenBy { it.height }
            .thenBy { it.fps }
            .thenBy { it.tbr }
            .thenBy { it.index },
    )

    private fun audioFormatComparator(): Comparator<YtFormat> = compareBy<YtFormat> { it.protocolRank }
        .thenByDescending { it.abr }
        .thenByDescending { it.tbr }
        .thenByDescending { it.index }

    private fun qualityJson(entry: QualityEntry): JSONObject = JSONObject().apply {
        put("label", entry.label)
        put("url", entry.url)
        if (entry.ext.isNotBlank()) put("ext", entry.ext)
        if (entry.height != null && entry.height > 0) put("height", entry.height)
        put("audio_only", entry.audioOnly)
        put("preferred", entry.preferred)
        if (entry.headers.isNotEmpty()) put("headers", JSONObject(entry.headers as Map<*, *>))
        if (entry.audio.isNotEmpty()) put("audio", audioArray(entry.audio))
    }

    private fun qualityLabel(format: YtFormat?, height: Int?): String {
        val resolvedHeight = height?.takeIf { it > 0 }
            ?: format?.height?.takeIf { it > 0 }
            ?: format?.let { heightFromLabel(it) }
        if (resolvedHeight != null && resolvedHeight > 0) return "${resolvedHeight}p"
        val note = format?.formatNote?.trim().orEmpty()
        if (note.isNotEmpty() && !note.equals("null", ignoreCase = true)) return note
        val resolution = format?.resolution?.trim().orEmpty()
        if (resolution.isNotEmpty() && !resolution.equals("audio only", ignoreCase = true)) {
            return resolution
        }
        val formatId = format?.formatId?.trim().orEmpty()
        if (formatId.isNotEmpty()) return formatId
        val ext = format?.ext?.trim().orEmpty()
        if (ext.isNotEmpty()) return ext.uppercase()
        return "Video"
    }

    private fun heightFromLabel(format: YtFormat): Int? {
        for (text in listOf(format.resolution, format.formatNote)) {
            if (text.isBlank()) continue
            Regex("""(\d{3,4})\s*p\b""", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            Regex("""(\d{3,4})\s*[x×]\s*(\d{3,4})""", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.getOrNull(2)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun audioQualityLabel(audio: YtFormat): String {
        val detail = when {
            audio.abr > 0 -> "${audio.abr.toInt()} kbps"
            audio.ext.isNotBlank() -> audio.ext.uppercase()
            else -> ""
        }
        return if (detail.isBlank()) "ONLY AUDIO:" else "ONLY AUDIO: $detail"
    }

    /**
     * Parses every JSON object emitted by yt-dlp's --dump-json: either a single JSON document
     * (including a playlist object with an `entries` array) or one object per line for each
     * playlist entry. Nested `entries` are flattened into the individual media objects.
     */
    private fun parseYtDlpInfos(out: String): YtDlpOutput {
        val trimmed = out.trim()
        if (trimmed.isBlank()) throw IllegalStateException("yt-dlp no devolvió datos")
        val roots = mutableListOf<JSONObject>()
        runCatching { JSONObject(trimmed) }.getOrNull()?.let { roots += it }
        if (roots.isEmpty()) {
            trimmed.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("{") && it.endsWith("}") }
                .mapNotNull { line -> runCatching { JSONObject(line) }.getOrNull() }
                .forEach { roots += it }
        }
        if (roots.isEmpty()) throw IllegalStateException("yt-dlp devolvió una respuesta no válida")
        val entries = mutableListOf<JSONObject>()
        var containerTitle: String? = null
        fun visit(obj: JSONObject) {
            val nested = obj.optJSONArray("entries")
            if (nested != null) {
                if (containerTitle.isNullOrBlank()) {
                    containerTitle = obj.nonNullString("title")?.takeIf { it.isNotBlank() }
                }
                for (index in 0 until nested.length()) {
                    nested.optJSONObject(index)?.let { visit(it) }
                }
                return
            }
            entries += obj
        }
        roots.forEach { visit(it) }
        if (entries.isEmpty()) {
            throw IllegalStateException("yt-dlp no devolvió una URL reproducible")
        }
        val playlistTitle = containerTitle?.takeIf { it.isNotBlank() }
            ?: roots.firstNotNullOfOrNull {
                it.nonNullString("playlist_title")?.takeIf(String::isNotBlank)
            }
        return YtDlpOutput(title = playlistTitle, entries = entries)
    }

    private data class YtDlpOutput(val title: String?, val entries: List<JSONObject>)

    private data class YtDlpVideoItem(val json: JSONObject, val audioOnly: Boolean)

    private data class YtDlpResult(
        val json: JSONObject,
        val audioOnly: Boolean,
        val videoItems: List<JSONObject>,
        val title: String,
        val images: List<String> = emptyList(),
    )

    private fun parseFormats(array: JSONArray?): List<YtFormat> {
        if (array == null) return emptyList()
        val result = mutableListOf<YtFormat>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val url = obj.nonNullString("url").orEmpty()
            val manifestUrl = obj.nonNullString("manifest_url").orEmpty()
            val protocol = obj.nonNullString("protocol").orEmpty().lowercase()
            result += YtFormat(
                index = index,
                formatId = obj.nonNullString("format_id").orEmpty(),
                formatNote = obj.nonNullString("format_note").orEmpty(),
                ext = obj.nonNullString("ext").orEmpty(),
                protocol = protocol,
                vcodec = obj.nonNullString("vcodec").normalizeCodec(),
                acodec = obj.nonNullString("acodec").normalizeCodec(),
                width = obj.optInt("width", 0),
                height = obj.optInt("height", 0),
                fps = obj.optInt("fps", 0),
                tbr = obj.optDouble("tbr", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                abr = obj.optDouble("abr", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                url = url,
                manifestUrl = manifestUrl,
                headers = obj.optJSONObject("http_headers").toStringMap(),
                resolution = obj.nonNullString("resolution").orEmpty(),
            )
        }
        return result
    }

    private fun String?.normalizeCodec(): String = this
        ?.trim()
        ?.takeUnless { it.isEmpty() || it == "null" || it.equals("none", ignoreCase = true) }
        .orEmpty()

    private fun JSONObject.nonNullString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it != "null" }

    private fun JSONObject?.toStringMap(): Map<String, String> {
        if (this == null) return emptyMap()
        val result = LinkedHashMap<String, String>()
        keys().forEach { key ->
            val value = nonNullString(key) ?: return@forEach
            if (value.isNotBlank()) result[key] = value
        }
        return result
    }

    private fun parseJsonObjects(array: JSONArray): List<JSONObject> = buildList {
        for (index in 0 until array.length()) {
            array.optJSONObject(index)?.let { add(it) }
        }
    }

    private fun buildHeaders(
        infoHeaders: Map<String, String>,
        formatHeaders: Map<String, String>,
        url: String,
        cookieFile: File,
    ): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        infoHeaders.forEach { (key, value) -> headers[key] = value }
        formatHeaders.forEach { (key, value) -> headers[key] = value }
        cookieHeaderFor(cookieFile, url)?.let { cookie ->
            if (headers.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                headers["Cookie"] = cookie
            }
        }
        return headers
    }

    private data class YtFormat(
        val index: Int,
        val formatId: String,
        val formatNote: String,
        val ext: String,
        val protocol: String,
        val vcodec: String,
        val acodec: String,
        val width: Int,
        val height: Int,
        val fps: Int,
        val tbr: Double,
        val abr: Double,
        val url: String,
        val manifestUrl: String,
        val headers: Map<String, String>,
        val resolution: String,
    ) {
        val playableUrl: String get() = url.ifBlank { manifestUrl }
        val hasVideo: Boolean get() = vcodec.isNotBlank()
        val hasAudio: Boolean get() = acodec.isNotBlank()
        val combined: Boolean get() = hasVideo && hasAudio
        val videoOnly: Boolean get() = hasVideo && !hasAudio
        val audioOnly: Boolean get() = !hasVideo && hasAudio
        val isHls: Boolean
            get() = protocol.contains("m3u8", ignoreCase = true) ||
                playableUrl.contains(".m3u8", ignoreCase = true) ||
                manifestUrl.contains(".m3u8", ignoreCase = true)
        val protocolRank: Int
            get() = when {
                isHls -> 0
                protocol.isBlank() || protocol == "http" || protocol == "https" -> 1
                else -> 2
            }
    }

    private data class QualityEntry(
        val label: String,
        val url: String,
        val ext: String,
        val height: Int?,
        val audioOnly: Boolean,
        val preferred: Boolean,
        val headers: Map<String, String>,
        val audio: List<String>,
        val sortKey: Int,
    )

    /**
     * Response for gallery-dl results. Image galleries carry a list of images plus optional video
     * and audio tracks; video-only results keep the normal single-video/playlist protocol and
     * audio-only results keep the single-URL audio protocol.
     */
    private fun galleryJson(gallery: GalleryDlRunner.GalleryMedia): JSONObject {
        val title = gallery.title.orEmpty()
        if (gallery.images.isNotEmpty()) {
            val videos = gallery.videos.map { videoUrl ->
                galleryVideoItem(videoUrl, title, gallery.ext)
            }
            return galleryWithVideosJson(
                title = title,
                images = gallery.images,
                videos = videos,
                audio = gallery.audio,
            )
        }
        if (gallery.videos.isNotEmpty()) {
            val items = gallery.videos.map { videoUrl ->
                galleryVideoItem(videoUrl, title, gallery.ext)
            }
            if (items.size == 1) {
                return singleVideoJson(items.first())
            }
            return playlistJson(title, items)
        }
        val audioUrl = gallery.audio.first()
        val extension = extensionFromUrl(audioUrl)
        return JSONObject().apply {
            put("status", "ok")
            put("url", audioUrl)
            put("title", title)
            put("ext", extension ?: "mp3")
        }
    }

    private fun galleryWithVideosJson(
        title: String,
        images: List<String>,
        videos: List<JSONObject>,
        audio: List<String>,
    ): JSONObject = JSONObject().apply {
        put("status", "ok")
        put("type", "gallery")
        put("title", title)
        put("images", JSONArray(images))
        if (videos.isNotEmpty()) {
            put("videos", JSONArray().apply { videos.forEach { put(it) } })
        }
        if (audio.isNotEmpty()) {
            put("audio", audioArray(audio))
        }
        put("thumbnail", images.first())
    }

    private fun galleryVideoItem(url: String, title: String, extHint: String?): JSONObject =
        JSONObject().apply {
            put("url", url)
            put("title", title)
            put(
                "ext",
                extHint?.takeIf { it.isNotBlank() } ?: extensionFromUrl(url) ?: "mp4",
            )
        }

    private fun extensionFromUrl(url: String): String? = runCatching {
        URI(url).path.substringAfterLast('.', "").lowercase()
    }.getOrDefault("").takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }

    private fun audioArray(audio: List<String>): JSONArray = JSONArray().apply {
        audio.forEach { url ->
            put(
                JSONObject().apply {
                    put("url", url)
                    put("lang", "Audio")
                },
            )
        }
    }

    private data class Page(val finalUrl: String, val html: String)

    /** GETs [url], following up to five HTTP redirects, and returns the final URL and HTML. */
    private fun fetchPage(url: String, cancellation: ResolveCancellation? = null): Page? {
        return fetchPage(url, CRAWLER_UA, cancellation)
            ?: if (cancellation?.isCancelled == true) null else fetchPage(url, BROWSER_UA, cancellation)
    }

    private fun fetchPage(
        url: String,
        userAgent: String,
        cancellation: ResolveCancellation?,
    ): Page? {
        var current = url
        val deadline = System.currentTimeMillis() + PAGE_TIMEOUT_MS
        repeat(MAX_REDIRECTS + 1) {
            if (cancellation?.isCancelled == true) return null
            if (System.currentTimeMillis() > deadline) return null
            val conn = try {
                (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 7_000
                    readTimeout = 10_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty(
                        "Accept",
                        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    )
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                    setRequestProperty("Accept-Encoding", "gzip")
                }
            } catch (e: Throwable) {
                Log.d(TAG, "page fetch could not open $current", e)
                return null
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location") ?: return null
                    current = URL(URL(current), location).toString()
                    return@repeat
                }
                if (code !in 200..299) return null
                val encoding = conn.contentEncoding.orEmpty().lowercase()
                val stream = if (encoding.contains("gzip")) {
                    GZIPInputStream(conn.inputStream)
                } else {
                    conn.inputStream
                }
                val body = stream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                    val sb = StringBuilder()
                    val buffer = CharArray(8192)
                    while (sb.length < MAX_HTML_CHARS) {
                        if (cancellation?.isCancelled == true) return null
                        if (System.currentTimeMillis() > deadline) break
                        val read = reader.read(buffer)
                        if (read <= 0) break
                        sb.append(buffer, 0, minOf(read, MAX_HTML_CHARS - sb.length))
                        if (sb.indexOf("</head>", ignoreCase = true) > 0) break
                    }
                    sb.toString()
                }
                return Page(current, body)
            } catch (e: Throwable) {
                Log.d(TAG, "page fetch failed for $current", e)
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun openGraphMedia(html: String, baseUrl: String): JSONObject? {
        val meta = mutableMapOf<String, String>()
        val tagRegex = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
        val attrRegex = Regex("""([a-zA-Z_:][\w:.-]*)\s*=\s*["']([^"']*)["']""")
        for (match in tagRegex.findAll(html)) {
            val attrs = attrRegex.findAll(match.value).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val key = (attrs["property"] ?: attrs["name"])?.lowercase() ?: continue
            val content = attrs["content"] ?: continue
            if (key !in meta) meta[key] = content
        }
        val title = listOf("og:title", "twitter:title")
            .firstNotNullOfOrNull { key -> meta[key]?.takeIf { it.isNotBlank() } }
            ?.let { decodeHtmlEntities(it) }
            ?: Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)?.trim()?.let { decodeHtmlEntities(it) }
        val image = listOf("og:image:secure_url", "og:image", "twitter:image", "twitter:image:src")
            .firstNotNullOfOrNull { key ->
                meta[key]?.takeIf { it.isNotBlank() }?.let { decodeHtmlEntities(it) }
            }
            ?.let { absoluteUrl(baseUrl, it) }
        val videoType = meta["og:video:type"]?.lowercase().orEmpty()
        val video = listOf("og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream")
            .firstNotNullOfOrNull { key ->
                meta[key]?.takeIf { it.isNotBlank() }?.let { decodeHtmlEntities(it) }
            }
            ?.let { absoluteUrl(baseUrl, it) }
            ?.takeIf {
                looksLikeVideoUrl(it) ||
                    videoType.startsWith("video/") ||
                    videoType.contains("mpegurl")
            }
        if (video != null) {
            return singleVideoJson(
                JSONObject().apply {
                    put("url", video)
                    put("title", title?.trim().orEmpty())
                    put("ext", extensionFromUrl(video) ?: "mp4")
                    if (!image.isNullOrBlank()) put("thumbnail", image)
                },
            )
        }
        // A video page whose extractors failed must not fall back to its poster/thumbnail as a
        // photo gallery; surface the error instead of opening the video as an image.
        val isVideoPage = meta["og:type"]?.contains("video", ignoreCase = true) == true ||
            meta["twitter:card"]?.contains("player", ignoreCase = true) == true ||
            meta.keys.any { it.startsWith("og:video") || it.startsWith("twitter:player") }
        if (isVideoPage) return null
        val imageUrl = image ?: return null
        return galleryJson(
            GalleryDlRunner.GalleryMedia(
                title = title?.trim()?.takeIf { it.isNotBlank() },
                images = listOf(imageUrl),
                videos = emptyList(),
                audio = emptyList(),
                ext = null,
            ),
        )
    }

    private fun absoluteUrl(baseUrl: String, raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        return runCatching {
            if (trimmed.startsWith("//")) {
                URI(baseUrl).scheme + ":" + trimmed
            } else {
                URL(URL(baseUrl), trimmed).toString()
            }
        }.getOrNull()
    }

    private fun decodeHtmlEntities(value: String): String = value
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    /**
     * Runs yt-dlp's JSON extraction with --ignore-no-formats-error. Playlists that mix photo
     * entries (no formats, only thumbnails) with videos fail the normal extractor call, but this
     * mode lists every entry; entries without playable formats are returned as gallery images.
     */
    private fun ytDlpPlaylistImages(
        url: String,
        cookieFile: File,
        cancellation: ResolveCancellation? = null,
    ): GalleryDlRunner.GalleryMedia? {
        val args = mutableListOf(
            "-J",
            "--ignore-no-formats-error",
            "--skip-download",
            "--no-warnings",
            "--cookies",
            cookieFile.absolutePath,
            url,
        )
        val result = PythonZipRunner.run(
            applicationContext,
            PythonZipRunner.ytDlpZip(applicationContext),
            args,
            PLAYLIST_TIMEOUT_SECONDS,
            cancellation,
        ) ?: return null
        if (result.stdout.isBlank()) return null
        val root = runCatching { JSONObject(result.stdout.trim()) }.getOrNull() ?: return null
        val images = mutableListOf<String>()
        val videos = mutableListOf<String>()
        val audio = mutableListOf<String>()
        fun visit(entry: JSONObject) {
            val entries = entry.optJSONArray("entries")
            if (entries != null) {
                for (index in 0 until entries.length()) {
                    entries.optJSONObject(index)?.let(::visit)
                }
                return
            }
            val formats = entry.optJSONArray("formats")
            val video = pickVideoFromEntry(entry)
            if (video != null) {
                // Mixed carousels (photos + videos with sound): keep each video entry plus the
                // video's audio-only track so the gallery reader can show both media types.
                videos += video
                if (formats != null) {
                    var bestAudio: String? = null
                    var bestScore = -1
                    for (index in 0 until formats.length()) {
                        val format = formats.optJSONObject(index) ?: continue
                        val url = format.optString("url")
                        val acodec = format.optString("acodec")
                        val vcodec = format.optString("vcodec")
                        if (
                            url.startsWith("http") &&
                            acodec.isNotBlank() &&
                            acodec != "none" &&
                            (vcodec.isBlank() || vcodec == "none")
                        ) {
                            val score = format.optInt("abr") + format.optInt("tbr")
                            if (score >= bestScore) {
                                bestScore = score
                                bestAudio = url
                            }
                        }
                    }
                    bestAudio?.let { audio += it }
                }
                return
            }
            val entryUrl = entry.nonNullString("url").orEmpty()
            val ext = entry.nonNullString("ext")?.lowercase().orEmpty()
            if (entryUrl.startsWith("http") && (ext in IMAGE_EXTENSIONS || looksLikeImageUrl(entryUrl))) {
                images += entryUrl
                return
            }
            if (hasPlayableVideoFormat(entry)) return
            val imageUrl = pickImageFromEntry(entry) ?: return
            images += imageUrl
        }
        visit(root)
        if (images.isEmpty() && videos.isEmpty()) return null
        val title = root.optString("title").takeIf { it.isNotBlank() }
            ?: root.optJSONArray("entries")?.optJSONObject(0)?.optString("description")
                ?.takeIf { it.isNotBlank() }
        val distinctVideos = videos.distinct()
        return GalleryDlRunner.GalleryMedia(
            title = title,
            images = images.distinct(),
            videos = distinctVideos,
            audio = audio.distinct(),
            ext = if (distinctVideos.isNotEmpty()) {
                extensionFromUrl(distinctVideos.first()) ?: "mp4"
            } else {
                null
            },
        )
    }

    private fun pickVideoFromEntry(entry: JSONObject): String? {
        val formats = entry.optJSONArray("formats")
        var bestUrl: String? = null
        var bestScore = -1
        if (formats != null) {
            for (index in 0 until formats.length()) {
                val format = formats.optJSONObject(index) ?: continue
                val url = format.optString("url").ifBlank { format.optString("manifest_url") }
                if (!url.startsWith("http")) continue
                val vcodec = format.nonNullString("vcodec").normalizeCodec()
                if (vcodec.isEmpty()) continue
                val acodec = format.nonNullString("acodec").normalizeCodec()
                val combined = acodec.isNotEmpty()
                val height = format.optInt("height", 0)
                var score = if (combined) 10_000 else 0
                if (height in 1..720) {
                    score += 5_000 + height
                } else if (height > 720) {
                    score += 1_000
                }
                val protocol = format.optString("protocol")
                if (protocol.contains("m3u8", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)) {
                    score += 500
                }
                if (score >= bestScore) {
                    bestScore = score
                    bestUrl = url
                }
            }
        }
        if (bestUrl != null) return bestUrl
        val entryUrl = entry.optString("url")
        if (!entryUrl.startsWith("http")) return null
        val ext = entry.optString("ext").lowercase()
        val vcodec = entry.nonNullString("vcodec").normalizeCodec()
        return if (vcodec.isNotEmpty() || ext in VIDEO_EXTENSIONS) entryUrl else null
    }

    private fun pickImageFromEntry(entry: JSONObject): String? {
        entry.optString("thumbnail").takeIf { it.startsWith("http") }?.let { return it }
        val thumbnails = entry.optJSONArray("thumbnails") ?: return null
        var best: String? = null
        var bestScore = -1
        for (index in 0 until thumbnails.length()) {
            val thumb = thumbnails.optJSONObject(index) ?: continue
            val url = thumb.optString("url").takeIf { it.startsWith("http") } ?: continue
            val width = thumb.optInt("width")
            val height = thumb.optInt("height")
            val score = (width * height).coerceAtLeast(index)
            if (score >= bestScore) {
                bestScore = score
                best = url
            }
        }
        return best
    }

    /**
     * Builds the Cookie header for [targetUrl] from yt-dlp's Netscape cookie jar. Some CDNs
     * (TikTok) bind the extracted media URL to the extractor session; without those cookies the
     * player gets HTTP 403 even though the URL was just extracted.
     */
    private fun cookieHeaderFor(cookieFile: File, targetUrl: String): String? {
        if (!cookieFile.isFile) return null
        val uri = runCatching { URI(targetUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.path?.takeIf { it.isNotEmpty() } ?: "/"
        val secureUrl = uri.scheme.equals("https", ignoreCase = true)
        val now = System.currentTimeMillis() / 1000
        val cookies = mutableListOf<String>()
        cookieFile.forEachLine { raw ->
            var line = raw
            if (line.startsWith("#HttpOnly_")) {
                line = line.removePrefix("#HttpOnly_")
            } else if (line.isBlank() || line.startsWith("#")) {
                return@forEachLine
            }
            val parts = line.split('\t')
            if (parts.size < 7) return@forEachLine
            val domain = parts[0].trim().trimStart('.').lowercase()
            if (domain.isEmpty()) return@forEachLine
            val includeSubdomains = parts[1].equals("TRUE", ignoreCase = true)
            val cookiePath = parts[2].ifEmpty { "/" }
            val secure = parts[3].equals("TRUE", ignoreCase = true)
            val expires = parts[4].toLongOrNull() ?: 0L
            if (expires > 0 && expires < now) return@forEachLine
            if (secure && !secureUrl) return@forEachLine
            val hostMatches = host == domain || (includeSubdomains && host.endsWith(".$domain"))
            if (!hostMatches) return@forEachLine
            val pathMatches = cookiePath == "/" ||
                path == cookiePath ||
                path.startsWith(cookiePath.trimEnd('/') + "/")
            if (!pathMatches) return@forEachLine
            val name = parts[5]
            val value = parts[6]
            if (name.isNotBlank()) cookies += "$name=$value"
        }
        return cookies.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private fun Bundle.parcelableFileDescriptor(key: String): ParcelFileDescriptor? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelable(key, ParcelFileDescriptor::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelable(key)
        }

    private fun error(failure: ResolverFailure): JSONObject = JSONObject().apply {
        put("status", "error")
        put("code", failure.code.wire)
        put("message", failure.message)
    }

    private fun reply(replyTo: Messenger?, json: JSONObject) {
        if (replyTo == null) {
            Log.w(TAG, "reply dropped: no messenger")
            return
        }
        val payload = json.toString()
        val message = Message.obtain(null, MSG_RESULT).apply {
            data = Bundle().apply { putString(KEY_JSON, payload) }
        }
        runCatching { replyTo.send(message) }
            .onFailure { Log.e(TAG, "reply send failed", it) }
        Log.d(TAG, "reply sent: ${payload.length} bytes")
    }

    companion object {
        const val ACTION = "com.pepethecarton17.extyomi.resolver.RESOLVE"
        const val MSG_RESOLVE = 1
        const val MSG_RESULT = 2
        const val MSG_DOWNLOAD = 3
        const val KEY_URL = "url"
        const val KEY_JSON = "json"
        private const val KEY_REQUEST_ID = "request_id"
        private const val MSG_CANCEL = 4
        private const val KEY_FD = "fd"
        private const val TAG = "ExtYomiResolver"
        private const val MAX_REDIRECTS = 5
        private const val MAX_HTML_CHARS = 600_000
        private const val PLAYLIST_TIMEOUT_SECONDS = 45L
        private const val PAGE_TIMEOUT_MS = 15_000L
        private const val SPECULATIVE_GALLERY_DELAY_MS = 1_500L
        private const val GALLERY_WAIT_SECONDS = 35L
        private const val PAGE_WAIT_SECONDS = 20L
        private const val PLAYLIST_WAIT_SECONDS = 50L
        private const val CRAWLER_UA = "facebookexternalhit/1.1"
        private const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val VX_TWITTER_UA =
            "ExtYomiResolver/14.5 (+https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview)"
        private val PLAYLIST_ROOT_COPY_KEYS = listOf(
            "url",
            "ext",
            "headers",
            "audio",
            "thumbnail",
            "qualities",
        )
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "ts", "3gp")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "heic", "heif")
    }
}
