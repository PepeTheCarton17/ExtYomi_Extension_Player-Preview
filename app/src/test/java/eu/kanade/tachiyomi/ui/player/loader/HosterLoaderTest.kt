package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import org.junit.jupiter.api.Assertions.assertEquals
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
}
