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
import org.json.JSONObject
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
        try {
            YoutubeDL.getInstance().init(applicationContext)
            YtDlpMaintenance.ensureFresh(applicationContext)
            val request = YoutubeDLRequest(url)
            // A progressive stream is required to hand it to a player without a second download.
            request.addOption("-f", "best[acodec!=none][vcodec!=none]/best")
            request.addOption("--no-playlist")
            request.addOption("--quiet")
            // The module does not bundle FFmpeg; the app's downloader handles merging. Do not
            // surface the cosmetic ffmpeg-location warning as if it were the resolve error.
            request.addOption("--no-warnings")
            val info = YoutubeDL.getInstance().getInfo(request)
            val selectedFormat = info.requestedFormats?.firstOrNull { !it.url.isNullOrBlank() }
                ?: info.formats?.lastOrNull {
                    !it.url.isNullOrBlank() && it.vcodec != "none" && it.acodec != "none"
                }
                ?: info.formats?.lastOrNull { !it.url.isNullOrBlank() }
            val mediaUrl = info.url?.takeIf { it.isNotBlank() }
                ?: selectedFormat?.url
            if (mediaUrl.isNullOrBlank()) {
                reply(replyTo, error("yt-dlp no devolvió una URL reproducible"))
                return
            }
            val headers = info.httpHeaders ?: selectedFormat?.httpHeaders
            val json = JSONObject().apply {
                put("status", "ok")
                put("url", mediaUrl)
                put("title", info.title ?: info.fulltitle ?: "")
                put("ext", info.ext ?: selectedFormat?.ext ?: "")
                put("duration", info.duration)
                headers?.let { put("headers", JSONObject(it as Map<*, *>)) }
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
        }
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
