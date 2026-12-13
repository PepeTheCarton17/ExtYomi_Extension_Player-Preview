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
        if (message.what == MSG_RESOLVE) {
            val url = message.data?.getString(KEY_URL).orEmpty()
            if (url.isBlank()) {
                reply(message.replyTo, error("URL vacía"))
            } else {
                worker.execute { resolve(message.replyTo, url) }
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

    private fun resolve(replyTo: Messenger?, url: String) {
        try {
            YoutubeDL.getInstance().init(applicationContext)
            val request = YoutubeDLRequest(url)
            // A progressive stream is required to hand it to a player without a second download.
            request.addOption("-f", "best[acodec!=none][vcodec!=none]/best")
            request.addOption("--no-playlist")
            request.addOption("--quiet")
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
            reply(replyTo, error(e.message ?: "Error de resolución"))
        }
    }

    private fun error(message: String): JSONObject = JSONObject().apply {
        put("status", "error")
        put("message", message)
    }

    private fun reply(replyTo: Messenger?, json: JSONObject) {
        replyTo ?: return
        val message = Message.obtain(null, MSG_RESULT).apply {
            data = Bundle().apply { putString(KEY_JSON, json.toString()) }
        }
        runCatching { replyTo.send(message) }
    }

    companion object {
        const val ACTION = "com.pepethecarton17.extyomi.resolver.RESOLVE"
        const val MSG_RESOLVE = 1
        const val MSG_RESULT = 2
        const val KEY_URL = "url"
        const val KEY_JSON = "json"
        private const val TAG = "ExtYomiResolver"
    }
}
