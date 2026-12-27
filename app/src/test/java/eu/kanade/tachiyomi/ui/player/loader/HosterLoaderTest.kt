package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.getChangedAt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HosterLoaderTest {

    private fun video(title: String) = Video(videoUrl = "https://cdn.example/video", videoTitle = title)

    private fun readyState(name: String, vararg titles: String) = HosterState.Ready(
        name = name,
        videoList = titles.map(::video),
        videoState = List(titles.size) { Video.State.QUEUE },
    )

    @Test
    fun `switch target uses the hoster name when there is a hoster list`() {
        val state = readyState("Voe", "1080p")

        assertEquals("Voe", HosterLoader.switchTargetName(state, state.videoList.first()))
    }

    @Test
    fun `switch target shows the video title when the holder name is internal`() {
        val state = readyState(Hoster.NO_HOSTER_LIST, "Okru:1080p", "Dood:720p")

        assertEquals("Dood:720p", HosterLoader.switchTargetName(state, state.videoList[1]))
    }

    @Test
    fun `switch target falls back to the holder name when the video has no title`() {
        val state = readyState(Hoster.NO_HOSTER_LIST, "   ")

        assertEquals(Hoster.NO_HOSTER_LIST, HosterLoader.switchTargetName(state, state.videoList.first()))
    }

    @Test
    fun `mpv recognition error is recognized as a whole hoster failure`() {
        assertTrue(HosterLoader.failsWholeHoster("Failed to recognize file format."))
        assertTrue(HosterLoader.failsWholeHoster("HTTP error 429"))
    }

    @Test
    fun `whole hoster failure keeps already ready qualities`() {
        val state = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p")),
            videoState = listOf(Video.State.READY, Video.State.QUEUE),
        )

        val updated = HosterLoader.withUntriedFailed(state)

        assertEquals(listOf(Video.State.READY, Video.State.ERROR), updated.videoState)
    }

    @Test
    fun `refreshing a hoster resets fresh qualities and keeps only the new failure`() {
        val previous = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p"), video("480p")),
            videoState = listOf(Video.State.ERROR, Video.State.ERROR, Video.State.QUEUE),
        )
        val refreshed = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p"), video("480p")),
            videoState = listOf(Video.State.QUEUE, Video.State.QUEUE, Video.State.QUEUE),
        )

        val merged = HosterLoader.mergeRefreshedState(previous, refreshed, failedTitle = "720p")

        assertEquals(
            listOf(Video.State.QUEUE, Video.State.ERROR, Video.State.QUEUE),
            merged.videoState,
        )
    }

    @Test
    fun `manual retry only revives the clicked quality and keeps other failures`() {
        val previous = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p"), video("480p")),
            videoState = listOf(Video.State.ERROR, Video.State.ERROR, Video.State.ERROR),
        )
        val refreshed = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p"), video("480p")),
            videoState = listOf(Video.State.QUEUE, Video.State.QUEUE, Video.State.QUEUE),
        )

        val merged = HosterLoader.mergeRefreshedState(
            previous,
            refreshed,
            failedTitle = "720p",
            markFailedError = false,
        )

        assertEquals(
            listOf(Video.State.ERROR, Video.State.QUEUE, Video.State.ERROR),
            merged.videoState,
        )
    }

    @Test
    fun `failover tries each quality once and ends instead of cycling`() {
        val refreshed = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p"), video("480p")),
            videoState = listOf(Video.State.QUEUE, Video.State.QUEUE, Video.State.QUEUE),
        )
        var state = refreshed
        val attempted = mutableSetOf<String>()

        for (failedTitle in listOf("1080p", "720p", "480p")) {
            val failedIndex = state.videoList.indexOfFirst { it.videoTitle == failedTitle }
            attempted += failedTitle.lowercase()
            state = state.getChangedAt(failedIndex, state.videoList[failedIndex], Video.State.ERROR)
            state = HosterLoader.mergeRefreshedState(
                previous = state,
                refreshed = refreshed,
                failedTitle = failedTitle,
            )
            val next = HosterLoader.selectNextInOrder(listOf(state)) { _, video ->
                video.videoTitle.lowercase() in attempted
            }
            if (failedTitle == "480p") {
                assertEquals(-1 to -1, next)
            } else {
                assertTrue(next != null && next.first == 0 && next.second > failedIndex)
            }
        }
    }

    @Test
    fun `refreshing a hoster uses fresh links and marks the failed one error`() {
        val old1080 = Video(videoUrl = "https://resolved.example/1080", videoTitle = "1080p", initialized = true)
        val old720 = Video(videoUrl = "https://resolved.example/720", videoTitle = "720p", initialized = true)
        val previous = HosterState.Ready(
            name = "Voe",
            videoList = listOf(old1080, old720),
            videoState = listOf(Video.State.READY, Video.State.READY),
        )
        val refreshed = HosterState.Ready(
            name = "Voe",
            videoList = listOf(
                video("1080p").copy(videoUrl = "https://fresh/1080"),
                video("720p").copy(videoUrl = "https://fresh/720"),
            ),
            videoState = listOf(Video.State.QUEUE, Video.State.QUEUE),
        )

        val merged = HosterLoader.mergeRefreshedState(previous, refreshed, failedTitle = "720p")

        assertEquals("https://fresh/1080", merged.videoList[0].videoUrl)
        assertEquals(Video.State.QUEUE, merged.videoState[0])
        assertEquals("https://fresh/720", merged.videoList[1].videoUrl)
        assertEquals(Video.State.ERROR, merged.videoState[1])
    }

    @Test
    fun `manual retry revives the clicked quality with its fresh link`() {
        val old720 = Video(videoUrl = "https://resolved.example/720", videoTitle = "720p", initialized = true)
        val previous = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), old720),
            videoState = listOf(Video.State.READY, Video.State.ERROR),
        )
        val refreshed = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p").copy(videoUrl = "https://fresh/720")),
            videoState = listOf(Video.State.QUEUE, Video.State.QUEUE),
        )

        val merged = HosterLoader.mergeRefreshedState(
            previous,
            refreshed,
            failedTitle = "720p",
            markFailedError = false,
        )

        assertEquals(Video.State.QUEUE, merged.videoState[0])
        assertEquals("https://fresh/720", merged.videoList[1].videoUrl)
        assertEquals(Video.State.QUEUE, merged.videoState[1])
    }

    @Test
    fun `placeholder and relative hoster urls are rejected before playback`() {
        assertNull(HosterLoader.normalizePlayableVideoUrl("/embed/novideo.mp4"))
        assertNull(HosterLoader.normalizePlayableVideoUrl("null"))
        assertNull(HosterLoader.normalizePlayableVideoUrl("   "))
        assertNull(HosterLoader.normalizePlayableVideoUrl("https://cdn.example/embed/novideo.mp4"))
        assertNull(HosterLoader.normalizePlayableVideoUrl("about:blank"))
        assertNull(HosterLoader.normalizePlayableVideoUrl("javascript:alert(1)"))
    }

    @Test
    fun `absolute hoster urls and local media schemes stay playable`() {
        assertEquals(
            "https://cdn.example/video.mp4",
            HosterLoader.normalizePlayableVideoUrl("https://cdn.example/video.mp4"),
        )
        assertEquals(
            "https://cdn.example/video.mp4",
            HosterLoader.normalizePlayableVideoUrl("//cdn.example/video.mp4"),
        )
        assertEquals(
            "http://127.0.0.1:8090/stream/1",
            HosterLoader.normalizePlayableVideoUrl("http://127.0.0.1:8090/stream/1"),
        )
        assertEquals(
            "content://media/external/video/1",
            HosterLoader.normalizePlayableVideoUrl("content://media/external/video/1"),
        )
        assertEquals(
            "magnet:?xt=urn:btih:abc",
            HosterLoader.normalizePlayableVideoUrl("magnet:?xt=urn:btih:abc"),
        )
    }
}
