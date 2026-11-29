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
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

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
        val rawEntries = buildAnime(now, revision, categoryOps, existingStates) +
            buildManga(now, revision, false, categoryOps, existingStates) +
            buildManga(now, revision, true, categoryOps, existingStates)
        val counts = rawEntries.flatMap { it.categories }.groupingBy { it }.eachCount()
        val entries = rawEntries.map { it.copy(categoryCounts = counts) }
        val states = buildCategoryStates(counts, revision, categoryOps, existingStates)
        val normalizedOps = if (emitLocalOps) {
            categoryOps.map { op ->
                if (op.type == "MOVE") op.copy(memberCount = counts[op.name] ?: 0) else op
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
            categoryStates = states.values.toList().sortedBy { it.name },
        )
    }

    private suspend fun buildAnime(
        now: Long,
        revision: Long,
        categoryOps: MutableList<DeviceSyncCategoryOp>,
        existingStates: Map<String, DeviceSyncCategoryState>,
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
            recordMove(categoryOps, key, previousActive, active.toSet(), revision)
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
                categoryAuthors = active.associateWith { existingStates[it]?.author ?: deviceId },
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
            recordMove(categoryOps, key, previousActive, active.toSet(), revision)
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
                categoryAuthors = active.associateWith { existingStates[it]?.author ?: deviceId },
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
        entryKey: String,
        previous: Set<String>,
        current: Set<String>,
        revision: Long,
    ) {
        if (!emitLocalOps) return
        val removed = previous - current
        val added = current - previous
        if (removed.size == 1 && added.size == 1) {
            categoryOps += DeviceSyncCategoryOp(
                type = "MOVE",
                name = added.first(),
                from = removed.first(),
                entryKey = entryKey,
                revision = revision,
                author = deviceId,
            )
        }
    }

    private suspend fun buildCategoryStates(
        counts: Map<String, Int>,
        revision: Long,
        categoryOps: MutableList<DeviceSyncCategoryOp>,
        existing: Map<String, DeviceSyncCategoryState>,
    ): Map<String, DeviceSyncCategoryState> {
        if (!emitLocalOps) return existing
        val names = (
            animeCategoryRepository.getAllAnimeCategories() +
                mangaCategoryRepository.getAllMangaCategories() +
                novelCategoryRepository.getAllNovelCategories()
            )
            .filter { !it.isSystemCategory }
            .map { it.name }
            .toSet()
        // The first build after an upgrade seeds the baseline. Otherwise every pre-existing
        // folder would be announced as a new creation and flood the outbox.
        if (!store.categoryStateInitialized()) {
            return names.associateWith { name ->
                DeviceSyncCategoryState(
                    name = name,
                    author = deviceId,
                    memberCount = counts[name] ?: 0,
                )
            }
        }
        val result = existing.toMutableMap()
        names.forEach { name ->
            val old = result[name]
            if (old == null || old.deleted) {
                val members = counts[name] ?: 0
                result[name] = DeviceSyncCategoryState(
                    name = name,
                    revision = revision,
                    author = deviceId,
                    deleted = false,
                    memberCount = members,
                )
                categoryOps += DeviceSyncCategoryOp(
                    type = "CREATE",
                    name = name,
                    revision = revision,
                    author = deviceId,
                    memberCount = members,
                )
            } else {
                result[name] = old.copy(memberCount = counts[name] ?: 0)
            }
        }
        existing.keys.minus(names).forEach { name ->
            val old = result[name] ?: return@forEach
            if (!old.deleted) {
                result[name] = old.copy(
                    revision = revision,
                    author = deviceId,
                    deleted = true,
                )
                categoryOps += DeviceSyncCategoryOp(
                    type = "DELETE",
                    name = name,
                    revision = revision,
                    author = deviceId,
                    memberCount = old.memberCount,
                )
            }
        }
        return result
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
