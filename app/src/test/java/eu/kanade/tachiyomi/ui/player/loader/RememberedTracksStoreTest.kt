package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.tachiyomi.ui.player.utils.RememberedTrack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RememberedTracksStoreTest {

    @TempDir
    lateinit var directory: File

    private fun store() = RememberedTracksStore(File(directory, "remembered_tracks.json"))

    @Test
    fun `tracks survive a new store instance`() {
        val subtitle = RememberedTrack(name = "Spanish", language = "es")
        val audio = RememberedTrack(name = "Japanese", language = "ja")

        store().update(7L) { it.copy(subtitle = subtitle, audio = audio) }

        val restored = store().get(7L)
        assertEquals(subtitle, restored.subtitle)
        assertEquals(audio, restored.audio)
    }

    @Test
    fun `a source without choices returns empty tracks`() {
        val tracks = store().get(99L)

        assertNull(tracks.subtitle)
        assertNull(tracks.audio)
    }

    @Test
    fun `turning subtitles off is persisted`() {
        store().update(1L) { it.copy(subtitle = RememberedTrack.OFF) }

        assertEquals(RememberedTrack.OFF, store().get(1L).subtitle)
    }

    @Test
    fun `a corrupt file reads as empty and does not crash`() {
        File(directory, "remembered_tracks.json").writeText("{not json")

        assertNull(store().get(1L).subtitle)
    }
}
