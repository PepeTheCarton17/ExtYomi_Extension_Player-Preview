package eu.kanade.tachiyomi.ui.player.transcode

import eu.kanade.tachiyomi.ui.player.cache.ByteRange
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileInputStream

/**
 * Serves the growing HLS playlist and its segments to mpv over loopback. Segment requests support
 * Range, and every response carries CORS headers.
 */
internal class Av1TranscodeServer(
    private val dir: File,
    private val token: String,
) : NanoHTTPD(LOOPBACK, 0) {

    @Volatile
    private var lastPlaylist: String? = null

    fun startServer(): Boolean = try {
        start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
        true
    } catch (e: Exception) {
        false
    }

    fun playlistUrl(): String = "http://$LOOPBACK:$listeningPort/$token/${Av1TranscodePlan.PLAYLIST_NAME}"

    override fun useGzipWhenAccepted(response: Response): Boolean = false

    override fun serve(session: IHTTPSession): Response {
        if (session.method == Method.OPTIONS) {
            return withCors(newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, ""), includeRanges = false)
        }
        val uri = session.uri.trimStart('/')
        val prefix = "$token/"
        if (!uri.startsWith(prefix)) return withCors(notFound(), includeRanges = false)
        val name = uri.removePrefix(prefix)
        if (name != Av1TranscodePlan.PLAYLIST_NAME && !SEGMENT_NAME.matches(name)) {
            return withCors(notFound(), includeRanges = false)
        }
        val file = File(dir, name)
        if (!isInsideDir(file) || !file.isFile || file.length() <= 0L) {
            return withCors(notFound(), includeRanges = false)
        }
        if (name == Av1TranscodePlan.PLAYLIST_NAME) {
            val raw = runCatching { file.readText() }.getOrNull()
            val body = if (raw != null && raw.startsWith("#EXTM3U") && "#EXTINF:" in raw) {
                HlsGrowth.forServing(raw).also { lastPlaylist = it }
            } else {
                // FFmpeg rewrites the playlist on every segment; if a read catches it mid-write,
                // keep serving the last complete one until the next reload.
                lastPlaylist ?: return withCors(notFound(), includeRanges = false)
            }
            return withCors(
                newFixedLengthResponse(Response.Status.OK, HLS_MIME, body).apply {
                    addHeader("Cache-Control", "no-cache, no-store")
                },
                includeRanges = false,
            )
        }
        pruneOldSegments(name)
        if (session.method == Method.HEAD) {
            return withCors(
                newFixedLengthResponse(Response.Status.OK, SEGMENT_MIME, "").apply {
                    addHeader("Content-Length", file.length().toString())
                },
                includeRanges = true,
            )
        }
        return withCors(serveRange(session, file), includeRanges = true)
    }

    // mpv plays sequentially; once a segment is well behind the one being fetched it's only needed
    // for seeking, and the player restarts the conversion for seeks instead. Keep a small window
    // so a slow/reloading player can't hit a deleted file and disk use stays bounded.
    private fun pruneOldSegments(currentName: String) {
        val current = SEGMENT_INDEX.matchEntire(currentName)?.groupValues?.get(1)?.toIntOrNull() ?: return
        val oldestKept = current - KEEP_SEGMENTS_BEHIND
        if (oldestKept <= 0) return
        dir.listFiles()?.forEach { file ->
            val index = SEGMENT_INDEX.matchEntire(file.name)?.groupValues?.get(1)?.toIntOrNull() ?: return@forEach
            if (index < oldestKept) runCatching { file.delete() }
        }
    }

    private fun serveRange(session: IHTTPSession, file: File): Response {
        val length = file.length()
        val rangeHeader = session.headers["range"]
        if (rangeHeader == null) {
            return newFixedLengthResponse(Response.Status.OK, SEGMENT_MIME, FileInputStream(file), length)
        }
        if (ByteRange.startsPastEnd(rangeHeader, length)) {
            return newFixedLengthResponse(RangeNotSatisfiable, MIME_PLAINTEXT, "").apply {
                addHeader("Content-Range", "bytes */$length")
            }
        }
        val range = ByteRange.resolve(rangeHeader, length)
            ?: return newFixedLengthResponse(Response.Status.OK, SEGMENT_MIME, FileInputStream(file), length)
        val start = range.first
        val count = range.last - start + 1
        val stream = FileInputStream(file).apply {
            channel.position(start)
        }
        return newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, SEGMENT_MIME, stream, count).apply {
            addHeader("Content-Range", "bytes $start-${range.last}/$length")
        }
    }

    private fun withCors(response: Response, includeRanges: Boolean): Response = response.apply {
        addHeader("Access-Control-Allow-Origin", "*")
        addHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
        addHeader("Access-Control-Allow-Headers", "*")
        if (includeRanges) {
            addHeader("Accept-Ranges", "bytes")
            addHeader("Access-Control-Expose-Headers", "Content-Range, Content-Length, Accept-Ranges")
        }
    }

    private fun isInsideDir(file: File): Boolean = runCatching {
        file.canonicalFile.parentFile == dir.canonicalFile
    }.getOrDefault(false)

    private fun notFound(): Response = newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")

    private object RangeNotSatisfiable : Response.IStatus {
        override fun getDescription() = "416 Range Not Satisfiable"
        override fun getRequestStatus() = 416
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val HLS_MIME = "application/vnd.apple.mpegurl"
        const val SEGMENT_MIME = "video/mp2t"
        const val MIME_PLAINTEXT = "text/plain"
        const val KEEP_SEGMENTS_BEHIND = 8
        val SEGMENT_NAME = Regex("""seg\d+\.ts""")
        val SEGMENT_INDEX = Regex("""seg(\d+)\.ts""")
    }
}
