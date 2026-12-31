package eu.kanade.tachiyomi.ui.download.library

import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadCache
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadProvider
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadCache
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadProvider
import eu.kanade.tachiyomi.source.manga.DownloadedSourceIds
import eu.kanade.tachiyomi.ui.download.library.data.buildDownloadedVideo
import eu.kanade.tachiyomi.ui.download.library.domain.inPlaybackOrder
import eu.kanade.tachiyomi.ui.download.library.model.DownloadCatalog
import eu.kanade.tachiyomi.ui.download.library.model.DownloadLibraryState
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.download.library.model.DownloadTitle
import eu.kanade.tachiyomi.ui.download.library.model.DownloadVolume
import eu.kanade.tachiyomi.ui.player.cast.DownloadedCastEpisode
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import logcat.LogPriority
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.anime.model.asAnimeCover
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.entries.manga.model.asMangaCover
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.source.manga.service.MangaSourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import tachiyomi.source.local.entries.manga.LocalMangaSource
import tachiyomi.source.local.entries.novel.LocalNovelSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@OptIn(FlowPreview::class)
class DownloadLibraryScreenModel(
    private val animeRepository: AnimeRepository = Injekt.get(),
    private val mangaRepository: MangaRepository = Injekt.get(),
    private val animeDownloadManager: AnimeDownloadManager = Injekt.get(),
    private val mangaDownloadManager: MangaDownloadManager = Injekt.get(),
    private val animeDownloadProvider: AnimeDownloadProvider = Injekt.get(),
    private val mangaDownloadProvider: MangaDownloadProvider = Injekt.get(),
    private val animeDownloadCache: AnimeDownloadCache = Injekt.get(),
    private val mangaDownloadCache: MangaDownloadCache = Injekt.get(),
    private val animeSourceManager: AnimeSourceManager = Injekt.get(),
    private val mangaSourceManager: MangaSourceManager = Injekt.get(),
    private val getEpisodesByAnimeId: GetEpisodesByAnimeId = Injekt.get(),
    private val storageManager: StorageManager = Injekt.get(),
) : ScreenModel {

    private val _state = MutableStateFlow<DownloadLibraryState>(DownloadLibraryState.Loading)
    val state: StateFlow<DownloadLibraryState> = _state.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val reload = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val queueCount: StateFlow<Int> = combine(
        animeDownloadManager.queueState,
        mangaDownloadManager.queueState,
    ) { anime, manga -> anime.size + manga.size }
        .stateIn(screenModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        screenModelScope.launchIO {
            merge(
                animeDownloadCache.changes,
                mangaDownloadCache.changes,
                reload,
            ).debounce(150L)
                .collectLatest { loadCatalog() }
        }
    }

    fun refresh() {
        runCatching { animeDownloadCache.invalidateCache() }
        runCatching { mangaDownloadCache.invalidateCache() }
        reload.tryEmit(Unit)
    }

    fun deleteTitles(kind: DownloadMediaKind, ids: Set<Long>) {
        if (ids.isEmpty()) return
        screenModelScope.launchIO {
            try {
                if (kind == DownloadMediaKind.ANIME) {
                    animeRepository.getAllAnime()
                        .filter { it.id in ids && it.source != LocalAnimeSource.ID }
                        .forEach { anime ->
                            val source = animeSourceManager.get(anime.source)
                                ?: animeSourceManager.getOrStub(anime.source)
                            animeDownloadManager.deleteAnime(anime, source)
                        }
                } else {
                    mangaRepository.getAllManga()
                        .filter { it.id in ids && it.isNovel == (kind == DownloadMediaKind.NOVEL) }
                        .filter { it.source != LocalMangaSource.ID && it.source != LocalNovelSource.ID }
                        .forEach { manga ->
                            val source = mangaSourceManager.get(manga.source)
                                ?: mangaSourceManager.getOrStub(manga.source)
                            mangaDownloadManager.deleteManga(manga, source)
                        }
                }
                delay(300)
                reload.tryEmit(Unit)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to delete downloaded titles" }
            }
        }
    }

    private suspend fun loadCatalog() {
        if (_state.value !is DownloadLibraryState.Ready) {
            _state.value = DownloadLibraryState.Loading
        }
        _refreshing.value = true
        try {
            val catalog = DownloadCatalog(
                titles = mapOf(
                    DownloadMediaKind.ANIME to loadAnimeTitles(),
                    DownloadMediaKind.MANGA to loadMangaTitles(novel = false),
                    DownloadMediaKind.NOVEL to loadMangaTitles(novel = true),
                ),
                volume = loadVolume(),
            )
            _state.value = DownloadLibraryState.Ready(catalog)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to load downloads library" }
            if (_state.value !is DownloadLibraryState.Ready) {
                _state.value = DownloadLibraryState.Failed
            }
        } finally {
            _refreshing.value = false
        }
    }

    private suspend fun loadAnimeTitles(): List<DownloadTitle> {
        return animeRepository.getAllAnime()
            .asSequence()
            .filterNot { it.source == LocalAnimeSource.ID }
            .filterNot { DownloadedSourceIds.isDownloadedAnimeSource(it.source) }
            .mapNotNull { anime ->
                val count = runCatching { animeDownloadManager.getDownloadCount(anime) }.getOrDefault(0)
                if (count <= 0) return@mapNotNull null
                val source = animeSourceManager.get(anime.source) ?: animeSourceManager.getOrStub(anime.source)
                val bytes = runCatching { animeDownloadManager.getDownloadSize(anime) }.getOrDefault(0L)
                val dir = runCatching { animeDownloadProvider.findAnimeDir(anime.title, source) }.getOrNull()
                DownloadTitle(
                    id = anime.id,
                    kind = DownloadMediaKind.ANIME,
                    title = anime.title,
                    sourceId = anime.source,
                    sourceName = source.name.ifBlank { anime.source.toString() },
                    inLibrary = anime.favorite,
                    cover = anime.asAnimeCover(),
                    backdrop = anime,
                    count = count,
                    bytes = bytes,
                    latestModifiedAt = latestModified(dir),
                )
            }
            .sortedBy { it.title.lowercase() }
            .toList()
    }

    private suspend fun loadMangaTitles(novel: Boolean): List<DownloadTitle> {
        return mangaRepository.getAllManga()
            .asSequence()
            .filter { it.isNovel == novel }
            .filterNot { it.source == LocalMangaSource.ID || it.source == LocalNovelSource.ID }
            .filterNot { DownloadedSourceIds.isDownloadedMangaSource(it.source) }
            .mapNotNull { manga ->
                val count = runCatching { mangaDownloadManager.getDownloadCount(manga) }.getOrDefault(0)
                if (count <= 0) return@mapNotNull null
                val source = mangaSourceManager.get(manga.source) ?: mangaSourceManager.getOrStub(manga.source)
                val bytes = runCatching { mangaDownloadManager.getDownloadSize(manga) }.getOrDefault(0L)
                val dir = runCatching { mangaDownloadProvider.findMangaDir(manga.title, source) }.getOrNull()
                DownloadTitle(
                    id = manga.id,
                    kind = if (novel) DownloadMediaKind.NOVEL else DownloadMediaKind.MANGA,
                    title = manga.title,
                    sourceId = manga.source,
                    sourceName = source.name.ifBlank { manga.source.toString() },
                    inLibrary = manga.favorite,
                    cover = manga.asMangaCover(),
                    count = count,
                    bytes = bytes,
                    latestModifiedAt = latestModified(dir),
                )
            }
            .sortedBy { it.title.lowercase() }
            .toList()
    }

    /** The downloaded episodes of the selected anime, oldest first so a cast queue plays in order. */
    internal suspend fun downloadedSelection(titleIds: List<Long>): Map<Long, List<Long>> = withIOContext {
        titleIds.associateWith { id ->
            val anime = runCatching { animeRepository.getAnimeById(id) }.getOrNull()
                ?: return@associateWith emptyList()
            getEpisodesByAnimeId.await(id)
                .filter { episode ->
                    animeDownloadManager.isEpisodeDownloaded(
                        episode.name,
                        episode.scanlator,
                        episode.url,
                        anime.title,
                        anime.source,
                        skipCache = true,
                    )
                }
                .inPlaybackOrder { it.sourceOrder }
                .map { it.id }
        }
    }

    /** The selected downloaded episodes as cast items, preserving the requested order. */
    internal suspend fun castDownloads(selection: Map<Long, List<Long>>): List<DownloadedCastEpisode> = withIOContext {
        selection.flatMap { (titleId, itemIds) ->
            if (itemIds.isEmpty()) return@flatMap emptyList()
            val anime = runCatching { animeRepository.getAnimeById(titleId) }.getOrNull()
                ?: return@flatMap emptyList()
            val source = animeSourceManager.get(anime.source) ?: animeSourceManager.getOrStub(anime.source)
            val byId = getEpisodesByAnimeId.await(titleId).associateBy { it.id }
            itemIds.distinct().mapNotNull { id ->
                val episode = byId[id] ?: return@mapNotNull null
                try {
                    buildDownloadedVideo(animeDownloadProvider, source, anime, episode)?.let {
                        DownloadedCastEpisode(anime, episode, it)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    logcat(LogPriority.WARN, error) { "Couldn't open downloaded episode: $id" }
                    null
                }
            }
        }
    }

    private fun loadVolume(): DownloadVolume? {
        val dir = runCatching { storageManager.getDownloadsDirectory() }.getOrNull() ?: return null
        val path = runCatching { dir.displayablePath }.getOrNull() ?: dir.uri.toString()
        // UniFile may wrap a SAF content:// tree; resolve it to the real mount/volume before
        // calling StatFs (the raw content URI path always failed and showed "size unavailable").
        val available = runCatching { DiskUtil.getAvailableStorageSpace(dir) }
            .getOrDefault(-1L)
            .takeIf { it >= 0L }
        val total = runCatching { DiskUtil.getTotalStorageSpace(dir) }
            .getOrDefault(-1L)
            .takeIf { it > 0L }
        return DownloadVolume(path = path, availableBytes = available, totalBytes = total)
    }
}

internal fun latestModified(dir: UniFile?): Long {
    if (dir == null) return 0L
    return runCatching {
        val files = dir.listFiles().orEmpty()
        files.maxOfOrNull { it.lastModified() } ?: dir.lastModified()
    }.getOrDefault(0L)
}
