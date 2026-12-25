package com.pepethecarton17.extyomi.resolver

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI

/**
 * Runs the bundled gallery-dl zipapp with the Python runtime already shipped by youtubedl-android.
 * gallery-dl covers image/audio galleries (posts with several pictures and their music) that
 * yt-dlp does not extract; it is a generic extractor backend, there are no per-site rules here.
 */
object GalleryDlRunner {

    private const val TAG = "ExtYomiResolver"
    private const val ASSET_NAME = "gallery_dl.pyz"
    private const val MAX_HOPS = 3
    private const val TIMEOUT_SECONDS = 30L

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "heic", "heif")
    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "weba")
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "ts", "3gp")

    data class GalleryMedia(
        val title: String?,
        val images: List<String>,
        val videos: List<String>,
        val audio: List<String>,
        val ext: String?,
    )

    /**
     * Returns the gallery found for [url], following gallery-dl's redirect/queue messages (short
     * links such as vm/vt.tiktok.com first return the canonical post URL). Never downloads media.
     */
    fun extract(
        context: Context,
        url: String,
        cookieFile: File?,
        cancellation: ResolveCancellation? = null,
    ): GalleryMedia? {
        val appContext = context.applicationContext
        val zip = ensureZipExtracted(appContext)
        var current = url
        val visited = mutableSetOf<String>()
        repeat(MAX_HOPS) {
            cancellation?.throwIfCancelled()
            if (!visited.add(current)) return null
            val args = mutableListOf("-j", "--no-colors")
            if (cookieFile != null && cookieFile.isFile && cookieFile.length() > 0L) {
                args += listOf("--cookies", cookieFile.absolutePath)
            }
            args += current
            val result = PythonZipRunner.run(appContext, zip, args, TIMEOUT_SECONDS, cancellation) ?: return null
            val messages = parseMessages(result.stdout)
            if (messages.isEmpty()) return null
            val nextUrl = messages.firstNotNullOfOrNull { message ->
                if (message.code == CODE_QUEUE) message.url else null
            }
            if (nextUrl != null && nextUrl.startsWith("http") && nextUrl != current) {
                current = nextUrl
                return@repeat
            }
            return buildMedia(messages)
        }
        return null
    }

    private fun ensureZipExtracted(context: Context): File {
        val dir = File(context.filesDir, "gallery-dl").apply { mkdirs() }
        val zip = File(dir, ASSET_NAME)
        val marker = File(dir, "version")
        val current = runCatching { marker.readText() }.getOrNull()
        if (zip.isFile && zip.length() > 0L && current == BuildConfig.VERSION_NAME) return zip
        runCatching { zip.delete() }
        context.assets.open(ASSET_NAME).use { input ->
            zip.outputStream().use { output -> input.copyTo(output) }
        }
        marker.writeText(BuildConfig.VERSION_NAME)
        return zip
    }

    private data class Message(val code: Int, val url: String?, val meta: JSONObject?)

    private fun parseMessages(output: String): List<Message> {
        val trimmed = output.trim()
        if (trimmed.isEmpty()) return emptyList()
        val arrays = parseTopLevelArrays(trimmed)
        val messages = mutableListOf<Message>()
        for (array in arrays) {
            for (index in 0 until array.length()) {
                val element = array.optJSONArray(index) ?: continue
                val code = element.optInt(0, -1)
                if (code < 0) continue
                val payload = element.opt(1)
                val meta = element.optJSONObject(2)
                val url = when (payload) {
                    is String -> payload
                    is JSONObject -> payload.optString("url").takeIf { it.isNotBlank() }
                    else -> null
                }
                messages += Message(code, url, meta)
            }
        }
        return messages
    }

    private fun parseTopLevelArrays(text: String): List<JSONArray> {
        runCatching { return listOf(JSONArray(text)) }
        val result = mutableListOf<JSONArray>()
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for (index in text.indices) {
            val ch = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '[' -> {
                    if (depth == 0) start = index
                    depth++
                }
                ']' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) {
                            runCatching { result += JSONArray(text.substring(start, index + 1)) }
                            start = -1
                        }
                    }
                }
            }
        }
        return result
    }

    private fun buildMedia(messages: List<Message>): GalleryMedia? {
        val images = mutableListOf<String>()
        val videos = mutableListOf<String>()
        val audio = mutableListOf<String>()
        var title: String? = null
        var ext: String? = null
        for (message in messages) {
            if (message.code != CODE_URL || message.url.isNullOrBlank()) continue
            val meta = message.meta
            val type = meta?.optString("type").orEmpty().lowercase()
            val rawExt = meta?.optString("extension").orEmpty().lowercase()
            val pathExt = runCatching {
                URI(message.url).path.substringAfterLast('.', "").lowercase()
            }.getOrDefault("").take(5)
            val extension = rawExt.ifBlank { pathExt }
            if (title.isNullOrBlank()) {
                title = listOf("title", "desc", "description")
                    .mapNotNull { meta?.optString(it)?.takeIf(String::isNotBlank) }
                    .firstOrNull()
            }
            when {
                extension in AUDIO_EXTENSIONS || type == "audio" -> audio += message.url
                extension in VIDEO_EXTENSIONS || type == "video" -> {
                    videos += message.url
                    if (ext.isNullOrBlank()) ext = extension.ifBlank { "mp4" }
                }
                type == "image" || extension in IMAGE_EXTENSIONS -> images += message.url
                else -> {
                    // Unclassified URLs from gallery-dl are usually images; accept by extension only.
                    if (extension in IMAGE_EXTENSIONS) images += message.url
                }
            }
        }
        if (images.isEmpty() && videos.isEmpty() && audio.isEmpty()) {
            Log.d(TAG, "gallery-dl returned no usable media")
            return null
        }
        return GalleryMedia(
            title = title?.trim()?.takeIf { it.isNotBlank() },
            images = images.distinct(),
            videos = videos.distinct(),
            audio = audio.distinct(),
            ext = ext,
        )
    }

    private const val CODE_URL = 3
    private const val CODE_QUEUE = 6
}
