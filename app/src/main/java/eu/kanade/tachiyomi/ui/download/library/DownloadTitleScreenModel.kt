package eu.kanade.tachiyomi.ui.download.library

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.LruCache
import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import com.hippo.unifile.UniFile
import eu.kanade.domain.items.chapter.interactor.SetReadStatus
import eu.kanade.domain.items.episode.interactor.SetSeenStatus
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadCache
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadProvider
import eu.kanade.tachiyomi.data.download.anime.KeptOriginalVideo
import eu.kanade.tachiyomi.data.download.anime.KeptVideo
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadCache
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadProvider
import eu.kanade.tachiyomi.source.MangaSource
import eu.kanade.tachiyomi.ui.download.library.data.DownloadThumbnails
import eu.kanade.tachiyomi.ui.download.library.data.DownloadedVideoMetadata
import eu.kanade.tachiyomi.ui.download.library.data.buildDownloadedVideo
import eu.kanade.tachiyomi.ui.download.library.data.readAnimeFile
import eu.kanade.tachiyomi.ui.download.library.data.readChapterFile
import eu.kanade.tachiyomi.ui.download.library.data.readVideoDuration
import eu.kanade.tachiyomi.ui.download.library.data.readVideoMetadata
import eu.kanade.tachiyomi.ui.download.library.model.DownloadDetailsState
import eu.kanade.tachiyomi.ui.download.library.model.DownloadEntry
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.download.library.model.DownloadTitle
import eu.kanade.tachiyomi.ui.download.library.model.DownloadTitleDetails
import eu.kanade.tachiyomi.ui.player.cast.DownloadedCastEpisode
import eu.kanade.tachiyomi.util.size
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.archive.archiveReader
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.anime.model.asAnimeCover
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.entries.manga.model.Manga
import tachiyomi.domain.entries.manga.model.asMangaCover
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.items.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.items.chapter.interactor.UpdateChapter
import tachiyomi.domain.items.chapter.model.ChapterUpdate
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.items.episode.interactor.UpdateEpisode
import tachiyomi.domain.items.episode.model.EpisodeUpdate
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.source.manga.service.MangaSourceManager
import tachiyomi.i18n.tail.TLMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@OptIn(FlowPreview::class)
class DownloadTitleScreenModel(
    private val kind: DownloadMediaKind,
    private val titleId: Long,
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
    private val getChaptersByMangaId: GetChaptersByMangaId = Injekt.get(),
    private val setSeenStatus: SetSeenStatus = Injekt.get(),
    private val setReadStatus: SetReadStatus = Injekt.get(),
    private val updateEpisode: UpdateEpisode = Injekt.get(),
    private val updateChapter: UpdateChapter = Injekt.get(),
    private val context: Context = Injekt.get<Application>(),
) : ScreenModel {

    private val _state = MutableStateFlow<DownloadDetailsState>(DownloadDetailsState.Loading)
    val state: StateFlow<DownloadDetailsState> = _state.asStateFlow()

    private val reload = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val videoDurations = LruCache<Pair<Uri, Long>, Long>(256)
    private val videoMetadataCache = LruCache<Pair<Uri, Long>, DownloadedVideoMetadata>(128)
    private val chapterPageCounts = LruCache<Pair<Uri, Long>, Int>(128)
    private val thumbnails = DownloadThumbnails(context)
    private val metadataDispatcher = Dispatchers.IO

    init {
        screenModelScope.launchIO {
            merge(
                animeDownloadCache.changes,
                mangaDownloadCache.changes,
                reload,
            ).debounce(150L)
                .collectLatest { loadDetails() }
        }
    }

    fun retry() {
        reload.tryEmit(Unit)
    }

    suspend fun videoDuration(entry: DownloadEntry): Long? {
        val uri = entry.videoUri ?: return null
        val key = uri to entry.modifiedAt
        videoDurations.get(key)?.let { return it }
        return withContext(metadataDispatcher) {
            readVideoDuration(context, uri)?.also { videoDurations.put(key, it) }
        }
    }

    suspend fun videoMetadata(entry: DownloadEntry): DownloadedVideoMetadata? {
        val uri = entry.videoUri ?: return null
        val key = uri to entry.modifiedAt
        videoMetadataCache.get(key)?.let { return it }
        return withContext(metadataDispatcher) {
            readOrNull { readVideoMetadata(context, uri, entry.fileName) }?.also {
                videoMetadataCache.put(key, it)
            }
        }
    }

    suspend fun chapterPageCount(entry: DownloadEntry): Int? {
        entry.pageCount?.let { return it }
        val uri = entry.archiveUri ?: return null
        val key = uri to entry.modifiedAt
        chapterPageCounts.get(key)?.let { return it }
        return withContext(metadataDispatcher) {
            val count = readOrNull {
                val archiveFile = UniFile.fromUri(context, uri) ?: return@readOrNull null
                val coroutineContext = currentCoroutineContext()
                archiveFile.archiveReader(context).use { reader ->
                    reader.useEntries { entries ->
                        entries.count { item ->
                            coroutineContext.ensureActive()
                            item.isFile &&
                                ImageUtil.isImage(item.name) {
                                    reader.getInputStream(item.name)!!
                                }
                        }
                    }
                }.takeIf { it > 0 }
            }
            if (count != null) chapterPageCounts.put(key, count)
            count
        }
    }

    /** A file that can't be read gives no details; cancelling the read still stops the caller. */
    private inline fun <T> readOrNull(read: () -> T?): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Couldn't read a downloaded file" }
        null
    }

    suspend fun downloadedThumbnail(entry: DownloadEntry): String? =
        withContext(metadataDispatcher) { thumbnails.getOrCreate(entry) }

    fun cachedThumbnail(entry: DownloadEntry): String? = thumbnails.cached(entry)

    /** The selected downloaded episodes as cast items, in the requested order, skipping missing files. */
    internal suspend fun castDownloads(selection: Map<Long, List<Long>>): List<DownloadedCastEpisode> = withIOContext {
        selection.flatMap { (animeId, itemIds) ->
            if (itemIds.isEmpty()) return@flatMap emptyList()
            val anime = runCatching { animeRepository.getAnimeById(animeId) }.getOrNull()
                ?: return@flatMap emptyList()
            val source = animeSourceManager.get(anime.source) ?: animeSourceManager.getOrStub(anime.source)
            val byId = getEpisodesByAnimeId.await(animeId).associateBy { it.id }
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

    private suspend fun loadDetails() {
        if (_state.value !is DownloadDetailsState.Ready) {
            _state.value = DownloadDetailsState.Loading
        }
        try {
            _state.value = DownloadDetailsState.Ready(loadTitleDetails())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to load downloaded title $titleId" }
            if (_state.value !is DownloadDetailsState.Ready) {
                _state.value = DownloadDetailsState.Failed
            }
        }
    }

    private suspend fun loadTitleDetails(): DownloadTitleDetails? {
        return if (kind == DownloadMediaKind.ANIME) loadAnimeDetails() else loadMangaDetails()
    }

    private suspend fun loadAnimeDetails(): DownloadTitleDetails? {
        val anime = runCatching { animeRepository.getAnimeById(titleId) }.getOrNull() ?: return null
        val source = animeSourceManager.get(anime.source) ?: animeSourceManager.getOrStub(anime.source)
        val entries = getEpisodesByAnimeId.await(anime.id).mapNotNull { episode ->
            val dir = runCatching {
                animeDownloadProvider.findEpisodeDir(
                    episode.name,
                    episode.scanlator,
                    episode.url,
                    anime.title,
                    source,
                )
            }.getOrNull() ?: return@mapNotNull null
            val children = runCatching { dir.listFiles().orEmpty().toList() }.getOrDefault(emptyList())
            val keptOriginalBytes = children
                .firstOrNull { it.isFile && KeptOriginalVideo.isKeptOriginal(it.name) }
                ?.let { runCatching { it.length() }.getOrNull() }
            val mediaFile = readAnimeFile(dir)
            DownloadEntry(
                id = episode.id,
                sourceOrder = episode.sourceOrder,
                name = episode.name,
                scanlator = episode.scanlator,
                finished = episode.seen,
                bookmarked = episode.bookmark,
                position = episode.lastSecondSeen,
                total = episode.totalSeconds,
                number = episode.episodeNumber.takeIf { it >= 0.0 },
                bytes = runCatching { dir.size() }.getOrDefault(0L),
                modifiedAt = latestModified(dir),
                previewUrl = episode.previewUrl,
                filePath = mediaFile.filePath,
                fileName = mediaFile.fileName,
                keptOriginalBytes = keptOriginalBytes,
                videoUri = mediaFile.videoUri,
            )
        }
        val title = DownloadTitle(
            id = anime.id,
            kind = DownloadMediaKind.ANIME,
            title = anime.title,
            sourceId = anime.source,
            sourceName = source.name.ifBlank { anime.source.toString() },
            inLibrary = anime.favorite,
            cover = anime.asAnimeCover(),
            backdrop = anime,
            count = entries.size,
            bytes = entries.sumOf { it.bytes },
            latestModifiedAt = entries.maxOfOrNull { it.modifiedAt } ?: 0L,
        )
        return DownloadTitleDetails(
            title = title,
            entries = entries,
            description = anime.description,
            genres = anime.genre.orEmpty(),
        )
    }

    private suspend fun loadMangaDetails(): DownloadTitleDetails? {
        val manga = runCatching { mangaRepository.getMangaById(titleId) }.getOrNull() ?: return null
        val source = mangaSourceManager.get(manga.source) ?: mangaSourceManager.getOrStub(manga.source)
        val entries = getChaptersByMangaId.await(manga.id).mapNotNull { chapter ->
            val dir = runCatching {
                mangaDownloadProvider.findChapterDir(chapter.name, chapter.scanlator, manga.title, source)
            }.getOrNull() ?: return@mapNotNull null
            val mediaFile = readChapterFile(dir)
            DownloadEntry(
                id = chapter.id,
                sourceOrder = chapter.sourceOrder,
                name = chapter.name,
                scanlator = chapter.scanlator,
                finished = chapter.read,
                bookmarked = chapter.bookmark,
                position = chapter.lastPageRead,
                total = 0L,
                number = chapter.chapterNumber.takeIf { it >= 0.0 },
                bytes = runCatching { dir.size() }.getOrDefault(0L),
                modifiedAt = latestModified(dir),
                previewUrl = null,
                filePath = mediaFile.filePath,
                fileName = mediaFile.fileName,
                archiveUri = mediaFile.archiveUri,
                pageCount = mediaFile.pageCount,
                firstPageUri = mediaFile.firstPageUri,
            )
        }
        val title = DownloadTitle(
            id = manga.id,
            kind = if (manga.isNovel) DownloadMediaKind.NOVEL else DownloadMediaKind.MANGA,
            title = manga.title,
            sourceId = manga.source,
            sourceName = source.name.ifBlank { manga.source.toString() },
            inLibrary = manga.favorite,
            cover = manga.asMangaCover(),
            count = entries.size,
            bytes = entries.sumOf { it.bytes },
            latestModifiedAt = entries.maxOfOrNull { it.modifiedAt } ?: 0L,
        )
        return DownloadTitleDetails(
            title = title,
            entries = entries,
            description = manga.description,
            genres = manga.genre.orEmpty(),
        )
    }

    private suspend fun animeWithSource(): Pair<Anime, AnimeSource>? {
        val anime = runCatching { animeRepository.getAnimeById(titleId) }.getOrNull() ?: return null
        val source = animeSourceManager.get(anime.source) ?: animeSourceManager.getOrStub(anime.source)
        return anime to source
    }

    private suspend fun mangaWithSource(): Pair<Manga, MangaSource>? {
        val manga = runCatching { mangaRepository.getMangaById(titleId) }.getOrNull() ?: return null
        val source = mangaSourceManager.get(manga.source) ?: mangaSourceManager.getOrStub(manga.source)
        return manga to source
    }

    fun deleteEntries(ids: Set<Long>) {
        if (ids.isEmpty()) return
        screenModelScope.launchIO {
            try {
                if (kind == DownloadMediaKind.ANIME) {
                    val (anime, source) = animeWithSource() ?: return@launchIO
                    val episodes = getEpisodesByAnimeId.await(anime.id).filter { it.id in ids }
                    if (episodes.isNotEmpty()) {
                        animeDownloadManager.deleteEpisodes(episodes, anime, source)
                    }
                } else {
                    val (manga, source) = mangaWithSource() ?: return@launchIO
                    val chapters = getChaptersByMangaId.await(manga.id).filter { it.id in ids }
                    if (chapters.isNotEmpty()) {
                        mangaDownloadManager.deleteChapters(chapters, manga, source)
                    }
                }
                delay(250)
                reload.tryEmit(Unit)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to delete downloaded entries" }
            }
        }
    }

    /**
     * Leaves each of [ids] with only the [keep] video, for converted episodes whose original was
     * kept.
     */
    fun keepVideos(ids: Set<Long>, keep: KeptVideo) {
        if (ids.isEmpty() || kind != DownloadMediaKind.ANIME) return
        screenModelScope.launchIO {
            try {
                val (anime, source) = animeWithSource() ?: return@launchIO
                val episodes = getEpisodesByAnimeId.await(anime.id).filter { it.id in ids }
                val (_, dirs) = animeDownloadProvider.findEpisodeDirs(episodes, anime, source)
                val kept = dirs.map { KeptOriginalVideo.keepOnly(it, keep) }.all { it }
                if (!kept) {
                    withUIContext {
                        Injekt.get<Application>().toast(TLMR.strings.downloads_keep_video_failed)
                    }
                }
                delay(250)
                reload.tryEmit(Unit)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to change kept videos" }
            }
        }
    }

    fun deleteAll() {
        screenModelScope.launchIO {
            try {
                if (kind == DownloadMediaKind.ANIME) {
                    val (anime, source) = animeWithSource() ?: return@launchIO
                    animeDownloadManager.deleteAnime(anime, source)
                } else {
                    val (manga, source) = mangaWithSource() ?: return@launchIO
                    mangaDownloadManager.deleteManga(manga, source)
                }
                delay(250)
                reload.tryEmit(Unit)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to delete downloaded title" }
            }
        }
    }

    fun setFinished(ids: Set<Long>, finished: Boolean) {
        if (ids.isEmpty()) return
        screenModelScope.launchIO {
            try {
                if (kind == DownloadMediaKind.ANIME) {
                    val (anime, _) = animeWithSource() ?: return@launchIO
                    val episodes = getEpisodesByAnimeId.await(anime.id).filter { it.id in ids }
                    if (episodes.isNotEmpty()) {
                        setSeenStatus.await(finished, *episodes.toTypedArray())
                    }
                } else {
                    val (manga, _) = mangaWithSource() ?: return@launchIO
                    val chapters = getChaptersByMangaId.await(manga.id).filter { it.id in ids }
                    if (chapters.isNotEmpty()) {
                        setReadStatus.await(finished, *chapters.toTypedArray())
                    }
                }
                reload.tryEmit(Unit)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to update downloaded entries" }
            }
        }
    }

    fun setBookmarked(ids: Set<Long>, bookmarked: Boolean) {
        if (ids.isEmpty()) return
        screenModelScope.launchIO {
            try {
                if (kind == DownloadMediaKind.ANIME) {
                    val (anime, _) = animeWithSource() ?: return@launchIO
                    val episodes = getEpisodesByAnimeId.await(anime.id).filter { it.id in ids }
                    if (episodes.isNotEmpty()) {
                        updateEpisode.awaitAll(
                            episodes.map { EpisodeUpdate(id = it.id, bookmark = bookmarked) },
                        )
                    }
                } else {
                    val (manga, _) = mangaWithSource() ?: return@launchIO
                    val chapters = getChaptersByMangaId.await(manga.id).filter { it.id in ids }
                    if (chapters.isNotEmpty()) {
                        updateChapter.awaitAll(
                            chapters.map { ChapterUpdate(id = it.id, bookmark = bookmarked) },
                        )
                    }
                }
                reload.tryEmit(Unit)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to update downloaded bookmarks" }
            }
        }
    }
}
