package eu.kanade.tachiyomi.ui.player.transcode

import eu.kanade.tachiyomi.ui.player.cache.HlsPlaylist
import eu.kanade.tachiyomi.ui.player.cast.Av1Detection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What a quick look at the start of a stream says about converting it. */
data class Av1ProbeResult(val isAv1: Boolean, val isHls: Boolean) {
    companion object {
        val UNKNOWN = Av1ProbeResult(isAv1 = false, isHls = false)
    }
}

/**
 * Checks before playback whether [url] is AV1, without downloading more than a few kilobytes:
 * HLS master playlists with `CODECS` av01, the fMP4 initialization segment (or first fMP4 segment)
 * of media playlists, and the first bytes of progressive MP4/fMP4 files. A progressive MP4 whose
 * `moov` atom lies past the first bytes (not faststart) can't be recognized here and is treated as
 * not AV1.
 */
class Av1PlaybackProbe(client: OkHttpClient) {

    private val client = client.newBuilder()
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun probe(url: String, headers: Headers): Av1ProbeResult = withContext(Dispatchers.IO) {
        val httpUrl = url.toHttpUrlOrNull() ?: return@withContext Av1ProbeResult.UNKNOWN
        try {
            probeHttp(httpUrl, headers, System.currentTimeMillis() + DEADLINE_MS)
        } catch (e: IOException) {
            Av1ProbeResult.UNKNOWN
        }
    }

    private fun probeHttp(url: HttpUrl, headers: Headers, deadlineMs: Long): Av1ProbeResult {
        val start = fetchStart(url, headers, deadlineMs)
        val text = String(start, Charsets.UTF_8).removePrefix("\uFEFF")
        if (!HlsPlaylist.startsLikePlaylist(text)) {
            return Av1ProbeResult(
                isAv1 = Av1Detection.isIsoBmffStart(start) && Av1Detection.isAv1InitSegment(start),
                isHls = false,
            )
        }
        var mediaUrl = url
        var playlist = text
        if ("#EXT-X-STREAM-INF" in playlist) {
            if (Av1Detection.highestVariantDeclaresAv1(playlist)) {
                return Av1ProbeResult(isAv1 = true, isHls = true)
            }
            val variant = HlsPlaylist.highestVariant(playlist, url)
                ?: return Av1ProbeResult(isAv1 = false, isHls = true)
            mediaUrl = variant
            playlist = runCatching {
                String(fetchStart(variant, headers, deadlineMs), Charsets.UTF_8).removePrefix("\uFEFF")
            }.getOrNull()
                ?.takeIf(HlsPlaylist::startsLikePlaylist)
                ?: return Av1ProbeResult(isAv1 = false, isHls = true)
        }
        if (Av1Detection.declaredInPlaylist(playlist)) return Av1ProbeResult(isAv1 = true, isHls = true)
        val initUrl = Av1Detection.initSegmentUrl(playlist, mediaUrl)
        if (initUrl != null) {
            val init = runCatching { fetchStart(initUrl, headers, deadlineMs) }.getOrNull()
                ?: return Av1ProbeResult(isAv1 = false, isHls = true)
            return Av1ProbeResult(isAv1 = Av1Detection.isAv1InitSegment(init), isHls = true)
        }
        val first = HlsPlaylist.mediaSegments(playlist, mediaUrl).firstOrNull()
            ?: return Av1ProbeResult(isAv1 = false, isHls = true)
        if (first.encodedPath.endsWith(".ts", ignoreCase = true)) {
            return Av1ProbeResult(isAv1 = false, isHls = true)
        }
        val segment = runCatching { fetchStart(first, headers, deadlineMs) }.getOrNull()
            ?: return Av1ProbeResult(isAv1 = false, isHls = true)
        val av1 = Av1Detection.isIsoBmffStart(segment) && Av1Detection.isAv1InitSegment(segment)
        return Av1ProbeResult(isAv1 = av1, isHls = true)
    }

    private fun fetchStart(url: HttpUrl, headers: Headers, deadlineMs: Long): ByteArray {
        if (System.currentTimeMillis() > deadlineMs) throw IOException("Probe timed out")
        val request = Request.Builder().url(url).headers(headers).build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.peekBody(MAX_BYTES).bytes()
        }
    }

    private companion object {
        const val CALL_TIMEOUT_SECONDS = 4L
        const val DEADLINE_MS = 6_000L
        const val MAX_BYTES = 128L * 1024
    }
}
