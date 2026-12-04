package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.domain.source.service.SourcePreferences
import kotlinx.coroutines.sync.withLock
import mihon.domain.extensionrepo.anime.repository.AnimeExtensionRepoRepository
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import mihon.domain.extensionrepo.model.ExtensionRepo
import mihon.domain.extensionrepo.service.ExtensionRepoService
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.category.anime.repository.AnimeCategoryRepository
import tachiyomi.domain.category.manga.repository.MangaCategoryRepository
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.category.model.CategoryUpdate
import tachiyomi.domain.category.novel.repository.NovelCategoryRepository
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.anime.model.AnimeUpdate
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.entries.manga.model.Manga
import tachiyomi.domain.entries.manga.model.MangaUpdate
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.history.anime.model.AnimeHistoryUpdate
import tachiyomi.domain.history.anime.repository.AnimeHistoryRepository
import tachiyomi.domain.history.manga.model.MangaHistoryUpdate
import tachiyomi.domain.history.manga.repository.MangaHistoryRepository
import tachiyomi.domain.items.chapter.model.Chapter
import tachiyomi.domain.items.chapter.model.ChapterUpdate
import tachiyomi.domain.items.chapter.repository.ChapterRepository
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.items.episode.model.EpisodeUpdate
import tachiyomi.domain.items.episode.repository.EpisodeRepository
import tachiyomi.domain.library.service.LibraryPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date

/** Applies one merged entry. Progress is monotonic; membership/categories use the LWW timestamp. */
class DeviceSyncSnapshotApplier(
    private val store: DeviceSyncStore,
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
    private val animeRepoRepository: AnimeExtensionRepoRepository = Injekt.get(),
    private val mangaRepoRepository: MangaExtensionRepoRepository = Injekt.get(),
    private val sourcePreferences: SourcePreferences = Injekt.get(),
    private val repoService: ExtensionRepoService = Injekt.get(),
) {

    suspend fun apply(entry: DeviceSyncEntry) {
        val applied = store.loadApplied().toMutableMap()
        val revisions = store.loadAppliedRevisions().toMutableMap()
        val appliedRevision = revisions[entry.key] ?: 0L
        val newer = entry.revision > appliedRevision ||
            (entry.revision == appliedRevision && entry.updatedAt > (applied[entry.key] ?: 0L))
        when (entry.kind) {
            "anime" -> applyAnime(entry, newer)
            "manga" -> applyManga(entry, newer, novel = false)
            "novel" -> applyManga(entry, newer, novel = true)
            else -> return
        }
        if (newer) {
            applied[entry.key] = entry.updatedAt
            revisions[entry.key] = entry.revision
            store.saveApplied(applied)
            store.saveAppliedRevisions(revisions)
        }
    }

    /** Applies one CREATE/DELETE/MOVE only when it wins the deterministic category merge. */
    suspend fun applyCategoryOp(op: DeviceSyncCategoryOp) {
        val kind = resolveCategoryKind(op) ?: return
        val typedOp = if (op.kind == kind) op else op.copy(kind = kind)
        val key = categoryKey(kind, op.name)
        val states = store.loadCategoryStates().toMutableMap()
        val current = states[key]
        if (!typedOp.winsOver(current)) return
        when (typedOp.type) {
            "CREATE" -> ensureCategory(kind, op.name)
            "DELETE" -> deleteCategory(kind, op.name)
            "MOVE" -> moveEntry(typedOp)
            "FLAGS" -> applyCategoryFlags(typedOp)
            else -> return
        }
        states[key] = DeviceSyncCategoryState(kind = kind, name = op.name).withOp(typedOp)
        store.saveCategoryStates(states)
    }

    private fun resolveCategoryKind(op: DeviceSyncCategoryOp): String? {
        if (op.kind.isNotBlank()) return op.kind
        return if (op.type == "MOVE") {
            op.entryKey.substringBefore(':', missingDelimiterValue = "").takeIf { it.isNotBlank() }
        } else {
            // Legacy plain-name ops cannot be applied safely to a single library.
            null
        }
    }

    /**
     * ADD is a union: a URL from the peer is never dropped just because this device edited another
     * repo later. REMOVE only wins over a local pending edit when it is not older, so a repo the
     * user just re-added here survives an outdated deletion from the peer.
     */
    suspend fun applyRepoDelta(delta: DeviceSyncRepoDelta, eventAuthor: String): Boolean =
        DeviceSyncRepoLock.mutex.withLock {
            if (delta.kind !in setOf(REPO_KIND_ANIME, REPO_KIND_MANGA, REPO_KIND_NOVEL)) {
                return@withLock true
            }
            val markers = store.loadRepoMarkers().toMutableMap()
            val marker = markers[delta.kind] ?: DeviceSyncRepoMarker()
            // pendingEditedAt is the local generation still waiting for ACKs. A remote apply may
            // advance lastEditedAt, but must not be mistaken for confirmation of that generation.
            val pendingLocalEdit = marker.pendingOpIds.isNotEmpty() &&
                marker.lastEditedAt > marker.lastSyncedAt
            val localEditAt = if (pendingLocalEdit) {
                maxOf(marker.pendingEditedAt, marker.lastEditedAt)
            } else {
                marker.lastEditedAt
            }
            if (delta.op == REPO_OP_REMOVE && delta.lastEditedAt < localEditAt) {
                return@withLock true
            }

            val urls = delta.urls.map(::normalizeRepoUrl).filter { it.isNotBlank() }.distinct()
            val current = DeviceSyncRepoReader.current(
                animeRepoRepository,
                mangaRepoRepository,
                sourcePreferences,
            )[delta.kind].orEmpty()
            val targets = if (delta.op == REPO_OP_REMOVE) {
                urls.intersect(current).toList()
            } else {
                (urls - current).toList()
            }
            val applied = when (delta.kind) {
                REPO_KIND_ANIME -> applyRepoUrls(
                    targets,
                    delta.op,
                    upsert = { url ->
                        val repo = repoWithFallback(url)
                        runCatching { animeRepoRepository.upsertRepo(repo) }.isSuccess
                    },
                    delete = { url -> deleteAnimeRepo(url) },
                )
                REPO_KIND_MANGA -> applyRepoUrls(
                    targets,
                    delta.op,
                    upsert = { url ->
                        val repo = repoWithFallback(url)
                        runCatching { mangaRepoRepository.upsertRepo(repo) }.isSuccess
                    },
                    delete = { url -> deleteMangaRepo(url) },
                )
                // Always pass the full list: the URL may already be present while its fingerprint
                // mirror is still missing from a previous failed fetch.
                REPO_KIND_NOVEL -> applyNovelRepoUrls(urls, delta.op)
                else -> true
            }
            if (!applied) return@withLock false

            val after = DeviceSyncRepoReader.current(
                animeRepoRepository,
                mangaRepoRepository,
                sourcePreferences,
            )[delta.kind].orEmpty()
            val newer = delta.lastEditedAt > marker.lastEditedAt
            markers[delta.kind] = marker.copy(
                lastEditedAt = if (newer) delta.lastEditedAt else marker.lastEditedAt,
                lastEditedAuthor = if (newer) {
                    delta.author.ifBlank { eventAuthor }
                } else {
                    marker.lastEditedAuthor
                },
                // Only confirmRepoDeltas() advances lastSyncedAt for a local generation.
                lastSyncedAt = if (marker.pendingOpIds.isEmpty()) {
                    maxOf(marker.lastSyncedAt, delta.lastEditedAt)
                } else {
                    marker.lastSyncedAt
                },
                syncedUrls = after,
            )
            store.saveRepoMarkers(markers)
            true
        }

    private suspend fun applyRepoUrls(
        urls: List<String>,
        op: String,
        upsert: suspend (String) -> Boolean,
        delete: suspend (String) -> Boolean,
    ): Boolean {
        urls.forEach { url ->
            val ok = if (op == REPO_OP_REMOVE) delete(url) else upsert(url)
            if (!ok) return false
        }
        return true
    }

    private suspend fun deleteAnimeRepo(url: String): Boolean {
        val stored = runCatching { animeRepoRepository.getAll() }
            .getOrDefault(emptyList())
            .firstOrNull { normalizeRepoUrl(it.baseUrl) == url }
            ?.baseUrl
            ?: url
        return runCatching { animeRepoRepository.deleteRepo(stored) }.isSuccess
    }

    private suspend fun deleteMangaRepo(url: String): Boolean {
        val stored = runCatching { mangaRepoRepository.getAll() }
            .getOrDefault(emptyList())
            .firstOrNull { normalizeRepoUrl(it.baseUrl) == url }
            ?.baseUrl
            ?: url
        return runCatching { mangaRepoRepository.deleteRepo(stored) }.isSuccess
    }

    private suspend fun applyNovelRepoUrls(urls: List<String>, op: String): Boolean {
        val normalized = urls.toSet()
        if (op == REPO_OP_ADD) {
            // The URL is the synced state; the fingerprint mirror is only an enrichment. A repo
            // host that WSA cannot validate with TLS must never hold the inbox event hostage.
            normalized.forEach { url ->
                runCatching { repoService.fetchRepoDetails(url) }.getOrNull()?.let { repo ->
                    runCatching { mangaRepoRepository.upsertRepo(repo) }
                }
            }
        }
        return runCatching {
            sourcePreferences.novelExtensionRepos().getAndSet { current ->
                if (op == REPO_OP_REMOVE) {
                    // Stored URLs may still have a trailing slash; compare normalized forms.
                    current.filterNot { normalizeRepoUrl(it) in normalized }.toSet()
                } else {
                    current + normalized
                }
            }
        }.isSuccess
    }

    /**
     * Membership travels as a URL only. If repo.json is unreachable (a WSA trust store without the
     * host's CA is the real case), store the URL with an empty fingerprint so the event can be ACKed
     * and the link keeps moving. [refreshRepoDetails] fills the real metadata later, off the inbox
     * path, so a failing host cannot stall delivery of unrelated changes.
     */
    private suspend fun repoWithFallback(url: String): ExtensionRepo =
        runCatching { repoService.fetchRepoDetails(url) }.getOrNull() ?: ExtensionRepo(
            baseUrl = url,
            name = url,
            shortName = null,
            website = url,
            signingKeyFingerprint = "",
        )

    /**
     * Bounded, best-effort enrichment for repos that were synced while repo.json was unreachable.
     * Called from the engine on a timer, never from the inbox apply, so a failed fetch only skips
     * one metadata refresh instead of blocking ACKs and the paired link.
     */
    suspend fun refreshRepoDetails(limit: Int = 8): Int {
        if (limit <= 0) return 0
        val novelUrls = runCatching { sourcePreferences.novelExtensionRepos().get() }
            .getOrDefault(emptySet())
            .map(::normalizeRepoUrl)
            .filter { it.isNotBlank() }
            .toSet()
        val anime = runCatching { animeRepoRepository.getAll() }.getOrDefault(emptyList())
        val manga = runCatching { mangaRepoRepository.getAll() }.getOrDefault(emptyList())
        val mangaByUrl = manga.associateBy { normalizeRepoUrl(it.baseUrl) }

        val candidates = mutableListOf<Pair<String, String>>()
        anime.filter { it.signingKeyFingerprint.isBlank() }.forEach { candidates += it.baseUrl to REPO_KIND_ANIME }
        manga.filter { it.signingKeyFingerprint.isBlank() && normalizeRepoUrl(it.baseUrl) !in novelUrls }
            .forEach { candidates += it.baseUrl to REPO_KIND_MANGA }
        novelUrls.filter { url ->
            mangaByUrl[url]?.signingKeyFingerprint?.isBlank() != false
        }.forEach { candidates += it to REPO_KIND_NOVEL }

        var refreshed = 0
        candidates.take(limit).forEach { (url, kind) ->
            val detail = runCatching { repoService.fetchRepoDetails(url) }.getOrNull() ?: return@forEach
            val stored = when (kind) {
                REPO_KIND_ANIME -> runCatching { animeRepoRepository.upsertRepo(detail) }.isSuccess
                else -> runCatching { mangaRepoRepository.upsertRepo(detail) }.isSuccess
            }
            if (stored) refreshed++
        }
        return refreshed
    }

    private suspend fun applyAnime(entry: DeviceSyncEntry, newer: Boolean) {
        var anime = animeRepository.getAnimeByUrlAndSourceId(entry.url, entry.sourceId)
        if (anime == null) {
            if (entry.deleted) return
            val id = animeRepository.insertAnime(
                Anime.create().copy(
                    source = entry.sourceId,
                    url = entry.url,
                    title = entry.title,
                    thumbnailUrl = entry.thumbnailUrl,
                    favorite = entry.favorite,
                    dateAdded = entry.dateAdded.takeIf { it > 0L } ?: System.currentTimeMillis(),
                ),
            ) ?: return
            anime = animeRepository.getAnimeById(id)
        }
        if (newer) {
            animeRepository.updateAnime(
                AnimeUpdate(
                    id = anime.id,
                    favorite = !entry.deleted && entry.favorite,
                    title = entry.title.ifBlank { null },
                    lastUpdate = entry.lastUpdate.takeIf { it > 0L },
                    status = entry.status.takeIf { it >= 0L },
                ),
            )
            val categoryIds = if (entry.deleted) {
                emptyList()
            } else {
                entry.categories.map { name ->
                    resolveCategory(
                        name,
                        animeCategoryRepository.getAllAnimeCategories(),
                        { animeCategoryRepository.insertAnimeCategory(it) },
                        { animeCategoryRepository.getAllAnimeCategories() },
                    ).id
                }
            }
            animeRepository.setAnimeCategories(anime.id, categoryIds)
        }
        if (entry.deleted) return

        val episodes = episodeRepository.getEpisodeByAnimeId(anime.id)
        val byKey = episodes.associateBy { it.url.ifBlank { it.name } }
        val missing = entry.chapters.filter { it.itemKey !in byKey }
        if (missing.isNotEmpty()) {
            episodeRepository.addAllEpisodes(
                missing.mapIndexed { index, chapter ->
                    Episode.create().copy(
                        animeId = anime.id,
                        url = chapter.url,
                        name = chapter.name.ifBlank { chapter.url },
                        // Keep the sender's real order. The index is only a fallback for a legacy
                        // payload that carried no order at all.
                        sourceOrder = chapter.sourceOrder.takeIf { it >= 0L } ?: index.toLong(),
                        episodeNumber = chapter.episodeNumber,
                        totalSeconds = chapter.totalSeconds,
                        seen = chapter.seen,
                        bookmark = chapter.bookmark,
                        fillermark = chapter.fillermark,
                        scanlator = chapter.scanlator.ifBlank { null },
                        lastSecondSeen = chapter.position,
                        dateFetch = chapter.dateFetch,
                        dateUpload = chapter.dateUpload,
                    )
                },
            )
        }
        val history = animeHistoryRepository.getHistoryByAnimeId(anime.id).associateBy { it.episodeId }
        val current = episodeRepository.getEpisodeByAnimeId(anime.id)
        episodeRepository.updateAllEpisodes(
            current.mapNotNull { episode ->
                val incoming = entry.chapters.firstOrNull { it.itemKey == episode.url.ifBlank { episode.name } }
                    ?: return@mapNotNull null
                EpisodeUpdate(
                    id = episode.id,
                    seen = episode.seen || incoming.seen,
                    bookmark = episode.bookmark || incoming.bookmark,
                    fillermark = episode.fillermark || incoming.fillermark,
                    lastSecondSeen = maxOf(episode.lastSecondSeen, incoming.position),
                    // A newly synced episode used to keep totalSeconds = 0 forever, so the UI showed
                    // "3:10 / 0:00". The duration now travels with the episode and is repaired here
                    // for rows already inserted by an older build.
                    totalSeconds = incoming.totalSeconds.takeIf { it > 0L && it != episode.totalSeconds },
                    // Order is authoritative state: only accept it from a newer generation or to fill
                    // a missing/legacy local value, otherwise a late/out-of-order event re-inverts it.
                    sourceOrder = incoming.sourceOrder.takeIf {
                        it >= 0L && it != episode.sourceOrder && (newer || episode.sourceOrder < 0L)
                    },
                    episodeNumber = incoming.episodeNumber.takeIf {
                        it >= 0.0 && it != episode.episodeNumber && (newer || episode.episodeNumber < 0.0)
                    },
                    dateFetch = incoming.dateFetch.takeIf { it > episode.dateFetch },
                    scanlator = incoming.scanlator.takeIf { newer && it.isNotBlank() && it != episode.scanlator },
                )
            },
        )
        current.forEach { episode ->
            val incoming = entry.chapters.firstOrNull { it.itemKey == episode.url.ifBlank { episode.name } }
            val missingCount = (incoming?.count ?: 0L) - episode.watchCount
            if (missingCount > 0L) {
                repeat(missingCount.coerceAtMost(1000L).toInt()) {
                    episodeRepository.incrementWatchCount(episode.id)
                }
            }
            val readAt = incoming?.readAt ?: 0L
            if (readAt > (history[episode.id]?.seenAt?.time ?: 0L)) {
                animeHistoryRepository.upsertAnimeHistory(
                    AnimeHistoryUpdate(episode.id, Date(readAt)),
                )
            }
        }
    }

    private suspend fun applyManga(entry: DeviceSyncEntry, newer: Boolean, novel: Boolean) {
        var manga = mangaRepository.getMangaByUrlAndSourceId(entry.url, entry.sourceId)
        if (manga == null) {
            if (entry.deleted) return
            val id = mangaRepository.insertManga(
                Manga.create().copy(
                    source = entry.sourceId,
                    url = entry.url,
                    title = entry.title,
                    thumbnailUrl = entry.thumbnailUrl,
                    favorite = entry.favorite,
                    isNovel = novel,
                    dateAdded = entry.dateAdded.takeIf { it > 0L } ?: System.currentTimeMillis(),
                ),
            ) ?: return
            manga = mangaRepository.getMangaById(id)
        }
        if (newer) {
            mangaRepository.updateManga(
                MangaUpdate(
                    id = manga.id,
                    favorite = !entry.deleted && entry.favorite,
                    title = entry.title.ifBlank { null },
                    lastUpdate = entry.lastUpdate.takeIf { it > 0L },
                    status = entry.status.takeIf { it >= 0L },
                ),
            )
            val ids = if (entry.deleted) {
                emptyList()
            } else {
                val all = if (novel) {
                    novelCategoryRepository.getAllNovelCategories()
                } else {
                    mangaCategoryRepository.getAllMangaCategories()
                }
                entry.categories.map { name ->
                    resolveCategory(
                        name,
                        all,
                        { category ->
                            if (novel) {
                                novelCategoryRepository.insertNovelCategory(category)
                            } else {
                                mangaCategoryRepository.insertMangaCategory(category)
                            }
                        },
                        {
                            if (novel) {
                                novelCategoryRepository.getAllNovelCategories()
                            } else {
                                mangaCategoryRepository.getAllMangaCategories()
                            }
                        },
                    ).id
                }
            }
            if (novel) {
                novelCategoryRepository.setNovelCategories(manga.id, ids)
            } else {
                mangaRepository.setMangaCategories(manga.id, ids)
            }
        }
        if (entry.deleted) return

        val chapters = chapterRepository.getChapterByMangaId(manga.id)
        val byKey = chapters.associateBy { it.url.ifBlank { it.name } }
        val missing = entry.chapters.filter { it.itemKey !in byKey }
        if (missing.isNotEmpty()) {
            chapterRepository.addAllChapters(
                missing.mapIndexed { index, chapter ->
                    Chapter.create().copy(
                        mangaId = manga.id,
                        url = chapter.url,
                        name = chapter.name.ifBlank { chapter.url },
                        sourceOrder = chapter.sourceOrder.takeIf { it >= 0L } ?: index.toLong(),
                        chapterNumber = chapter.episodeNumber,
                        read = chapter.seen,
                        bookmark = chapter.bookmark,
                        lastPageRead = chapter.position,
                        dateFetch = chapter.dateFetch,
                        dateUpload = chapter.dateUpload,
                        scanlator = chapter.scanlator.ifBlank { null },
                    )
                },
            )
        }
        val history = mangaHistoryRepository.getHistoryByMangaId(manga.id).associateBy { it.chapterId }
        val current = chapterRepository.getChapterByMangaId(manga.id)
        chapterRepository.updateAllChapters(
            current.mapNotNull { chapter ->
                val incoming = entry.chapters.firstOrNull { it.itemKey == chapter.url.ifBlank { chapter.name } }
                    ?: return@mapNotNull null
                ChapterUpdate(
                    id = chapter.id,
                    read = chapter.read || incoming.seen,
                    bookmark = chapter.bookmark || incoming.bookmark,
                    lastPageRead = maxOf(chapter.lastPageRead, incoming.position),
                    sourceOrder = incoming.sourceOrder.takeIf {
                        it >= 0L && it != chapter.sourceOrder && (newer || chapter.sourceOrder < 0L)
                    },
                    chapterNumber = incoming.episodeNumber.takeIf {
                        it >= 0.0 && it != chapter.chapterNumber && (newer || chapter.chapterNumber < 0.0)
                    },
                    dateFetch = incoming.dateFetch.takeIf { it > chapter.dateFetch },
                    scanlator = incoming.scanlator.takeIf { newer && it.isNotBlank() && it != chapter.scanlator },
                )
            },
        )
        current.forEach { chapter ->
            val incoming = entry.chapters.firstOrNull { it.itemKey == chapter.url.ifBlank { chapter.name } }
            val missingCount = (incoming?.count ?: 0L) - chapter.readCount
            if (missingCount > 0L) {
                repeat(missingCount.coerceAtMost(1000L).toInt()) {
                    chapterRepository.incrementReadCount(chapter.id)
                }
            }
            val readAt = incoming?.readAt ?: 0L
            if (readAt > (history[chapter.id]?.readAt?.time ?: 0L)) {
                mangaHistoryRepository.upsertMangaHistory(
                    MangaHistoryUpdate(chapter.id, Date(readAt), 0L),
                )
            }
        }
    }

    /**
     * Applies ocultar/autoocultar by portable (kind, name). Auto-hide preferences store LOCAL ids,
     * so they are rewritten with the id this device actually uses for that folder.
     */
    private suspend fun applyCategoryFlags(op: DeviceSyncCategoryOp) {
        ensureCategory(op.kind, op.name)
        when (op.kind) {
            "anime" -> {
                val anime = animeCategoryRepository.getAllAnimeCategories()
                    .firstOrNull { it.name.equals(op.name, ignoreCase = true) } ?: return
                animeCategoryRepository.updatePartialAnimeCategories(
                    listOf(CategoryUpdate(id = anime.id, hidden = op.hidden)),
                )
                val animeAuto = libraryPreferences.autoHideAnimeCategories().get().toMutableSet()
                if (op.autoHide) animeAuto += anime.id.toString() else animeAuto -= anime.id.toString()
                libraryPreferences.autoHideAnimeCategories().set(animeAuto)
            }
            "manga" -> {
                val manga = mangaCategoryRepository.getAllMangaCategories()
                    .firstOrNull { it.name.equals(op.name, ignoreCase = true) } ?: return
                mangaCategoryRepository.updatePartialMangaCategories(
                    listOf(CategoryUpdate(id = manga.id, hidden = op.hidden)),
                )
                val mangaAuto = libraryPreferences.autoHideMangaCategories().get().toMutableSet()
                if (op.autoHide) mangaAuto += manga.id.toString() else mangaAuto -= manga.id.toString()
                libraryPreferences.autoHideMangaCategories().set(mangaAuto)
            }
            "novel" -> {
                val novel = novelCategoryRepository.getAllNovelCategories()
                    .firstOrNull { it.name.equals(op.name, ignoreCase = true) } ?: return
                novelCategoryRepository.updatePartialNovelCategories(
                    listOf(CategoryUpdate(id = novel.id, hidden = op.hidden)),
                )
            }
        }
    }

    private suspend fun ensureCategory(kind: String, name: String) {
        when (kind) {
            "anime" -> {
                val anime = animeCategoryRepository.getAllAnimeCategories()
                if (anime.none { it.name.equals(name, ignoreCase = true) }) {
                    resolveCategory(
                        name,
                        anime,
                        { animeCategoryRepository.insertAnimeCategory(it) },
                        { animeCategoryRepository.getAllAnimeCategories() },
                    )
                }
            }
            "manga" -> {
                val manga = mangaCategoryRepository.getAllMangaCategories()
                if (manga.none { it.name.equals(name, ignoreCase = true) }) {
                    resolveCategory(
                        name,
                        manga,
                        { mangaCategoryRepository.insertMangaCategory(it) },
                        { mangaCategoryRepository.getAllMangaCategories() },
                    )
                }
            }
            "novel" -> {
                val novel = novelCategoryRepository.getAllNovelCategories()
                if (novel.none { it.name.equals(name, ignoreCase = true) }) {
                    resolveCategory(
                        name,
                        novel,
                        { novelCategoryRepository.insertNovelCategory(it) },
                        { novelCategoryRepository.getAllNovelCategories() },
                    )
                }
            }
        }
    }

    private suspend fun deleteCategory(kind: String, name: String) {
        when (kind) {
            "anime" -> animeCategoryRepository.getAllAnimeCategories()
                .firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?.let { animeCategoryRepository.deleteAnimeCategory(it.id) }
            "manga" -> mangaCategoryRepository.getAllMangaCategories()
                .firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?.let { mangaCategoryRepository.deleteMangaCategory(it.id) }
            "novel" -> novelCategoryRepository.getAllNovelCategories()
                .firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?.let { novelCategoryRepository.deleteNovelCategory(it.id) }
        }
    }

    /** Moves one library entry between folders in a single database update. */
    private suspend fun moveEntry(op: DeviceSyncCategoryOp) {
        val parts = op.entryKey.split(":", limit = 3)
        if (parts.size != 3) return
        val sourceId = parts[1].toLongOrNull() ?: return
        val url = parts[2]
        when (parts[0]) {
            "anime" -> {
                val anime = animeRepository.getAnimeByUrlAndSourceId(url, sourceId) ?: return
                val names = animeCategoryRepository.getCategoriesByAnimeId(anime.id)
                    .filter { !it.isSystemCategory }
                    .map { it.name }
                    .toMutableList()
                names.removeAll { it.equals(op.from, ignoreCase = true) }
                if (names.none { it.equals(op.name, ignoreCase = true) }) names += op.name
                val ids = names.map { name ->
                    resolveCategory(
                        name,
                        animeCategoryRepository.getAllAnimeCategories(),
                        { animeCategoryRepository.insertAnimeCategory(it) },
                        { animeCategoryRepository.getAllAnimeCategories() },
                    ).id
                }
                animeRepository.setAnimeCategories(anime.id, ids)
            }
            "manga", "novel" -> {
                val manga = mangaRepository.getMangaByUrlAndSourceId(url, sourceId) ?: return
                val novel = parts[0] == "novel"
                val names = (
                    if (novel) {
                        novelCategoryRepository.getCategoriesByNovelId(manga.id)
                    } else {
                        mangaCategoryRepository.getCategoriesByMangaId(manga.id)
                    }
                    )
                    .filter { !it.isSystemCategory }
                    .map { it.name }
                    .toMutableList()
                names.removeAll { it.equals(op.from, ignoreCase = true) }
                if (names.none { it.equals(op.name, ignoreCase = true) }) names += op.name
                val ids = names.map { name ->
                    if (novel) {
                        resolveCategory(
                            name,
                            novelCategoryRepository.getAllNovelCategories(),
                            { novelCategoryRepository.insertNovelCategory(it) },
                            { novelCategoryRepository.getAllNovelCategories() },
                        ).id
                    } else {
                        resolveCategory(
                            name,
                            mangaCategoryRepository.getAllMangaCategories(),
                            { mangaCategoryRepository.insertMangaCategory(it) },
                            { mangaCategoryRepository.getAllMangaCategories() },
                        ).id
                    }
                }
                if (novel) {
                    novelCategoryRepository.setNovelCategories(manga.id, ids)
                } else {
                    mangaRepository.setMangaCategories(manga.id, ids)
                }
            }
        }
    }

    private suspend fun resolveCategory(
        name: String,
        existing: List<Category>,
        insert: suspend (Category) -> Unit,
        reload: suspend () -> List<Category>,
    ): Category {
        existing.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
        insert(
            Category(
                id = -1L,
                name = name,
                order = existing.size.toLong(),
                flags = 0L,
                hidden = false,
            ),
        )
        return reload().first { it.name.equals(name, ignoreCase = true) }
    }
}
