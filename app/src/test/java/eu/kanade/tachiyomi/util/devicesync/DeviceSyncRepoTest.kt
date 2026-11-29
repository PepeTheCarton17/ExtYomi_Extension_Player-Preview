package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import mihon.domain.extensionrepo.anime.repository.AnimeExtensionRepoRepository
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import mihon.domain.extensionrepo.model.ExtensionRepo
import mihon.domain.extensionrepo.service.ExtensionRepoService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.Preference
import java.io.File

/** Repos are diffed per section with two events per edit, never by comparing the whole section. */
class DeviceSyncRepoTest {

    @TempDir
    lateinit var filesDir: File

    private fun store(): DeviceSyncStore {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns filesDir
        return DeviceSyncStore(context)
    }

    private suspend fun DeviceSyncStore.ackRepos(kind: String, editedAt: Long, urls: Set<String>) {
        val markers = loadRepoMarkers().toMutableMap()
        val marker = markers[kind] ?: DeviceSyncRepoMarker()
        markers[kind] = marker.copy(
            lastSyncedAt = editedAt,
            syncedUrls = urls,
            pendingOpIds = emptyList(),
            pendingEditedAt = 0L,
        )
        saveRepoMarkers(markers)
    }

    private suspend fun DeviceSyncStore.pendingRepos(
        kind: String,
        opIds: List<String>,
        editedAt: Long,
    ) {
        val markers = loadRepoMarkers().toMutableMap()
        val marker = markers[kind] ?: DeviceSyncRepoMarker()
        markers[kind] = marker.copy(
            lastEditedAt = editedAt,
            pendingOpIds = opIds,
            pendingEditedAt = editedAt,
        )
        saveRepoMarkers(markers)
    }

    private fun repo(url: String) = ExtensionRepo(
        baseUrl = url,
        name = url,
        shortName = null,
        website = url,
        signingKeyFingerprint = "fingerprint-$url",
    )

    private fun novelPreference(backing: MutableSet<String>): Preference<Set<String>> {
        val pref = mockk<Preference<Set<String>>>(relaxed = true)
        every { pref.get() } answers { backing.toSet() }
        every { pref.set(any()) } answers {
            backing.clear()
            backing.addAll(firstArg())
        }
        return pref
    }

    private fun sourcePreferences(pref: Preference<Set<String>>): SourcePreferences {
        val preferences = mockk<SourcePreferences>(relaxed = true)
        every { preferences.novelExtensionRepos() } returns pref
        return preferences
    }

    private fun collector(
        store: DeviceSyncStore = store(),
        anime: List<String> = emptyList(),
        manga: List<String> = emptyList(),
        novel: Set<String> = emptySet(),
    ): DeviceSyncRepoCollector {
        val animeRepo = mockk<AnimeExtensionRepoRepository>(relaxed = true)
        val mangaRepo = mockk<MangaExtensionRepoRepository>(relaxed = true)
        val preferences = mockk<SourcePreferences>(relaxed = true)
        val novelPref = mockk<Preference<Set<String>>>(relaxed = true)
        coEvery { animeRepo.getAll() } returns anime.map(::repo)
        coEvery { mangaRepo.getAll() } returns manga.map(::repo)
        every { preferences.novelExtensionRepos() } returns novelPref
        every { novelPref.get() } returns novel
        return DeviceSyncRepoCollector(store, animeRepo, mangaRepo, preferences)
    }

    private fun applier(
        store: DeviceSyncStore,
        novelPref: Preference<Set<String>>,
        animeRepo: AnimeExtensionRepoRepository = mockk(relaxed = true),
        mangaRepo: MangaExtensionRepoRepository = mockk(relaxed = true),
        repoService: ExtensionRepoService = mockk(relaxed = true),
    ): DeviceSyncSnapshotApplier = DeviceSyncSnapshotApplier(
        store = store,
        animeRepository = mockk(relaxed = true),
        mangaRepository = mockk(relaxed = true),
        episodeRepository = mockk(relaxed = true),
        chapterRepository = mockk(relaxed = true),
        animeHistoryRepository = mockk(relaxed = true),
        mangaHistoryRepository = mockk(relaxed = true),
        animeCategoryRepository = mockk(relaxed = true),
        mangaCategoryRepository = mockk(relaxed = true),
        novelCategoryRepository = mockk(relaxed = true),
        libraryPreferences = mockk(relaxed = true),
        animeRepoRepository = animeRepo,
        mangaRepoRepository = mangaRepo,
        sourcePreferences = sourcePreferences(novelPref),
        repoService = repoService,
    )

    @Test
    fun `first run with existing repos emits add and remove for each changed section only`() = runTest {
        val store = store()
        val collector = collector(
            store = store,
            anime = listOf("https://anime.example/repo"),
            novel = setOf("https://novel.example/repo/"),
        )

        val changes = collector.changes(now = 1_000L, author = "phone")

        assertEquals(listOf(REPO_KIND_ANIME, REPO_KIND_NOVEL), changes.map { it.kind })
        changes.forEach { change ->
            assertEquals(REPO_OP_ADD, change.add.op)
            assertEquals(REPO_OP_REMOVE, change.remove.op)
            assertEquals(1_000L, change.add.lastEditedAt)
            assertEquals(1_000L, change.remove.lastEditedAt)
            assertTrue(change.remove.urls.isEmpty())
        }
        assertEquals(listOf("https://anime.example/repo"), changes[0].add.urls)
        assertEquals(listOf("https://novel.example/repo"), changes[1].add.urls)

        // The engine stores opIds after enqueueing; without ACKs the same edit must not repeat.
        changes.forEach { change ->
            store.pendingRepos(
                change.kind,
                listOf("add-${change.kind}", "remove-${change.kind}"),
                1_000L,
            )
        }
        assertTrue(collector.changes(now = 2_000L, author = "phone").isEmpty())
    }

    @Test
    fun `a deletion produces an empty add and a remove carrying the url`() = runTest {
        val store = store()
        val mutableNovel = mutableSetOf<String>()
        val animeRepo = mockk<AnimeExtensionRepoRepository>(relaxed = true)
        val mangaRepo = mockk<MangaExtensionRepoRepository>(relaxed = true)
        val preferences = sourcePreferences(novelPreference(mutableNovel))
        coEvery { animeRepo.getAll() } returns emptyList()
        coEvery { mangaRepo.getAll() } returns emptyList()
        val changing = DeviceSyncRepoCollector(store, animeRepo, mangaRepo, preferences)

        mutableNovel += "https://novel.example/repo"
        val created = changing.changes(now = 3_000L, author = "phone")
        assertEquals(1, created.size)
        assertEquals(listOf("https://novel.example/repo"), created.single().add.urls)
        assertTrue(created.single().remove.urls.isEmpty())

        store.ackRepos(
            REPO_KIND_NOVEL,
            3_000L,
            setOf("https://novel.example/repo"),
        )
        mutableNovel.clear()
        val deleted = changing.changes(now = 4_000L, author = "phone")
        assertEquals(1, deleted.size)
        assertTrue(deleted.single().add.urls.isEmpty())
        assertEquals(listOf("https://novel.example/repo"), deleted.single().remove.urls)
    }

    @Test
    fun `an edit made while the first events await ACK still emits two events`() = runTest {
        val store = store()
        val mutableNovel = mutableSetOf<String>()
        val changing = DeviceSyncRepoCollector(
            store,
            mockk(relaxed = true),
            mockk(relaxed = true),
            sourcePreferences(novelPreference(mutableNovel)),
        )
        val url = "https://novel.example/repo"
        mutableNovel += url
        val first = changing.changes(now = 1_000L, author = "phone")
        assertEquals(1, first.size)
        store.pendingRepos(REPO_KIND_NOVEL, listOf("add-1", "remove-1"), 1_000L)
        assertTrue(changing.changes(now = 1_100L, author = "phone").isEmpty())

        mutableNovel.clear()
        val second = changing.changes(now = 2_000L, author = "phone")
        assertEquals(1, second.size)
        assertEquals(REPO_OP_REMOVE, second.single().remove.op)
        assertEquals(listOf(url), second.single().remove.urls)
        assertTrue(second.single().add.urls.isEmpty())
        assertTrue(second.single().add.lastEditedAt > 1_000L)
    }

    @Test
    fun `last synced watermark advances only after both events leave the outbox`() = runTest {
        val store = store()
        val url = "https://novel.example/repo"
        val addId = "add-op"
        val removeId = "remove-op"
        val editedAt = 5_000L
        listOf(REPO_OP_ADD to addId, REPO_OP_REMOVE to removeId).forEach { (op, opId) ->
            store.enqueue(
                DeviceSyncEvent(
                    opId = opId,
                    author = "phone",
                    repoDelta = DeviceSyncRepoDelta(
                        op = op,
                        kind = REPO_KIND_NOVEL,
                        urls = listOf(url),
                        lastEditedAt = editedAt,
                        author = "phone",
                    ),
                ),
            )
        }
        store.pendingRepos(REPO_KIND_NOVEL, listOf(addId, removeId), editedAt)

        store.confirmRepoDeltas()
        assertEquals(0L, store.loadRepoMarkers()[REPO_KIND_NOVEL]!!.lastSyncedAt)

        File(filesDir, "device-sync/outbox/$addId.json").delete()
        store.confirmRepoDeltas()
        assertEquals(0L, store.loadRepoMarkers()[REPO_KIND_NOVEL]!!.lastSyncedAt)

        File(filesDir, "device-sync/outbox/$removeId.json").delete()
        store.confirmRepoDeltas()
        val confirmed = store.loadRepoMarkers()[REPO_KIND_NOVEL]!!
        assertEquals(editedAt, confirmed.lastSyncedAt)
        assertTrue(confirmed.pendingOpIds.isEmpty())
        assertEquals(0L, confirmed.pendingEditedAt)
    }

    @Test
    fun `an old remote removal does not undo a pending local edit`() = runTest {
        val store = store()
        val url = "https://novel.example/repo"
        val mutableNovel = mutableSetOf(url)
        val novelPref = novelPreference(mutableNovel)
        store.pendingRepos(REPO_KIND_NOVEL, listOf("add-1", "remove-1"), 2_000L)
        val markers = store.loadRepoMarkers().toMutableMap()
        markers[REPO_KIND_NOVEL] = markers[REPO_KIND_NOVEL]!!.copy(
            lastSyncedAt = 1_000L,
            syncedUrls = mutableNovel.toSet(),
        )
        store.saveRepoMarkers(markers)

        val applied = applier(store, novelPref).applyRepoDelta(
            DeviceSyncRepoDelta(
                op = REPO_OP_REMOVE,
                kind = REPO_KIND_NOVEL,
                urls = listOf(url),
                lastEditedAt = 1_500L,
                author = "peer",
            ),
            eventAuthor = "peer",
        )

        assertTrue(applied)
        assertEquals(setOf(url), mutableNovel)
        // A remote apply is never an ACK of the local generation.
        assertEquals(1_000L, store.loadRepoMarkers()[REPO_KIND_NOVEL]!!.lastSyncedAt)
    }

    @Test
    fun `a failing repo metadata fetch does not block the novel url or its ack`() = runTest {
        val store = store()
        val url = "https://novel.example/repo"
        val mutableNovel = mutableSetOf<String>()
        val novelPref = novelPreference(mutableNovel)
        val mangaRepo = mockk<MangaExtensionRepoRepository>(relaxed = true)
        val repoService = mockk<ExtensionRepoService>(relaxed = true)
        coEvery { repoService.fetchRepoDetails(url) } returnsMany listOf<ExtensionRepo?>(null, repo(url))
        val app = applier(store, novelPref, mangaRepo = mangaRepo, repoService = repoService)
        val delta = DeviceSyncRepoDelta(
            op = REPO_OP_ADD,
            kind = REPO_KIND_NOVEL,
            urls = listOf(url),
            lastEditedAt = 3_000L,
            author = "peer",
        )

        // WSA cannot validate repo.json's certificate. The URL is the synced state, so the event
        // must be applied and ACKed even though its fingerprint mirror is still unavailable.
        assertTrue(app.applyRepoDelta(delta, "peer"))
        assertEquals(setOf(url), mutableNovel)
        coVerify(exactly = 0) { mangaRepo.upsertRepo(any()) }

        // Metadata is retried off the inbox path and only enriches the stored repo.
        assertEquals(1, app.refreshRepoDetails())
        coVerify(exactly = 1) { mangaRepo.upsertRepo(any()) }
    }

    @Test
    fun `a failing repo metadata fetch still applies an anime add so the event can be acked`() = runTest {
        val store = store()
        val url = "https://anime.example/repo"
        val animeRepo = mockk<AnimeExtensionRepoRepository>(relaxed = true)
        val repoService = mockk<ExtensionRepoService>(relaxed = true)
        coEvery { repoService.fetchRepoDetails(url) } returnsMany listOf<ExtensionRepo?>(null, repo(url))
        val shim = repo(url).copy(signingKeyFingerprint = "")
        coEvery { animeRepo.getAll() } returnsMany listOf(emptyList<ExtensionRepo>(), listOf(shim))
        val app = applier(
            store,
            novelPreference(mutableSetOf()),
            animeRepo = animeRepo,
            repoService = repoService,
        )
        val delta = DeviceSyncRepoDelta(
            op = REPO_OP_ADD,
            kind = REPO_KIND_ANIME,
            urls = listOf(url),
            lastEditedAt = 4_000L,
            author = "peer",
        )

        assertTrue(app.applyRepoDelta(delta, "peer"))
        coVerify(exactly = 1) {
            animeRepo.upsertRepo(match<ExtensionRepo> { it.signingKeyFingerprint.isBlank() })
        }

        // The next metadata retry replaces the shim with the real name and fingerprint.
        assertEquals(1, app.refreshRepoDetails())
        coVerify(exactly = 1) {
            animeRepo.upsertRepo(match<ExtensionRepo> { it.signingKeyFingerprint == "fingerprint-$url" })
        }
    }

    @Test
    fun `novel fingerprint mirror is not counted as a manga repo`() = runTest {
        val novelUrl = "https://novel.example/repo"
        val mangaUrl = "https://manga.example/repo"
        val animeRepo = mockk<AnimeExtensionRepoRepository>(relaxed = true)
        val mangaRepo = mockk<MangaExtensionRepoRepository>(relaxed = true)
        val preferences = sourcePreferences(novelPreference(mutableSetOf(novelUrl)))
        coEvery { animeRepo.getAll() } returns emptyList()
        coEvery { mangaRepo.getAll() } returns listOf(repo(novelUrl), repo(mangaUrl))

        val current = DeviceSyncRepoReader.current(animeRepo, mangaRepo, preferences)

        assertEquals(setOf(mangaUrl), current[REPO_KIND_MANGA])
        assertEquals(setOf(novelUrl), current[REPO_KIND_NOVEL])
    }

    @Test
    fun `repo delta survives event json round trip and legacy events still decode`() {
        val event = DeviceSyncEvent(
            opId = "op-1",
            author = "phone",
            createdAt = 10L,
            repoDelta = DeviceSyncRepoDelta(
                op = REPO_OP_ADD,
                kind = REPO_KIND_MANGA,
                urls = listOf("https://manga.example/repo"),
                lastEditedAt = 9L,
                author = "phone",
            ),
        )
        assertEquals(event, event.toJson().toDeviceSyncEvent())

        val legacy = """{"opId":"old","author":"phone"}""".toDeviceSyncEvent()
        assertEquals(null, legacy.repoDelta)
    }
}
