package eu.kanade.tachiyomi.ui.player.transcode

import android.content.Context
import android.os.SystemClock
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.Session
import com.arthenica.ffmpegkit.SessionState
import eu.kanade.tachiyomi.data.download.anime.DownloadStreamRelay
import eu.kanade.tachiyomi.data.download.anime.FfmpegTls
import kotlinx.coroutines.delay
import logcat.LogPriority
import okhttp3.Headers
import okhttp3.OkHttpClient
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One live AV1 -> H.264 conversion: FFmpegKit reads the original stream through a
 * [DownloadStreamRelay] (which forwards the video's headers and rewrites HLS playlists), writes a
 * growing HLS EVENT playlist into a private cache directory, and an [Av1TranscodeServer] serves it
 * to mpv over loopback.
 *
 * The whole episode is never fetched up front: FFmpeg's `-readrate` only advances slightly faster
 * than playback. On [stop] the FFmpeg session is cancelled, the server and relay closed and the
 * temporary directory removed.
 *
 * Known limitations:
 * - The conversion starts at [startMs], and every user seek (back, forward or inside the already
 *   converted part) restarts a new conversion at the target position; the old stream stays paused
 *   while the new one buffers, then the old conversion and its temporary files are dropped.
 * - While paused in the background FFmpeg keeps reading ahead at [Av1TranscodePlan.READ_RATE]
 *   until the session is stopped or the episode ends; temporary files grow while paused until
 *   playback catches up and the server prunes old segments, or [stop] removes everything.
 * - Video requires a working `h264_mediacodec` hardware encoder (the bundled ffmpeg-kit-next
 *   build has no software H.264 encoder); if it fails the player falls back to the original URL.
 *   Audio is copied into MPEG-TS when possible (AAC/MP3); if copying and AAC encoding both fail,
 *   the conversion retries video-only so the picture still plays.
 * - Only the first video and audio stream of the source are mapped; separate audio renditions
 *   (`Video.audioTracks`) and subtitles are not converted. When playback starts after the episode
 *   start, mpv external subtitles/audio tracks keep their original timeline and can be out of
 *   sync by the start offset.
 * - Restarting after a seek starts a fresh HLS playlist, so mpv's cached demuxer state and any
 *   Lua/script seek that bypasses the player's seek methods aren't translated by the offset.
 */
internal class Av1TranscodeSession(
    private val context: Context,
    private val client: OkHttpClient,
    private val inputUrl: String,
    private val headers: Headers,
    private val isHls: Boolean,
    private val startMs: Long,
    private val hardwareDecodeAv1: Boolean = false,
) {
    private val dir = File(
        context.cacheDir,
        "$WORK_DIR/${UUID.randomUUID().toString().replace("-", "")}",
    )
    private val token = UUID.randomUUID().toString().replace("-", "")
    private val relay = DownloadStreamRelay(client, headers)
    private val released = AtomicBoolean(false)

    @Volatile
    private var server: Av1TranscodeServer? = null

    @Volatile
    private var ffmpegSession: FFmpegSession? = null

    @Volatile
    private var attemptId = 0

    @Volatile
    private var attemptFailed = false

    @Volatile
    private var stopped = false

    @Volatile
    var playlistUrl: String? = null
        private set

    /**
     * Starts FFmpeg and waits until the first segment and playlist are ready. If the AAC encoder or
     * the audio stream can't be used, retries without/with copied audio before giving up. Returns
     * false on timeout, cancellation or failure; the caller must still call [stop] on false.
     */
    suspend fun startAndAwait(timeoutMs: Long): Boolean {
        try {
            // ffmpeg-kit-next's OpenSSL has no Android CA path; make HTTPS inputs work if any are read directly.
            FfmpegTls.caBundleFile(context)
            cleanStaleSessions()
            dir.mkdirs()
            relay.clearFailure()
            relay.onFailure = {
                ffmpegSession?.cancel()
                attemptFailed = true
            }
            relay.open()
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't start the AV1 conversion relay" }
            stop()
            return false
        }
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        val decodeModes = if (hardwareDecodeAv1) listOf(true, false) else listOf(false)
        attempts@ for (useHardwareDecode in decodeModes) {
            for (mode in AUDIO_MODES) {
                if (stopped) break@attempts
                clearDir()
                relay.clearFailure()
                attemptFailed = false
                val attempt = ++attemptId
                val arguments = Av1TranscodePlan.arguments(
                    Av1TranscodeRequest(
                        inputUrl = relay.relayUrl(inputUrl),
                        outputDir = dir.absolutePath,
                        isHls = isHls,
                        startMs = startMs,
                        audio = mode,
                        hardwareDecodeAv1 = useHardwareDecode,
                    ),
                )
                val session = try {
                    FFmpegKit.executeWithArgumentsAsync(
                        arguments.toTypedArray(),
                        { finished ->
                            if (attempt == attemptId) {
                                val success = finished.getReturnCode()?.isValueSuccess() == true
                                if (!success) attemptFailed = true
                            }
                        },
                        null,
                        null,
                    )
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "Couldn't start AV1 conversion" }
                    null
                }
                if (session == null) {
                    attemptFailed = true
                    break@attempts
                }
                ffmpegSession = session
                var timedOut = false
                var failed = false
                while (true) {
                    if (stopped) {
                        session.cancel()
                        stop()
                        return false
                    }
                    if (isPlaylistReady()) {
                        if (startServer()) return true
                        failed = true
                        break
                    }
                    val tracked: Session = session
                    val state = tracked.getState()
                    if (
                        attemptFailed ||
                        relay.failure != null ||
                        state == SessionState.FAILED ||
                        state == SessionState.COMPLETED
                    ) {
                        if (isPlaylistReady() && startServer()) return true
                        failed = true
                        break
                    }
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        timedOut = true
                        break
                    }
                    delay(POLL_INTERVAL_MS)
                }
                session.cancel()
                if (ffmpegSession === session) ffmpegSession = null
                logcat(LogPriority.WARN) {
                    "AV1 conversion attempt (hardware=$useHardwareDecode audio=$mode) stopped: " +
                        "timedOut=$timedOut relay=${relay.failure?.message}"
                }
                // A host/network failure isn't fixed by changing decode/audio settings.
                if (timedOut || relay.failure != null || !failed) break@attempts
                if (SystemClock.elapsedRealtime() >= deadline) break@attempts
            }
        }
        stop()
        return false
    }

    /** Whether FFmpeg already wrote the whole episode and closed the playlist with ENDLIST. */
    fun isPlaylistComplete(): Boolean {
        val playlist = runCatching { File(dir, Av1TranscodePlan.PLAYLIST_NAME).readText() }.getOrNull()
            ?: return false
        return HlsGrowth.isComplete(playlist)
    }

    fun stop() {
        if (!released.compareAndSet(false, true)) return
        stopped = true
        relay.onFailure = null
        val session = ffmpegSession
        ffmpegSession = null
        runCatching { session?.cancel() }
        runCatching { server?.stop() }
        server = null
        playlistUrl = null
        runCatching { relay.stop() }
        runCatching { dir.deleteRecursively() }
    }

    private fun isPlaylistReady(): Boolean {
        val playlist = runCatching { File(dir, Av1TranscodePlan.PLAYLIST_NAME).readText() }.getOrNull()
            ?: return false
        return HlsGrowth.isPlayable(playlist) { name ->
            val segment = File(dir, name)
            segment.isFile && segment.length() > 0L
        }
    }

    private fun startServer(): Boolean {
        if (stopped) return false
        val server = Av1TranscodeServer(dir, token)
        if (!server.startServer()) {
            runCatching { server.stop() }
            return false
        }
        if (stopped) {
            runCatching { server.stop() }
            return false
        }
        this.server = server
        playlistUrl = server.playlistUrl()
        return true
    }

    private fun clearDir() {
        dir.listFiles()?.forEach { it.deleteRecursively() }
    }

    /** Removes sessions left behind by a process that was killed before [stop] ran. */
    private fun cleanStaleSessions() {
        val root = File(context.cacheDir, WORK_DIR)
        val cutoff = System.currentTimeMillis() - STALE_SESSION_MS
        root.listFiles()?.forEach { stale ->
            if (stale.absolutePath != dir.absolutePath && stale.lastModified() < cutoff) {
                runCatching { stale.deleteRecursively() }
            }
        }
    }

    private companion object {
        const val WORK_DIR = "av1_transcode"
        const val POLL_INTERVAL_MS = 100L
        const val STALE_SESSION_MS = 24 * 60 * 60 * 1000L

        // Streams usually carry AAC, which can be copied into MPEG-TS without an encoder. Trying
        // COPY first avoids a failed attempt on builds without a software AAC encoder.
        val AUDIO_MODES = listOf(Av1AudioMode.COPY, Av1AudioMode.AAC, Av1AudioMode.NONE)
    }
}
