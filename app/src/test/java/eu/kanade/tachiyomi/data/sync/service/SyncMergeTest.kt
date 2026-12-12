package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncMergeTest {

    @Test
    fun `new entries from both sides are kept`() {
        val local = backup(manga = listOf(manga("/local")))
        val remote = backup(manga = listOf(manga("/remote")))

        val merged = SyncMerge.merge(local, remote)

        assertEquals(
            setOf("/local", "/remote"),
            merged.backupManga.map { it.url }.toSet(),
        )
    }

    @Test
    fun `newest manga version wins and chapter progress is merged`() {
        val localChapter = chapter(url = "/chapter-1", read = true, lastPageRead = 5)
        val remoteChapter = chapter(url = "/chapter-1", bookmark = true, lastPageRead = 9)
        val local = backup(
            manga = listOf(manga("/entry", version = 5, chapters = listOf(localChapter))),
        )
        val remote = backup(
            manga = listOf(manga("/entry", version = 3, chapters = listOf(remoteChapter))),
        )

        val merged = SyncMerge.merge(local, remote).backupManga.single()

        assertEquals(5L, merged.version)
        assertEquals(1, merged.chapters.size)
        assertTrue(merged.chapters.single().read)
        assertTrue(merged.chapters.single().bookmark)
        assertEquals(9L, merged.chapters.single().lastPageRead)
    }

    @Test
    fun `chapter version beats progress merge`() {
        val local = backup(
            manga = listOf(
                manga(
                    "/entry",
                    chapters = listOf(chapter("/chapter", version = 4, read = true, lastPageRead = 20)),
                ),
            ),
        )
        val remote = backup(
            manga = listOf(
                manga(
                    "/entry",
                    chapters = listOf(chapter("/chapter", version = 7, read = false, lastPageRead = 0)),
                ),
            ),
        )

        val merged = SyncMerge.merge(local, remote).backupManga.single().chapters.single()

        assertEquals(7L, merged.version)
        assertFalse(merged.read)
        assertEquals(0L, merged.lastPageRead)
    }

    @Test
    fun `colliding category orders are renumbered and references remapped by name`() {
        val local = backup(
            manga = listOf(
                manga("/local", categories = listOf(0), novelCategories = listOf(0)),
            ),
            categories = listOf(category("Local only", 0)),
            novelCategories = listOf(category("Local novel", 0)),
        )
        val remote = backup(
            manga = listOf(
                manga("/remote", version = 2, categories = listOf(0), novelCategories = listOf(0)),
            ),
            categories = listOf(category("Remote only", 0)),
            novelCategories = listOf(category("Remote novel", 0)),
        )

        val merged = SyncMerge.merge(local, remote)

        assertEquals(
            listOf("Local only", "Remote only"),
            merged.backupCategories.sortedBy { it.order }.map { it.name },
        )
        assertEquals(
            listOf(0L, 1L),
            merged.backupCategories.sortedBy { it.order }.map { it.order },
        )

        val localEntry = merged.backupManga.single { it.url == "/local" }
        val remoteEntry = merged.backupManga.single { it.url == "/remote" }
        val localOnlyOrder = merged.backupCategories.single { it.name == "Local only" }.order
        val remoteOnlyOrder = merged.backupCategories.single { it.name == "Remote only" }.order
        assertEquals(listOf(localOnlyOrder), localEntry.categories)
        assertEquals(listOf(remoteOnlyOrder), remoteEntry.categories)

        assertEquals(
            listOf("Local novel", "Remote novel"),
            merged.backupNovelCategories.sortedBy { it.order }.map { it.name },
        )
        val localNovelOrder = merged.backupNovelCategories.single { it.name == "Local novel" }.order
        val remoteNovelOrder = merged.backupNovelCategories.single { it.name == "Remote novel" }.order
        assertEquals(listOf(localNovelOrder), localEntry.novelCategories)
        assertEquals(listOf(remoteNovelOrder), remoteEntry.novelCategories)
    }

    @Test
    fun `anime and episodes are merged without touching manga`() {
        val local = backup(
            anime = listOf(
                BackupAnime(
                    source = 2,
                    url = "/anime",
                    title = "Anime",
                    version = 2,
                    episodes = listOf(BackupEpisode(url = "/ep", name = "1", seen = true, lastSecondSeen = 30)),
                ),
            ),
        )
        val remote = backup(
            anime = listOf(
                BackupAnime(
                    source = 2,
                    url = "/anime",
                    title = "Anime",
                    version = 1,
                    episodes = listOf(BackupEpisode(url = "/ep", name = "1", bookmark = true)),
                ),
            ),
        )

        val merged = SyncMerge.merge(local, remote)

        assertTrue(merged.backupManga.isEmpty())
        val episode = merged.backupAnime.single().episodes.single()
        assertTrue(episode.seen)
        assertTrue(episode.bookmark)
        assertEquals(30L, episode.lastSecondSeen)
    }

    @Test
    fun `preferences and sources are unioned with local priority`() {
        val local = backup(
            preferences = listOf(preference("same", "local"), preference("local", "1")),
            sources = listOf(BackupSource(name = "Local name", sourceId = 1)),
        )
        val remote = backup(
            preferences = listOf(preference("same", "remote"), preference("remote", "2")),
            sources = listOf(
                BackupSource(name = "Remote name", sourceId = 1),
                BackupSource(name = "Remote only", sourceId = 2),
            ),
        )

        val merged = SyncMerge.merge(local, remote)

        assertEquals(
            "local",
            (merged.backupPreferences.single { it.key == "same" }.value as StringPreferenceValue).value,
        )
        assertEquals(
            setOf("same", "local", "remote"),
            merged.backupPreferences.map { it.key }.toSet(),
        )
        assertEquals(2, merged.backupSources.size)
        assertEquals("Local name", merged.backupSources.single { it.sourceId == 1L }.name)
        assertEquals("Remote only", merged.backupSources.single { it.sourceId == 2L }.name)
    }

    @Test
    fun `unchanged data has no changes and category order is ignored`() {
        val local = backup(
            manga = listOf(manga("/entry", categories = listOf(0))),
            categories = listOf(category("Reading", 0)),
        )
        val reordered = backup(
            manga = listOf(manga("/entry", categories = listOf(5))),
            categories = listOf(category("Reading", 5)),
        )

        assertFalse(SyncMerge.hasChanges(local, reordered))
        assertTrue(SyncMerge.hasChanges(local, backup(manga = listOf(manga("/entry"), manga("/new")))))
    }

    private fun backup(
        manga: List<BackupManga> = emptyList(),
        anime: List<BackupAnime> = emptyList(),
        categories: List<BackupCategory> = emptyList(),
        novelCategories: List<BackupCategory> = emptyList(),
        preferences: List<BackupPreference> = emptyList(),
        sources: List<BackupSource> = emptyList(),
    ) = Backup(
        backupManga = manga,
        backupAnime = anime,
        backupCategories = categories,
        backupNovelCategories = novelCategories,
        backupPreferences = preferences,
        backupSources = sources,
        isLegacy = false,
    )

    private fun manga(
        url: String,
        version: Long = 0,
        categories: List<Long> = emptyList(),
        novelCategories: List<Long> = emptyList(),
        chapters: List<BackupChapter> = emptyList(),
    ) = BackupManga(
        source = 1,
        url = url,
        title = url,
        version = version,
        categories = categories,
        novelCategories = novelCategories,
        chapters = chapters,
    )

    private fun chapter(
        url: String,
        version: Long = 0,
        read: Boolean = false,
        bookmark: Boolean = false,
        lastPageRead: Long = 0,
    ) = BackupChapter(
        url = url,
        name = url,
        version = version,
        read = read,
        bookmark = bookmark,
        lastPageRead = lastPageRead,
    )

    private fun category(name: String, order: Long) = BackupCategory(
        name = name,
        order = order,
        id = order,
    )

    private fun preference(key: String, value: String) = BackupPreference(
        key = key,
        value = StringPreferenceValue(value),
    )
}
