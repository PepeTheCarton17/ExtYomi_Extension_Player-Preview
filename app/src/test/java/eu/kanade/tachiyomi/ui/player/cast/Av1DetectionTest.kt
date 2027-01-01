package eu.kanade.tachiyomi.ui.player.cast

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Av1DetectionTest {

    @Test
    fun `finds AV1 in the highest bandwidth variant only`() {
        val av1Highest = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS="avc1.4d401f,mp4a.40.2"
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS="av01.0.08M.08,mp4a.40.2"
            high.m3u8
        """.trimIndent()
        val avcHighest = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS="av01.0.08M.08,mp4a.40.2"
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS="avc1.4d401f,mp4a.40.2"
            high.m3u8
        """.trimIndent()

        assertTrue(Av1Detection.highestVariantDeclaresAv1(av1Highest))
        assertFalse(Av1Detection.highestVariantDeclaresAv1(avcHighest))
        assertFalse(Av1Detection.highestVariantDeclaresAv1("#EXTM3U\n#EXT-X-TARGETDURATION:2"))
    }

    @Test
    fun `recognizes AV1 sample entry in an init segment`() {
        val entry = "av01".toByteArray(Charsets.US_ASCII)
        val init = ByteArray(16) + entry + ByteArray(8)

        assertTrue(Av1Detection.isAv1InitSegment(init))
        assertFalse(Av1Detection.isAv1InitSegment(ByteArray(32) { 1 }))
        assertFalse(Av1Detection.isAv1InitSegment(ByteArray(3)))
    }

    @Test
    fun `recognizes the start of an ISO BMFF box`() {
        val ftyp = byteArrayOf(0, 0, 0, 0x18.toByte()) + "ftypmp42".toByteArray(Charsets.US_ASCII)
        val html = "<!DOCTYPE html>".toByteArray(Charsets.US_ASCII)

        assertTrue(Av1Detection.isIsoBmffStart(ftyp))
        assertTrue(Av1Detection.isIsoBmffStart(byteArrayOf(0, 0, 0, 0x20.toByte()) + "styp".toByteArray()))
        assertFalse(Av1Detection.isIsoBmffStart(html))
        assertFalse(Av1Detection.isIsoBmffStart(ByteArray(4)))
    }
}
