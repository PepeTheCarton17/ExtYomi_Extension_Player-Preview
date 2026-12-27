package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

class HosterCacheTest {

    private var now = 0L

    private fun cache(
        hosterTtl: Long = 24 * 60,
        videoTtl: Long = 120,
        maxEpisodes: Int = 50,
        maxHosters: Int = 300,
    ) = HosterCache(
        hosterTtl = { hosterTtl.minutes },
        videoTtl = { videoTtl.minutes },
        maxEpisodes = maxEpisodes,
        maxHosters = maxHosters,
        clock = { now },
    )

    private fun hoster(name: String, videos: List<Video>? = null) = Hoster(
        hosterUrl = "https://$name.example/episode",
        hosterName = name,
        videoList = videos,
    )

    private fun video(url: String, title: String = "1080p") = Video(videoUrl = url, videoTitle = title)

    @Test
    fun `hoster lists expire with their own ttl`() {
        val cache = cache(hosterTtl = 60, videoTtl = 120)
        val hosters = listOf(hoster("Voe"))

        cache.putHosters(1L, "episode-1", hosters)
        now = 59 * 60_000L
        assertEquals(hosters, cache.getHosters(1L, "episode-1"))

        now = 60 * 60_000L
        assertNull(cache.getHosters(1L, "episode-1"))
    }

    @Test
    fun `video lists expire with their own ttl`() {
        val cache = cache()
        val hoster = hoster("Voe")
        val videos = listOf(video("https://cdn.example/1.mp4"))

        cache.putVideos(1L, hoster, videos, episodeUrl = "episode-1")
        now = 119 * 60_000L
        assertEquals(videos, cache.getVideos(1L, hoster, "episode-1"))

        now = 120 * 60_000L
        assertNull(cache.getVideos(1L, hoster, "episode-1"))
    }

    @Test
    fun `invalidating one episode keeps the other episodes of the same hoster`() {
        val cache = cache()
        val hoster = hoster("Voe")

        cache.putVideos(1L, hoster, listOf(video("https://cdn.example/1.mp4")), episodeUrl = "episode-1")
        cache.putVideos(1L, hoster, listOf(video("https://cdn.example/2.mp4")), episodeUrl = "episode-2")

        cache.invalidateVideos(1L, hoster, "episode-1")

        assertNull(cache.getVideos(1L, hoster, "episode-1"))
        assertNotNull(cache.getVideos(1L, hoster, "episode-2"))
    }

    @Test
    fun `episode invalidation drops the hoster list and all its videos`() {
        val cache = cache()
        val first = hoster("Voe")
        val second = hoster("Filemoon")

        cache.putHosters(1L, "episode-1", listOf(first, second))
        cache.putVideos(1L, first, listOf(video("https://cdn.example/1.mp4")), episodeUrl = "episode-1")
        cache.putVideos(1L, first, listOf(video("https://cdn.example/2.mp4")), episodeUrl = "episode-2")

        cache.invalidateEpisode(1L, "episode-1")

        assertNull(cache.getHosters(1L, "episode-1"))
        assertNull(cache.getVideos(1L, first, "episode-1"))
        assertNotNull(cache.getVideos(1L, first, "episode-2"))
    }

    @Test
    fun `a hoster list with embedded videos is not stored when video caching is off`() {
        val cache = cache(videoTtl = 0)
        val embedded = hoster("No hoster list", listOf(video("https://cdn.example/1.mp4")))

        cache.putHosters(1L, "episode-1", listOf(embedded))

        assertNull(cache.getHosters(1L, "episode-1"))
    }

    @Test
    fun `loopback links are not persisted and do not survive a restore`() {
        val cache = cache()
        val local = hoster("TorrServer", listOf(video("http://127.0.0.1:8090/stream/1")))
        val remote = hoster("Voe", listOf(video("https://cdn.example/1.mp4")))

        cache.putHosters(1L, "episode-local", listOf(local))
        cache.putHosters(1L, "episode-remote", listOf(remote))
        cache.putVideos(1L, local, local.videoList!!, episodeUrl = "episode-local")
        cache.putVideos(1L, remote, remote.videoList!!, episodeUrl = "episode-remote")

        val snapshot = cache.toSnapshot()

        assertTrue(snapshot.hosters.none { it.key.contains("episode-local") })
        assertTrue(snapshot.videos.none { it.key.contains("episode-local") })
        assertTrue(snapshot.hosters.any { it.key.contains("episode-remote") })
        assertTrue(snapshot.videos.any { it.key.contains("episode-remote") })
    }

    @Test
    fun `clear source only removes the requested source`() {
        val cache = cache()
        cache.putHosters(1L, "episode-1", listOf(hoster("Voe")))
        cache.putHosters(2L, "episode-2", listOf(hoster("Voe")))

        cache.clearSource(1L)

        assertNull(cache.getHosters(1L, "episode-1"))
        assertNotNull(cache.getHosters(2L, "episode-2"))
    }

    @Test
    fun `known names include the servers of extensions without a hoster list`() {
        val cache = cache()
        val noHosters = Hoster(
            hosterName = Hoster.NO_HOSTER_LIST,
            videoList = listOf(
                video("https://cdn.example/1.mp4", "Okru:1080p"),
                video("https://cdn.example/2.mp4", "StreamWish - 720p"),
            ),
        )

        cache.putHosters(1L, "episode-1", listOf(noHosters))

        assertEquals(listOf("Okru", "StreamWish"), cache.hosterNames(1L))
    }

    @Test
    fun `remembering a resolved quality keeps it in the cached video list`() {
        val cache = cache()
        val hoster = hoster("Voe")
        val unresolved = video("https://page.example/1080", "1080p")
        val other = video("https://cdn.example/720.mp4", "720p")
        cache.putVideos(1L, hoster, listOf(unresolved, other), episodeUrl = "episode-1")
        val resolved = unresolved.copy(videoUrl = "https://cdn.example/1080.mp4", initialized = true)

        cache.rememberResolvedVideo(1L, hoster, "episode-1", unresolved, resolved)

        val cached = cache.getVideos(1L, hoster, "episode-1")
        assertEquals(resolved, cached?.get(0))
        assertEquals(other, cached?.get(1))
    }

    @Test
    fun `resolved links are kept in memory but not persisted in the snapshot`() {
        val cache = cache()
        val hoster = hoster("Voe")
        val unresolved = video("https://page.example/1080", "1080p")
        cache.putVideos(1L, hoster, listOf(unresolved), episodeUrl = "episode-1")
        val resolved = unresolved.copy(videoUrl = "https://cdn.example/1080.mp4", initialized = true)

        cache.rememberResolvedVideo(1L, hoster, "episode-1", unresolved, resolved)

        val snapshot = cache.toSnapshot()
        assertTrue(snapshot.videos.none { it.key.contains("episode-1") })
    }

    @Test
    fun `bounded maps evict the oldest entries`() {
        val cache = cache(maxEpisodes = 2)
        cache.putHosters(1L, "episode-1", listOf(hoster("Voe")))
        cache.putHosters(1L, "episode-2", listOf(hoster("Voe")))
        cache.putHosters(1L, "episode-3", listOf(hoster("Voe")))

        assertNull(cache.getHosters(1L, "episode-1"))
        assertNotNull(cache.getHosters(1L, "episode-2"))
        assertNotNull(cache.getHosters(1L, "episode-3"))
    }
}
