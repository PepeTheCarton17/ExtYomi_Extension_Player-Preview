package eu.kanade.tachiyomi.ui.player.transcode

import java.util.Locale

internal enum class Av1AudioMode { AAC, COPY, NONE }

internal data class Av1TranscodeRequest(
    val inputUrl: String,
    val outputDir: String,
    val isHls: Boolean,
    val startMs: Long = 0L,
    val audio: Av1AudioMode = Av1AudioMode.AAC,
    val hardwareDecodeAv1: Boolean = false,
)

/**
 * Arguments for FFmpegKit that convert a video to H.264/AAC and write it as a growing HLS EVENT
 * playlist. The ffmpeg-kit-next build used by the app only ships hardware encoders (no libx264),
 * so the video is encoded with `h264_mediacodec` and converted to 8-bit yuv420p first (10-bit AV1
 * is common in anime and MediaCodec encoders reject 10-bit input).
 *
 * `-readrate` keeps FFmpeg close to real-time instead of downloading and converting the whole
 * episode at once; the playlist and segments grow as playback advances.
 */
internal object Av1TranscodePlan {

    const val READ_RATE = 1.25
    const val VIDEO_BITRATE = "2500000"
    const val AUDIO_BITRATE = "128k"
    const val SEGMENT_SECONDS = 2
    const val GOP_FRAMES = 48
    const val PLAYLIST_NAME = "index.m3u8"
    const val SEGMENT_PATTERN = "seg%05d.ts"

    fun arguments(request: Av1TranscodeRequest): List<String> = buildList {
        add("-hide_banner")
        add("-nostdin")
        add("-y")
        if (request.startMs > 0L) {
            add("-ss")
            add(formatSeconds(request.startMs))
        }
        addAll(listOf("-readrate", READ_RATE.toString()))
        if (request.isHls) {
            // Some hosts disguise HLS segments as .html/.jpg; the demuxer rejects them without this.
            addAll(listOf("-extension_picky", "0"))
            add("-f")
            add("hls")
        }
        if (request.hardwareDecodeAv1) {
            addAll(listOf("-c:v:0", "av1_mediacodec"))
        }
        add("-i")
        add(request.inputUrl)
        addAll(listOf("-map", "0:v:0"))
        if (request.audio != Av1AudioMode.NONE) {
            addAll(listOf("-map", "0:a:0?"))
        }
        addAll(
            listOf(
                "-c:v", "h264_mediacodec",
                "-b:v", VIDEO_BITRATE,
                "-pix_fmt", "yuv420p",
                "-g", GOP_FRAMES.toString(),
                // Force regular keyframes so HLS segment boundaries stay seekable/decodable.
                "-force_key_frames", "expr:gte(t,n_forced*$SEGMENT_SECONDS)",
                // NDK MediaCodec encoder path of ffmpeg-kit-next.
                "-ndk_codec", "1",
            ),
        )
        when (request.audio) {
            Av1AudioMode.AAC -> addAll(listOf("-c:a", "aac", "-b:a", AUDIO_BITRATE))
            Av1AudioMode.COPY -> addAll(listOf("-c:a", "copy"))
            Av1AudioMode.NONE -> add("-an")
        }
        addAll(
            listOf(
                "-f", "hls",
                "-hls_time", SEGMENT_SECONDS.toString(),
                "-hls_list_size", "0",
                "-hls_playlist_type", "event",
                "-hls_flags", "temp_file",
                "-hls_segment_type", "mpegts",
                "-hls_segment_filename", "${request.outputDir}/$SEGMENT_PATTERN",
                "${request.outputDir}/$PLAYLIST_NAME",
            ),
        )
    }

    internal fun formatSeconds(ms: Long): String =
        String.format(Locale.ROOT, "%.3f", ms.coerceAtLeast(0L) / 1000.0)
}
