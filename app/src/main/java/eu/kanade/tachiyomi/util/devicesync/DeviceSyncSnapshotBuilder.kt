package eu.kanade.tachiyomi.util.devicesync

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
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Privacy state of a folder, keyed by its portable (kind, name) identity. */
private data class CategoryFlags(val kind: String, val hidden: Boolean, val autoHide: Boolean)

/**
 * Builds a full cross-device snapshot as the baseline and the source of small delta events.
 * [emitLocalOps] is false when we only need to refresh hashes after applying a remote batch:
 * that pass must not advance the revision or invent new local category operations.
 */
class DeviceSyncSnapshotBuilder(
    private val store: DeviceSyncStore,
    private val deviceId: String,
    private val animeRepository: AnimeRepository = Injekt.get(),
    private val mangaRepository: MangaRepository = Injekt.get(),
    private val episodeRepository: EpisodeRepository = Injekt.get(),
    private val chapterRepository: ChapterRepository = Injekt.get(),
    private val animeHistoryRepository: AnimeHistoryRepository = Injekt.get(),
    private val mangaHistoryRepository: MangaHistoryRepository = Injekt.get(),
    private val animeCategoryRepository: AnimeCategoryRepository = Injekt.get(),
    private val mangaCategoryRepository: MangaCategoryRepository = Injekt.get(),
    private val novelCategoryRepository: NovelCategoryRepository = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val emitLocalOps: Boolean = true,
) {

    suspend fun build(): DeviceSyncSnapshot {
        val now = System.currentTimeMillis()
        val revision = if (emitLocalOps) {
            store.loadRevision() + 1L
        } else {
            maxOf(store.loadRevision(), 1L)
        }
        val categoryOps = mutableListOf<DeviceSyncCategoryOp>()
        val existingStates = store.loadCategoryStates()
        val flags = buildCategoryFlags()
        val rawEntries = buildAnime(now, revision, categoryOps, existingStates, flags) +
            buildManga(now, revision, false, categoryOps, existingStates, flags) +
            buildManga(now, revision, true, categoryOps, existingStates, flags)
        val counts = rawEntries.flatMap { entry ->
            entry.categories.map { categoryKey(entry.kind, it) }
        }.groupingBy { it }.eachCount()
        val entries = rawEntries.map { entry ->
            entry.copy(categoryCounts = entry.categories.associateWith { counts[categoryKey(entry.kind, it)] ?: 0 })
        }
        val states = buildCategoryStates(counts, flags, revision, categoryOps, existingStates)
        val normalizedOps = if (emitLocalOps) {
            categoryOps.map { op ->
                if (op.type == "MOVE") op.copy(memberCount = counts[categoryKey(op.kind, op.name)] ?: 0) else op
            }
        } else {
            emptyList()
        }
        if (emitLocalOps) {
            store.saveRevision(revision)
            store.saveCategoryStates(states)
        }
        return DeviceSyncSnapshot(
            deviceId = deviceId,
            generatedAt = now,
            revision = revision,
            entries = entries,
            categoryOps = normalizedOps,
            categoryStates = states.values.toList().sortedBy { categoryKey(it.kind, it.name) },
        )
    }

    /**
     * `hidden` lives in the category table and `autoHide` in preferences keyed by LOCAL id. Both
     * are translated to the portable (kind, name) folder identity before they enter the sync protocol.
     */
    private suspend fun buildCategoryFlags(): Map<String, CategoryFlags> {
        // Relaxed DI mocks in protocol tests have no backing store, so get() may return null.
        // Production never does, but building a snapshot must not depend on that mock detail.
        val animeIds: Set<String> = runCatching { libraryPreferences.autoHideAnimeCategories().get() }
            .getOrDefault(emptySet())
        val mangaIds: Set<String> = runCatching { libraryPreferences.autoHideMangaCategories().get() }
            .getOrDefault(emptySet())
        val result = mutableMapOf<String, CategoryFlags>()
        animeCategoryRepository.getAllAnimeCategories()
            .filter { !it.isSystemCategory }
            .forEach { category ->
                result[categoryKey("anime", category.name)] = CategoryFlags(
                    kind = "anime",
                    hidden = category.hidden,
                    autoHide = category.id.toString() in animeIds,
                )
            }
        mangaCategoryRepository.getAllMangaCategories()
            .filter { !it.isSystemCategory }
            .forEach { category ->
                result[categoryKey("manga", category.name)] = CategoryFlags(
                    kind = "manga",
                    hidden = category.hidden,
                    autoHide = category.id.toString() in mangaIds,
                )
            }
        novelCategoryRepository.getAllNovelCategories()
            .filter { !it.isSystemCategory }
            .forEach { category ->
                result[categoryKey("novel", category.name)] = CategoryFlags(
                    kind = "novel",
                    hidden = category.hidden,
                    autoHide = false,
                )
            }
        return result
    }

    private suspend fun buildAnime(
        now: Long,
        revision: Long,
        categoryOps: MutableList<DeviceSyncCategoryOp>,
        existingStates: Map<String, DeviceSyncCategoryState>,
        flags: Map<String, CategoryFlags>,
    ): List<DeviceSyncEntry> {
        val items = (animeRepository.getLibraryAnime().map { it.anime } + animeRepository.getWatchedAnimeNotInLibrary())
            .distinctBy { it.url }
        val previous = store.loadCategoryVersions()
        val updated = previous.toMutableMap()

        val result = items.map { item ->
            val episodes = episodeRepository.getEpisodeByAnimeId(item.id)
            val history = animeHistoryRepository.getHistoryByAnimeId(item.id).associateBy { it.episodeId }
            val categories = animeCategoryRepository.getCategoriesByAnimeId(item.id)
                .filter { !it.isSystemCategory }
                .map { it.name }
            val key = deviceEntryKey("anime", item.source, item.url)
            val oldVersions = updated[key].orEmpty()
            val previousActive = oldVersions.filterValues { it > 0L }.keys.toSet()
            val versions = updatedVersions(oldVersions, categories, revision)
            updated[key] = versions
            val active = versions.filterValues { it > 0L }.keys.toList().sorted()
            recordMove(categoryOps, "anime", key, previousActive, active.toSet(), revision, flags)
            DeviceSyncEntry(
                key = key,
                kind = "anime",
                sourceId = item.source,
                url = item.url,
                title = item.title,
                thumbnailUrl = item.thumbnailUrl.orEmpty(),
                favorite = item.favorite,
                dateAdded = item.dateAdded,
                lastUpdate = item.lastUpdate,
                status = item.status,
                updatedAt = now,
                revision = revision,
                author = deviceId,
                categories = active,
                categoryVersions = versions,
                categoryAuthors = active.associateWith {
                    existingStates[categoryKey("anime", it)]?.author ?: deviceId
                },
                chapters = episodes.map { episode ->
                    val chapterKey = episode.url.ifBlank { episode.name }
                    DeviceSyncChapter(
                        url = chapterKey,
                        name = episode.name,
                        seen = episode.seen,
                        bookmark = episode.bookmark,
                        fillermark = episode.fillermark,
                        count = episode.watchCount,
                        scanlator = episode.scanlator.orEmpty(),
                        position = episode.lastSecondSeen,
                        readAt = history[episode.id]?.seenAt?.time ?: 0L,
                        dateFetch = episode.dateFetch,
                        dateUpload = episode.dateUpload,
                        updatedAt = now,
                        sourceOrder = episode.sourceOrder,
                        episodeNumber = episode.episodeNumber,
                        totalSeconds = episode.totalSeconds,
                    )
                },
            )
        }
        if (emitLocalOps) store.saveCategoryVersions(updated)
        return result
    }

    private suspend fun buildManga(
        now: Long,
        revision: Long,
        novel: Boolean,
        categoryOps: MutableList<DeviceSyncCategoryOp>,
        existingStates: Map<String, DeviceSyncCategoryState>,
        flags: Map<String, CategoryFlags>,
    ): List<DeviceSyncEntry> {
        val kind = if (novel) "novel" else "manga"
        val items = (
            if (novel) mangaRepository.getNovelLibraryManga() else mangaRepository.getLibraryManga()
            )
            .map { it.manga }
            .plus(
                mangaRepository.getReadMangaNotInLibrary()
                    .filter { it.isNovel == novel },
            )
            .distinctBy { it.url }
        val previous = store.loadCategoryVersions()
        val updated = previous.toMutableMap()

        val result = items.map { item ->
            val chapters = chapterRepository.getChapterByMangaId(item.id)
            val history = mangaHistoryRepository.getHistoryByMangaId(item.id).associateBy { it.chapterId }
            val categories = (
                if (novel) {
                    novelCategoryRepository.getCategoriesByNovelId(item.id)
                } else {
                    mangaCategoryRepository.getCategoriesByMangaId(item.id)
                }
                )
                .filter { !it.isSystemCategory }
                .map { it.name }
            val key = deviceEntryKey(kind, item.source, item.url)
            val oldVersions = updated[key].orEmpty()
            val previousActive = oldVersions.filterValues { it > 0L }.keys.toSet()
            val versions = updatedVersions(oldVersions, categories, revision)
            updated[key] = versions
            val active = versions.filterValues { it > 0L }.keys.toList().sorted()
            recordMove(categoryOps, kind, key, previousActive, active.toSet(), revision, flags)
            DeviceSyncEntry(
                key = key,
                kind = kind,
                sourceId = item.source,
                url = item.url,
                title = item.title,
                thumbnailUrl = item.thumbnailUrl.orEmpty(),
                favorite = item.favorite,
                dateAdded = item.dateAdded,
                lastUpdate = item.lastUpdate,
                status = item.status,
                updatedAt = now,
                revision = revision,
                author = deviceId,
                categories = active,
                categoryVersions = versions,
                categoryAuthors = active.associateWith {
                    existingStates[categoryKey(kind, it)]?.author ?: deviceId
                },
                chapters = chapters.map { chapter ->
                    val chapterKey = chapter.url.ifBlank { chapter.name }
                    DeviceSyncChapter(
                        url = chapterKey,
                        name = chapter.name,
                        seen = chapter.read,
                        bookmark = chapter.bookmark,
                        count = chapter.readCount,
                        scanlator = chapter.scanlator.orEmpty(),
                        position = chapter.lastPageRead,
                        readAt = history[chapter.id]?.readAt?.time ?: 0L,
                        dateFetch = chapter.dateFetch,
                        dateUpload = chapter.dateUpload,
                        updatedAt = now,
                        sourceOrder = chapter.sourceOrder,
                        episodeNumber = chapter.chapterNumber,
                    )
                },
            )
        }
        if (emitLocalOps) store.saveCategoryVersions(updated)
        return result
    }

    /** A single source plus a single destination is one atomic migration, not two LWW races. */
    private fun recordMove(
        categoryOps: MutableList<DeviceSyncCategoryOp>,
        kind: String,
        entryKey: String,
        previous: Set<String>,
        current: Set<String>,
        revision: Long,
        flags: Map<String, CategoryFlags>,
    ) {
        if (!emitLocalOps) return
        val removed = previous - current
        val added = current - previous
        if (removed.size == 1 && added.size == 1) {
            val destination = added.first()
            val desired = flags[categoryKey(kind, destination)] ?: CategoryFlags(kind, false, false)
            categoryOps += DeviceSyncCategoryOp(
                type = "MOVE",
                kind = kind,
                name = destination,
                from = removed.first(),
                entryKey = entryKey,
                revision = revision,
                author = deviceId,
                hidden = desired.hidden,
                autoHide = desired.autoHide,
            )
        }
    }

    private suspend fun buildCategoryStates(
        counts: Map<String, Int>,
        flags: Map<String, CategoryFlags>,
        revision: Long,
        categoryOps: MutableList<DeviceSyncCategoryOp>,
        existing: Map<String, DeviceSyncCategoryState>,
    ): Map<String, DeviceSyncCategoryState> {
        if (!emitLocalOps) return existing
        val localKeys = flags.keys
        // The first build after an upgrade seeds the baseline. Otherwise every pre-existing
        // folder would be announced as a new creation and flood the outbox.
        if (!store.categoryStateInitialized()) {
            if (!store.categoryPrivacyInitialized()) {
                // One-time exception: a folder that was already private before sync existed must
                // still teach the other device its privacy state, otherwise it arrives visible.
                localKeys.forEach { key -> emitPrivacyOp(categoryOps, key, flags, revision) }
                store.markCategoryPrivacyInitialized()
            }
            return localKeys.associateWith { key ->
                val desired = flags.getValue(key)
                val (kind, name) = parseCategoryKey(key)
                DeviceSyncCategoryState(
                    kind = kind,
                    name = name,
                    author = deviceId,
                    memberCount = counts[key] ?: 0,
                    hidden = desired.hidden,
                    autoHide = desired.autoHide,
                )
            }
        }
        val result = existing.toMutableMap()
        localKeys.forEach { key ->
            val old = result[key]
            val desired = flags.getValue(key)
            val members = counts[key] ?: 0
            val (kind, name) = parseCategoryKey(key)
            if (old == null || old.deleted) {
                result[key] = DeviceSyncCategoryState(
                    kind = kind,
                    name = name,
                    revision = revision,
                    author = deviceId,
                    deleted = false,
                    memberCount = members,
                    hidden = desired.hidden,
                    autoHide = desired.autoHide,
                )
                categoryOps += DeviceSyncCategoryOp(
                    type = "CREATE",
                    kind = kind,
                    name = name,
                    revision = revision,
                    author = deviceId,
                    memberCount = members,
                    hidden = desired.hidden,
                    autoHide = desired.autoHide,
                )
            } else if (old.hidden != desired.hidden || old.autoHide != desired.autoHide) {
                result[key] = old.copy(
                    kind = kind,
                    revision = revision,
                    author = deviceId,
                    memberCount = members,
                    hidden = desired.hidden,
                    autoHide = desired.autoHide,
                )
                categoryOps += DeviceSyncCategoryOp(
                    type = "FLAGS",
                    kind = kind,
                    name = name,
                    revision = revision,
                    author = deviceId,
                    memberCount = members,
                    hidden = desired.hidden,
                    autoHide = desired.autoHide,
                )
            } else {
                result[key] = old.copy(kind = kind, memberCount = members)
            }
        }
        existing.keys.minus(localKeys).forEach { key ->
            val old = result[key] ?: return@forEach
            if (!old.deleted) {
                val (kind, name) = if (old.kind.isNotBlank()) {
                    old.kind to old.name
                } else {
                    parseCategoryKey(key)
                }
                result[key] = old.copy(
                    kind = kind,
                    revision = revision,
                    author = deviceId,
                    deleted = true,
                )
                categoryOps += DeviceSyncCategoryOp(
                    type = "DELETE",
                    kind = kind,
                    name = name,
                    revision = revision,
                    author = deviceId,
                    memberCount = old.memberCount,
                    hidden = old.hidden,
                    autoHide = old.autoHide,
                )
            }
        }
        return result
    }

    private fun emitPrivacyOp(
        categoryOps: MutableList<DeviceSyncCategoryOp>,
        key: String,
        flags: Map<String, CategoryFlags>,
        revision: Long,
    ) {
        val desired = flags.getValue(key)
        if (!desired.hidden && !desired.autoHide) return
        val (kind, name) = parseCategoryKey(key)
        categoryOps += DeviceSyncCategoryOp(
            type = "FLAGS",
            kind = kind,
            name = name,
            revision = revision,
            author = deviceId,
            memberCount = 0,
            hidden = desired.hidden,
            autoHide = desired.autoHide,
        )
    }

    private fun updatedVersions(
        previous: Map<String, Long>,
        current: List<String>,
        revision: Long,
    ): Map<String, Long> {
        val result = previous.toMutableMap()
        current.forEach { name ->
            if ((result[name] ?: 0L) <= 0L) result[name] = revision
        }
        previous.filterValues { it > 0L }.keys.minus(current.toSet()).forEach { name ->
            result[name] = -revision
        }
        return result
    }
}
