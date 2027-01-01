package eu.kanade.tachiyomi.ui.player.transcode

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Av1TranscodePlanTest {

    private fun request(
        isHls: Boolean = true,
        startMs: Long = 0L,
        audio: Av1AudioMode = Av1AudioMode.AAC,
        hardwareDecodeAv1: Boolean = false,
    ) = Av1TranscodeRequest(
        inputUrl = "http://127.0.0.1:1234/stream/index.m3u8",
        outputDir = "/cache/av1",
        isHls = isHls,
        startMs = startMs,
        audio = audio,
        hardwareDecodeAv1 = hardwareDecodeAv1,
    )

    private fun joined(request: Av1TranscodeRequest) = Av1TranscodePlan.arguments(request).joinToString(" ")

    @Test
    fun `writes a growing event playlist with H264 hardware encoding`() {
        val args = Av1TranscodePlan.arguments(request())
        val joined = args.joinToString(" ")

        assertEquals("http://127.0.0.1:1234/stream/index.m3u8", args[args.indexOf("-i") + 1])
        val videoOptions = "-c:v h264_mediacodec -b:v 2500000 -pix_fmt yuv420p -g 48 " +
            "-force_key_frames expr:gte(t,n_forced*2) -ndk_codec 1"
        assertTrue(videoOptions in joined, joined)
        assertTrue("-f hls -hls_time 2 -hls_list_size 0 -hls_playlist_type event" in joined, joined)
        assertTrue("-hls_flags temp_file -hls_segment_type mpegts" in joined, joined)
        assertTrue("-hls_segment_filename /cache/av1/seg%05d.ts /cache/av1/index.m3u8" in joined, joined)
        assertFalse("libx264" in joined, joined)
        assertFalse("-copyts" in joined, joined)
        assertFalse("-c:a" in joined && "-an" in joined, joined)
    }

    @Test
    fun `uses the input options for HLS only`() {
        val hls = Av1TranscodePlan.arguments(request(isHls = true))
        val progressive = Av1TranscodePlan.arguments(request(isHls = false))
        val inputIndex = hls.indexOf("-i")

        assertTrue(hls.take(inputIndex).joinToString(" ").contains("-extension_picky 0 -f hls"), hls.toString())
        assertFalse(progressive.joinToString(" ").contains("-extension_picky"), progressive.toString())
        assertFalse("-f hls" in progressive.take(progressive.indexOf("-i")).joinToString(" "), progressive.toString())
    }

    @Test
    fun `throttles reading and seeks to the requested start position`() {
        val args = Av1TranscodePlan.arguments(request(startMs = 90_500L))
        val inputIndex = args.indexOf("-i")

        assertTrue("-readrate 1.25" in args.take(inputIndex).joinToString(" "), args.toString())
        assertEquals("-ss", args[args.indexOf("-ss")])
        assertEquals("90.500", args[args.indexOf("-ss") + 1])
    }

    @Test
    fun `does not seek when the stream starts at zero`() {
        assertFalse("-ss" in Av1TranscodePlan.arguments(request(startMs = 0L)))
    }

    @Test
    fun `decodes AV1 in hardware only when requested`() {
        val hardware = Av1TranscodePlan.arguments(request(hardwareDecodeAv1 = true))
        val software = Av1TranscodePlan.arguments(request(hardwareDecodeAv1 = false))

        val inputOptions = hardware.take(hardware.indexOf("-i")).joinToString(" ")
        assertTrue("-c:v:0 av1_mediacodec" in inputOptions, hardware.toString())
        assertFalse("av1_mediacodec" in software.joinToString(" "), software.toString())
    }

    @Test
    fun `audio can be encoded copied or dropped`() {
        val aac = joined(request(audio = Av1AudioMode.AAC))
        val copy = joined(request(audio = Av1AudioMode.COPY))
        val none = joined(request(audio = Av1AudioMode.NONE))

        assertTrue("-map 0:a:0?" in aac, aac)
        assertTrue("-c:a aac -b:a 128k" in aac, aac)
        assertTrue("-map 0:a:0?" in copy, copy)
        assertTrue("-c:a copy" in copy, copy)
        assertFalse("-map 0:a:0?" in none, none)
        assertTrue("-an" in none, none)
        assertFalse("-c:a" in none, none)
    }

    @Test
    fun `formats seconds with millisecond precision`() {
        assertEquals("0.000", Av1TranscodePlan.formatSeconds(0L))
        assertEquals("1.250", Av1TranscodePlan.formatSeconds(1_250L))
        assertEquals("0.000", Av1TranscodePlan.formatSeconds(-5L))
    }
}
