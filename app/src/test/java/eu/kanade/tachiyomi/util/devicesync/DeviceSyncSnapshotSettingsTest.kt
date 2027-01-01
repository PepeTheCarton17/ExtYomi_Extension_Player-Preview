package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.category.anime.repository.AnimeCategoryRepository
import tachiyomi.domain.category.manga.repository.MangaCategoryRepository
import tachiyomi.domain.category.novel.repository.NovelCategoryRepository
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.history.anime.repository.AnimeHistoryRepository
import tachiyomi.domain.history.manga.repository.MangaHistoryRepository
import tachiyomi.domain.items.chapter.repository.ChapterRepository
import tachiyomi.domain.items.episode.repository.EpisodeRepository
import tachiyomi.domain.library.service.LibraryPreferences
import java.io.File

class DeviceSyncSnapshotSettingsTest {

    @TempDir
    lateinit var filesDir: File

    private fun context(): Context {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns filesDir
        return context
    }

    @Test
    fun `baseline snapshot includes current syncable settings filters`() = runTest {
        val store = DeviceSyncStore(context())
        var seenIncludeDeviceSettings = false
        val expected = DeviceSyncFilter(
            key = "setting:library_sorting_mode",
            value = deviceSyncJson.encodeToString(DeviceSyncSettingValue("s", "ALPHABETICAL")),
            updatedAt = 1L,
        )
        val builder = DeviceSyncSnapshotBuilder(
            store = store,
            deviceId = "phone",
            animeRepository = mockk<AnimeRepository>(relaxed = true),
            mangaRepository = mockk<MangaRepository>(relaxed = true),
            episodeRepository = mockk<EpisodeRepository>(relaxed = true),
            chapterRepository = mockk<ChapterRepository>(relaxed = true),
            animeHistoryRepository = mockk<AnimeHistoryRepository>(relaxed = true),
            mangaHistoryRepository = mockk<MangaHistoryRepository>(relaxed = true),
            animeCategoryRepository = mockk<AnimeCategoryRepository>(relaxed = true),
            mangaCategoryRepository = mockk<MangaCategoryRepository>(relaxed = true),
            novelCategoryRepository = mockk<NovelCategoryRepository>(relaxed = true),
            libraryPreferences = mockk<LibraryPreferences>(relaxed = true),
            includeDeviceSettings = true,
            settingsSnapshot = { includeDeviceSettings, now ->
                seenIncludeDeviceSettings = includeDeviceSettings
                listOf(expected.copy(updatedAt = now))
            },
        )

        val snapshot = builder.build()

        assertTrue(seenIncludeDeviceSettings)
        assertEquals(listOf(expected.copy(updatedAt = snapshot.generatedAt)), snapshot.filters)
    }
}
