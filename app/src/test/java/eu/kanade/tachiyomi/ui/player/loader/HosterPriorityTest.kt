package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.model.Video
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HosterPriorityTest {

    @Test
    fun `names are trimmed and empty entries dropped`() {
        assertEquals(
            listOf("Voe", "Filemoon", "StreamWish"),
            HosterPriority.parseNames(" Voe, ,Filemoon , StreamWish "),
        )
    }

    @Test
    fun `sort puts keywords first and disabled entries last`() {
        val priority = HosterPriority("Filemoon, Voe", "StreamWish")
        val names = listOf("StreamWish", "Other", "Voe", "Filemoon")

        assertEquals(
            listOf("Filemoon", "Voe", "Other", "StreamWish"),
            priority.sort(names) { it },
        )
    }

    @Test
    fun `server name is read from the video title of extensions without hosters`() {
        assertEquals("Okru", HosterPriority.serverName("Okru:1080p"))
        assertEquals("StreamWish", HosterPriority.serverName("StreamWish - 720p"))
        assertEquals("Filemoon", HosterPriority.serverName("Filemoon (1080p)"))
        assertEquals("Dood", HosterPriority.serverName("Dood | 1080p"))
    }

    @Test
    fun `videos of a source without hosters follow the quality keywords and disabled servers`() {
        val priority = HosterPriority("1080p, 720p", "Okru")
        val videos = listOf(
            Video(videoUrl = "https://cdn.example/1", videoTitle = "Okru:1080p"),
            Video(videoUrl = "https://cdn.example/2", videoTitle = "Dood:720p"),
            Video(videoUrl = "https://cdn.example/3", videoTitle = "Dood:1080p"),
        )

        val sorted = priority.sortVideosWithoutHosters(videos)

        assertEquals(listOf("Dood:1080p", "Dood:720p", "Okru:1080p"), sorted.map { it.videoTitle })
    }

    @Test
    fun `merge keeps names from other sources`() {
        assertEquals(
            listOf("Other", "Voe", "Filemoon", "Last"),
            HosterPriority.mergeOrder(listOf("Other", "Voe", "Last"), listOf("Voe", "Filemoon")),
        )
        assertEquals(
            listOf("Voe", "Other"),
            HosterPriority.mergeOrder(listOf("Other"), listOf("Voe")),
        )
    }

    @Test
    fun `disabled state is replaced for the episode names only`() {
        assertEquals(
            listOf("Other", "Voe"),
            HosterPriority.mergeDisabled(listOf("Other", "Voe", "Filemoon"), listOf("Voe", "Filemoon"), setOf("Voe")),
        )
    }

    @Test
    fun `empty priority does not change the list`() {
        val priority = HosterPriority("", "")
        assertTrue(priority.isEmpty)
        assertFalse(priority.isDisabled("Voe"))

        val videos = listOf(
            Video(videoUrl = "https://cdn.example/1", videoTitle = "720p"),
            Video(videoUrl = "https://cdn.example/2", videoTitle = "1080p"),
        )
        assertEquals(videos, priority.sortVideosWithoutHosters(videos))
    }
}
