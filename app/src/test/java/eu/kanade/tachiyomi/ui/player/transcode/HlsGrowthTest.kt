package eu.kanade.tachiyomi.ui.player.transcode

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HlsGrowthTest {

    private val growing = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-TARGETDURATION:2
        #EXT-X-MEDIA-SEQUENCE:0
        #EXT-X-PLAYLIST-TYPE:EVENT
        #EXTINF:2.000,
        seg00000.ts
        #EXTINF:2.000,
        seg00001.ts
    """.trimIndent()

    @Test
    fun `a growing event playlist is not complete until ENDLIST`() {
        assertTrue(HlsGrowth.isEventPlaylist(growing))
        assertFalse(HlsGrowth.isComplete(growing))
        assertTrue(HlsGrowth.isComplete("$growing\n#EXT-X-ENDLIST"))
    }

    @Test
    fun `is playable once it lists a segment that exists`() {
        assertTrue(HlsGrowth.isPlayable(growing) { it == "seg00000.ts" })
        assertTrue(HlsGrowth.isPlayable(growing) { it == "seg00001.ts" })
        assertFalse(HlsGrowth.isPlayable(growing) { false })
        assertFalse(HlsGrowth.isPlayable("not a playlist", { true }))
        assertFalse(HlsGrowth.isPlayable("#EXTM3U\n#EXT-X-PLAYLIST-TYPE:EVENT", { true }))
    }

    @Test
    fun `matches absolute segment paths by their file name`() {
        val withAbsolutePath = """
            #EXTM3U
            #EXT-X-PLAYLIST-TYPE:EVENT
            #EXTINF:2.000,
            /data/user/0/app/cache/av1_transcode/session/seg00000.ts
        """.trimIndent()

        assertTrue(HlsGrowth.isPlayable(withAbsolutePath) { it == "seg00000.ts" })
        assertEquals(listOf("seg00000.ts"), HlsGrowth.segmentUris(HlsGrowth.forServing(withAbsolutePath)))
    }

    @Test
    fun `serving a playlist rewrites only segment lines to relative names`() {
        val served = HlsGrowth.forServing(
            """
            #EXTM3U
            #EXT-X-PLAYLIST-TYPE:EVENT
            #EXTINF:2.000,
            /tmp/session/seg00000.ts
            #EXTINF:2.000,
            seg00001.ts
            """.trimIndent(),
        ).lines()

        assertEquals("#EXTM3U", served[0])
        assertEquals("#EXT-X-PLAYLIST-TYPE:EVENT", served[1])
        assertEquals("#EXTINF:2.000,", served[2])
        assertEquals("seg00000.ts", served[3])
        assertEquals("seg00001.ts", served[5])
    }

    @Test
    fun `sums the listed EXTINF durations`() {
        assertEquals(4.0, HlsGrowth.durationSeconds(growing))
        assertEquals(
            6.5,
            HlsGrowth.durationSeconds(
                """
                #EXTM3U
                #EXTINF:2.500,
                seg00000.ts
                #EXTINF:4.000,
                seg00001.ts
                #EXTINF:2.000,
                """.trimIndent(),
            ),
        )
    }
}
