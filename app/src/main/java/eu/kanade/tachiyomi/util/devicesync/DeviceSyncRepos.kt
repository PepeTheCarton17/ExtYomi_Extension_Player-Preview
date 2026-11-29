package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.domain.source.service.SourcePreferences
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mihon.domain.extensionrepo.anime.repository.AnimeExtensionRepoRepository
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal const val REPO_KIND_ANIME = "anime"
internal const val REPO_KIND_MANGA = "manga"
internal const val REPO_KIND_NOVEL = "novel"
internal const val REPO_OP_ADD = "ADD"
internal const val REPO_OP_REMOVE = "REMOVE"

/**
 * `recordLocalChanges()` and `drainInbox()` run on separate jobs. Repo markers are a shared
 * watermark, so every read-modify-write of them goes through this lock.
 */
internal object DeviceSyncRepoLock {
    val mutex = Mutex()
}

/** Same normalization the repo screens use, so a pasted index URL and its base are one URL. */
internal fun normalizeRepoUrl(url: String): String = url.trim()
    .trimEnd('/')
    .removeSuffix("/index.min.json")
    .removeSuffix("/index.json")
    .removeSuffix("/index.pb")
    .trimEnd('/')

/** The two events of one local edit. Both travel even when one of the URL lists is empty. */
internal data class DeviceSyncRepoChange(
    val kind: String,
    val add: DeviceSyncRepoDelta,
    val remove: DeviceSyncRepoDelta,
)

internal fun buildRepoChange(
    kind: String,
    added: Set<String>,
    removed: Set<String>,
    editedAt: Long,
    author: String,
): DeviceSyncRepoChange = DeviceSyncRepoChange(
    kind = kind,
    add = DeviceSyncRepoDelta(
        op = REPO_OP_ADD,
        kind = kind,
        urls = added.sorted(),
        lastEditedAt = editedAt,
        author = author,
    ),
    remove = DeviceSyncRepoDelta(
        op = REPO_OP_REMOVE,
        kind = kind,
        urls = removed.sorted(),
        lastEditedAt = editedAt,
        author = author,
    ),
)

/** Reads the three authoritative repo lists. Anime/manga live in SQL, novels in a StringSet. */
internal object DeviceSyncRepoReader {
    suspend fun current(
        animeRepoRepository: AnimeExtensionRepoRepository = Injekt.get(),
        mangaRepoRepository: MangaExtensionRepoRepository = Injekt.get(),
        sourcePreferences: SourcePreferences = Injekt.get(),
    ): Map<String, Set<String>> {
        val anime = runCatching { animeRepoRepository.getAll() }
            .getOrDefault(emptyList())
            .map { normalizeRepoUrl(it.baseUrl) }
            .filter { it.isNotBlank() }
            .toSet()
        val novel = runCatching { sourcePreferences.novelExtensionRepos().get() }
            .getOrDefault(emptySet())
            .map(::normalizeRepoUrl)
            .filter { it.isNotBlank() }
            .toSet()
        val manga = runCatching { mangaRepoRepository.getAll() }
            .getOrDefault(emptyList())
            .map { normalizeRepoUrl(it.baseUrl) }
            .filter { it.isNotBlank() }
            // Adding a novel repo also mirrors its fingerprint into the manga table. That mirror
            // belongs to the novel section; counting it here would send four events for one edit.
            .minus(novel)
            .toSet()
        return mapOf(
            REPO_KIND_ANIME to anime,
            REPO_KIND_MANGA to manga,
            REPO_KIND_NOVEL to novel,
        )
    }
}

/**
 * Keeps per-section "last edited"/"last synced" markers and compares each section's real URLs with
 * the state already queued or applied. A changed section produces exactly two events (ADD and
 * REMOVE); the others only read their markers and emit nothing. Timestamps decide conflicts, but an
 * edit made between emission and ACK is never hidden by the ACK.
 */
internal class DeviceSyncRepoCollector(
    private val store: DeviceSyncStore,
    private val animeRepoRepository: AnimeExtensionRepoRepository = Injekt.get(),
    private val mangaRepoRepository: MangaExtensionRepoRepository = Injekt.get(),
    private val sourcePreferences: SourcePreferences = Injekt.get(),
) {
    suspend fun changes(now: Long, author: String): List<DeviceSyncRepoChange> =
        DeviceSyncRepoLock.mutex.withLock {
            val current = DeviceSyncRepoReader.current(
                animeRepoRepository,
                mangaRepoRepository,
                sourcePreferences,
            )
            val markers = store.loadRepoMarkers().toMutableMap()
            val changes = mutableListOf<DeviceSyncRepoChange>()
            var dirty = false

            current.forEach { (kind, urls) ->
                val marker = markers[kind] ?: DeviceSyncRepoMarker()
                when {
                    // First run with no repos: remember the baseline without waking the peer.
                    marker.lastEditedAt == 0L && urls.isEmpty() -> {
                        markers[kind] = marker.copy(
                            lastEditedAt = now,
                            lastSyncedAt = now,
                            syncedUrls = urls,
                        )
                        dirty = true
                    }
                    // Existing repos on a device that never synced them are an ADD, not a skip.
                    marker.lastEditedAt == 0L -> {
                        markers[kind] = marker.copy(
                            lastEditedAt = now,
                            lastEditedAuthor = author,
                            // Queued, not confirmed: lastSyncedAt stays behind until every peer ACKs.
                            syncedUrls = urls,
                        )
                        changes += buildRepoChange(
                            kind,
                            urls - marker.syncedUrls,
                            marker.syncedUrls - urls,
                            now,
                            author,
                        )
                        dirty = true
                    }
                    // The queued/applied URL state is the baseline. Comparing content here (not
                    // just the timestamps) recovers an edit made between emission and its ACKs:
                    // after confirmation lastEditedAt == lastSyncedAt even though current moved.
                    urls != marker.syncedUrls -> {
                        val editedAt = maxOf(now, marker.lastEditedAt + 1L)
                        markers[kind] = marker.copy(
                            lastEditedAt = editedAt,
                            lastEditedAuthor = author,
                            syncedUrls = urls,
                        )
                        changes += buildRepoChange(
                            kind,
                            urls - marker.syncedUrls,
                            marker.syncedUrls - urls,
                            editedAt,
                            author,
                        )
                        dirty = true
                    }
                }
            }

            if (dirty) store.saveRepoMarkers(markers)
            changes
        }
}
