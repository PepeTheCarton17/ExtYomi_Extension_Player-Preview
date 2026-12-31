package eu.kanade.tachiyomi.data.download.anime

import android.content.Context
import eu.kanade.tachiyomi.util.lang.Hash
import eu.kanade.tachiyomi.util.storage.DiskUtil
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.storage.service.StorageManager

/**
 * The episode folder name hashes the episode URL when the setting is on, and the old names (without
 * a hash or with the opposite setting) stay discoverable so already downloaded episodes are found.
 */
class AnimeDownloadProviderHashTest {

    private fun provider(includeHash: Boolean): AnimeDownloadProvider {
        val pref = InMemoryBooleanPreference(includeHash)
        val preferences = mockk<DownloadPreferences> {
            every { includeHashInDownloadFilenames() } returns pref
        }
        return AnimeDownloadProvider(
            context = mockk<Context>(relaxed = true),
            storageManager = mockk<StorageManager>(relaxed = true),
            downloadPreferences = preferences,
        )
    }

    private class InMemoryBooleanPreference(private var value: Boolean) : Preference<Boolean> {
        override fun key() = "pref_download_filename_hash_key"
        override fun get() = value
        override fun set(value: Boolean) {
            this.value = value
        }
        override fun isSet() = true
        override fun delete() = Unit
        override fun defaultValue() = true
        override fun changes(): Flow<Boolean> = flowOf(value)
        override fun stateIn(scope: CoroutineScope): StateFlow<Boolean> = MutableStateFlow(value)
    }

    @Test
    fun `includes the URL hash when enabled`() {
        val provider = provider(includeHash = true)
        val url = "https://example.org/anime/episode-1"
        val hash = Hash.md5(url).take(6)

        val name = provider.getEpisodeDirName("Episode 1", null, url)

        assertTrue(name.endsWith("_$hash"), name)
        assertEquals(DiskUtil.buildValidFilename("Episode 1") + "_$hash", name)
    }

    @Test
    fun `leaves the hash out when disabled`() {
        val provider = provider(includeHash = false)
        val url = "https://example.org/anime/episode-1"

        val name = provider.getEpisodeDirName("Episode 1", null, url)

        assertEquals(DiskUtil.buildValidFilename("Episode 1"), name)
        assertFalse(name.contains(Hash.md5(url).take(6)))
    }

    @Test
    fun `same episode title on different URLs gets different folders`() {
        val provider = provider(includeHash = true)

        val first = provider.getEpisodeDirName("Episode 1", null, "https://one.example/1")
        val second = provider.getEpisodeDirName("Episode 1", null, "https://two.example/1")

        assertFalse(first == second, "$first == $second")
    }

    @Test
    fun `valid names include the legacy folder without hash and the opposite setting`() {
        val url = "https://example.org/anime/episode-1"
        val legacyName = DiskUtil.buildValidFilename("Sub_Episode 1")

        val whenHashOn = provider(includeHash = true).getValidEpisodeDirNames("Episode 1", "Sub", url)
        val whenHashOff = provider(includeHash = false).getValidEpisodeDirNames("Episode 1", "Sub", url)

        assertTrue(legacyName in whenHashOn, whenHashOn.toString())
        assertTrue(whenHashOn.any { it.endsWith("_${Hash.md5(url).take(6)}") }, whenHashOn.toString())
        assertTrue(whenHashOff.any { it.endsWith("_${Hash.md5(url).take(6)}") }, whenHashOff.toString())
        assertEquals(whenHashOn.toSet(), whenHashOff.toSet())
    }

    @Test
    fun `blank episode name falls back to Episode`() {
        val provider = provider(includeHash = true)
        val name = provider.getEpisodeDirName("   ", null, "https://example.org/1")

        assertTrue(name.startsWith("Episode_"), name)
    }
}
