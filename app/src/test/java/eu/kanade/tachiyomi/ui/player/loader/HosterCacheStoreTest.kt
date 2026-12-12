package eu.kanade.tachiyomi.ui.player.loader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class HosterCacheStoreTest {

    @TempDir
    lateinit var directory: File

    private fun store() = HosterCacheStore(File(directory, "hoster_cache.json"))

    @Test
    fun `snapshot survives a round trip`() {
        val snapshot = HosterCacheSnapshot(
            hosters = listOf(HosterCacheSnapshot.Entry("1|episode", "[\"Voe\"]", 10L)),
            videos = listOf(HosterCacheSnapshot.Entry("1|hoster|episode", "[]", 20L)),
        )

        store().write(snapshot)

        assertEquals(snapshot, store().read())
    }

    @Test
    fun `an empty snapshot removes the file`() {
        val store = store()
        store.write(HosterCacheSnapshot(hosters = listOf(HosterCacheSnapshot.Entry("1|episode", "[]", 1L))))
        assertTrue(File(directory, "hoster_cache.json").exists())

        store.write(HosterCacheSnapshot())

        assertFalse(File(directory, "hoster_cache.json").exists())
    }

    @Test
    fun `a missing file reads as empty`() {
        assertNull(store().read())
    }

    @Test
    fun `a corrupt file reads as empty and does not crash`() {
        val file = File(directory, "hoster_cache.json")
        file.writeText("{not json")

        assertNull(HosterCacheStore(file).read())
    }

    @Test
    fun `a second write replaces the previous snapshot`() {
        val store = store()
        store.write(HosterCacheSnapshot(hosters = listOf(HosterCacheSnapshot.Entry("old", "[]", 1L))))
        store.write(HosterCacheSnapshot(hosters = listOf(HosterCacheSnapshot.Entry("new", "[]", 2L))))

        val read = store.read()
        assertNotNull(read)
        assertEquals(listOf("new"), read!!.hosters.map { it.key })
    }
}
