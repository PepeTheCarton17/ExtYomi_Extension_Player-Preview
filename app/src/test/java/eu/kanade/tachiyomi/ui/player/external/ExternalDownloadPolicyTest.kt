package eu.kanade.tachiyomi.ui.player.external

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExternalDownloadPolicyTest {

    @Test
    fun `shared local video does not need URL Module`() {
        val localFile = "file:///data/user/0/app/cache/shared_videos/shared_1.mp4"
        assertFalse(
            ExternalDownloadPolicy.requiresResolverDownload(
                episodeUrl = localFile,
                sourceUrl = "content://media/external/video/media/50",
            ),
        )
        assertEquals(
            "/data/user/0/app/cache/shared_videos/shared_1.mp4",
            ExternalDownloadPolicy.localMediaPath(localFile),
        )
    }

    @Test
    fun `direct media link does not need URL Module`() {
        val direct = "https://cdn.example.com/video/movie.mp4?token=abc"
        assertFalse(ExternalDownloadPolicy.requiresResolverDownload(direct, direct))
        assertNull(ExternalDownloadPolicy.localMediaPath(direct))
    }

    @Test
    fun `media extracted from a web page keeps using URL Module`() {
        assertTrue(
            ExternalDownloadPolicy.requiresResolverDownload(
                episodeUrl = "https://cdn.example.com/stream/123.m3u8",
                sourceUrl = "https://example.com/watch/123",
            ),
        )
        assertTrue(
            ExternalDownloadPolicy.requiresResolverDownload(
                episodeUrl = "https://cdn.example.com/video.mp4",
                sourceUrl = "https://example.com/posts/123",
            ),
        )
    }
}
