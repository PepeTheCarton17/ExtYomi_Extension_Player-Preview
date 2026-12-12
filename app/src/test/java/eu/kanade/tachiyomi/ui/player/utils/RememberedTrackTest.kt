package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.ui.player.PlayerViewModel.VideoTrack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RememberedTrackTest {

    private fun track(id: Int, name: String, language: String? = null) = VideoTrack(id, name, language)

    @Test
    fun `an exact name wins`() {
        val remembered = RememberedTrack(name = "Spanish", language = "es")
        val tracks = listOf(track(1, "English", "en"), track(2, "Spanish", "es"))

        assertEquals(2, remembered.findIn(tracks)?.id)
    }

    @Test
    fun `numbering in track names is ignored`() {
        val remembered = RememberedTrack(name = "Spanish (Track 37 (SPA))", language = "es")
        val tracks = listOf(track(1, "Spanish (Track 12 (SPA))", "es"))

        assertEquals(1, remembered.findIn(tracks)?.id)
    }

    @Test
    fun `a track in another language never matches`() {
        val remembered = RememberedTrack(name = "Spanish", language = "es")
        val tracks = listOf(track(1, "Spanish", "en"))

        assertNull(remembered.findIn(tracks))
    }

    @Test
    fun `a missing language can still match by name`() {
        val remembered = RememberedTrack(name = "Spanish", language = null)
        val tracks = listOf(track(1, "Spanish", null))

        assertEquals(1, remembered.findIn(tracks)?.id)
    }

    @Test
    fun `an off subtitle choice is not restored`() {
        val tracks = listOf(track(1, "Spanish", "es"))

        assertNull(RememberedTrack.OFF.findIn(tracks))
    }

    @Test
    fun `of keeps the name and a normalised language`() {
        val remembered = RememberedTrack.of(track(1, "Spanish (Track 37)", "spa"))

        assertEquals("Spanish (Track 37)", remembered.name)
        assertEquals("es", remembered.language)
    }
}
