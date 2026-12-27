package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `untried failed keeps already ready qualities`() {
        val state = HosterState.Ready(
            name = "Voe",
            videoList = listOf(video("1080p"), video("720p")),
            videoState = listOf(Video.State.READY, Video.State.QUEUE),
        )

        val updated = HosterLoader.withUntriedFailed(state)

        assertEquals(listOf(Video.State.READY, Video.State.ERROR), updated.videoState)
    }

    @Test
    fun `refreshing a hoster preserves resolved qualities and marks the failed one error`() {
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

        assertEquals(old1080, merged.videoList[0])
        assertEquals(Video.State.READY, merged.videoState[0])
        assertEquals("https://fresh/720", merged.videoList[1].videoUrl)
        assertEquals(Video.State.ERROR, merged.videoState[1])
    }

    @Test
    fun `manual retry keeps the refreshed link for the clicked quality`() {
        val old1080 = Video(videoUrl = "https://resolved.example/1080", videoTitle = "1080p", initialized = true)
        val previous = HosterState.Ready(
            name = "Voe",
            videoList = listOf(old1080, video("720p")),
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

        assertEquals(old1080, merged.videoList[0])
        assertEquals(Video.State.READY, merged.videoState[0])
        assertEquals("https://fresh/720", merged.videoList[1].videoUrl)
        assertEquals(Video.State.QUEUE, merged.videoState[1])
    }
}
