package com.pepethecarton17.extyomi.resolver

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.concurrent.Executors

/**
 * Bound service behind ExtYomi's generic URL resolver. yt-dlp is the only extractor here; the
 * service never contains site names or per-site rules.
 */
class ResolverService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private val replyHandler = Handler(Looper.getMainLooper()) { message ->
        // Capture replyTo before the Looper recycles this Message; reading it inside the
        // worker would see null and the client would wait until its timeout.
        val replyTo = message.replyTo
        val url = message.data?.getString(KEY_URL).orEmpty()
        when (message.what) {
            MSG_RESOLVE -> {
                if (url.isBlank()) {
                    reply(replyTo, error("URL vacía"))
                } else {
                    worker.execute { resolve(replyTo, url) }
                }
            }
            MSG_DOWNLOAD -> {
                if (url.isBlank()) {
                    reply(replyTo, error("URL vacía"))
                } else {
                    worker.execute { download(replyTo, url) }
                }
            }
        }
        true
    }
    private val messenger = Messenger(replyHandler)

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    /**
     * Hands the URL to YTDLnis' share activity with its background/quick-download extras. YTDLnis
     * skips its download card, queues the download with its own yt-dlp/FFmpeg and closes; the
     * user never sees a YTDLnis dialog. There is no headless service/API in YTDLnis, this is the
     * only supported no-UI entry.
     */
    private fun download(replyTo: Messenger?, url: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
                putExtra("BACKGROUND", true)
                putExtra("quick_download", true)
                putExtra("TYPE", "video")
                setClassName(YTDLNIS_PACKAGE, YTDLNIS_SHARE_ACTIVITY)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            reply(replyTo, JSONObject().put("status", "ok"))
        } catch (e: Throwable) {
            Log.e(TAG, "download handoff failed", e)
            reply(replyTo, error("No se pudo abrir YTDLnis"))
        }
    }

    private fun resolve(replyTo: Messenger?, url: String) {
        val cookieFile = File(cacheDir, "resolve-cookies.txt")
        try {
            YoutubeDL.getInstance().init(applicationContext)
            YtDlpMaintenance.ensureFresh(applicationContext)
            runCatching { cookieFile.delete() }
            val request = YoutubeDLRequest(url)
            // Same format selection as YTDLnis' in-app player: prefer HLS at up to 720p. On sites
            // such as Facebook/Instagram yt-dlp returns a video-only + audio-only pair; the app
            // adds the second URL as an external audio track. The progressive MP4s on Meta's CDN
            // answer HTTP 500, so they must not be selected as the only stream.
            request.addOption("-S", "res:720,+proto:m3u8")
            request.addOption("--cookies", cookieFile.absolutePath)
            request.addOption("--no-playlist")
            request.addOption("--quiet")
            // The module does not bundle FFmpeg; the app's downloader handles merging. Do not
            // surface the cosmetic ffmpeg-location warning as if it were the resolve error.
            request.addOption("--no-warnings")
            val info = YoutubeDL.getInstance().getInfo(request)
            val requestedFormats = info.requestedFormats.orEmpty().filter { !it.url.isNullOrBlank() }
            val selectedVideo = requestedFormats.firstOrNull {
                !it.vcodec.isNullOrBlank() && it.vcodec != "none"
            } ?: requestedFormats.firstOrNull()
            val selectedAudio = requestedFormats.firstOrNull {
                (it.vcodec.isNullOrBlank() || it.vcodec == "none") &&
                    !it.acodec.isNullOrBlank() &&
                    it.acodec != "none"
            } ?: requestedFormats.drop(1).firstOrNull {
                it.vcodec.isNullOrBlank() || it.vcodec == "none"
            }
            val combined = info.formats.orEmpty().lastOrNull {
                !it.url.isNullOrBlank() && it.vcodec != "none" && it.acodec != "none"
            }
            val mediaUrl = selectedVideo?.url?.takeIf { it.isNotBlank() }
                ?: info.url?.takeIf { it.isNotBlank() }
                ?: combined?.url
                ?: info.formats.orEmpty().lastOrNull { !it.url.isNullOrBlank() }?.url
            if (mediaUrl.isNullOrBlank()) {
                reply(replyTo, error("yt-dlp no devolvió una URL reproducible"))
                return
            }
            val headers = LinkedHashMap<String, String>()
            (selectedVideo?.httpHeaders?.takeIf { it.isNotEmpty() } ?: info.httpHeaders)
                ?.forEach { (key, value) -> headers[key] = value }
            cookieHeaderFor(cookieFile, mediaUrl)?.let { cookie ->
                if (headers.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                    headers["Cookie"] = cookie
                }
            }
            val videoIsSilent = selectedVideo?.acodec.isNullOrBlank() || selectedVideo?.acodec == "none"
            val audioUrl = selectedAudio?.url?.takeIf {
                videoIsSilent && it.isNotBlank() && it != mediaUrl
            }
            val json = JSONObject().apply {
                put("status", "ok")
                put("url", mediaUrl)
                put("title", info.title ?: info.fulltitle ?: "")
                put("ext", selectedVideo?.ext ?: info.ext ?: "")
                put("duration", info.duration)
                if (headers.isNotEmpty()) {
                    put("headers", JSONObject(headers as Map<*, *>))
                }
                if (audioUrl != null) {
                    put(
                        "audio",
                        JSONArray().put(
                            JSONObject().apply {
                                put("url", audioUrl)
                                put("lang", "Audio")
                            },
                        ),
                    )
                }
            }
            reply(replyTo, json)
        } catch (e: Throwable) {
            Log.e(TAG, "resolve failed", e)
            val message = e.message
                ?.lineSequence()
                ?.filterNot { it.startsWith("WARNING: ffmpeg-location", ignoreCase = true) }
                ?.joinToString("\n")
                ?.trim()
                .orEmpty()
                .ifBlank { "Error de resolución" }
            reply(replyTo, error(message))
        } finally {
            runCatching { cookieFile.delete() }
        }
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

    private fun error(message: String): JSONObject = JSONObject().apply {
        put("status", "error")
        put("message", message)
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
        private const val YTDLNIS_PACKAGE = "com.deniscerri.ytdl"
        private const val YTDLNIS_SHARE_ACTIVITY = "$YTDLNIS_PACKAGE.receiver.ShareActivity"
        private const val TAG = "ExtYomiResolver"
    }
}
