package eu.kanade.tachiyomi.source.manga

import android.app.Application
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.UnmeteredSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.entries.manga.interactor.GetNovelLibraryManga
import tachiyomi.domain.entries.manga.model.Manga
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.source.local.entries.novel.LocalNovelSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class DownloadedNovelSource(
    private val getNovelLibraryManga: GetNovelLibraryManga = Injekt.get(),
    private val mangaRepository: MangaRepository = Injekt.get(),
    private val downloadManager: MangaDownloadManager = Injekt.get(),
    private val context: Application = Injekt.get(),
) : CatalogueSource, UnmeteredSource {

    override val id: Long = DownloadedSourceIds.NOVEL
    override val name: String = context.stringResource(AYMR.strings.label_downloaded_source)
    override val lang: String = "all"
    override val supportsLatest: Boolean = false

    override suspend fun getPopularManga(page: Int): MangasPage = getDownloaded(page)

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
        getDownloaded(page, query)

    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(emptyList(), false)

    override fun getFilterList(): FilterList = FilterList()

    override suspend fun getMangaDetails(manga: SManga): SManga = manga

    override suspend fun getChapterList(manga: SManga): List<SChapter> = emptyList()

    override suspend fun getPageList(chapter: SChapter): List<Page> = emptyList()

    private suspend fun getDownloaded(page: Int, query: String = ""): MangasPage {
        if (page > 1) return MangasPage(emptyList(), false)
        val q = query.trim()
        // Library entries plus rows that left the library but still have files on disk.
        val library = getNovelLibraryManga.await().map { it.manga }
        val all = runCatching { mangaRepository.getAllManga() }.getOrDefault(emptyList())
        val mangas = (library + all)
            .asSequence()
            .distinctBy { it.id }
            .filter { it.isNovel }
            // Local novels are already exposed by the local novel source, not by downloads.
            .filter { it.source != LocalNovelSource.ID }
            .filter { downloadManager.getDownloadCount(it) > 0 }
            .filter { q.isBlank() || it.title.contains(q, ignoreCase = true) }
            .distinctBy { it.id }
            .sortedBy { it.title.lowercase() }
            .map { it.toSManga() }
            .toList()
        return MangasPage(mangas, false)
    }

    private fun Manga.toSManga(): SManga = SManga.create().also {
        it.url = "${DownloadedSourceIds.DOWNLOADED_URL_PREFIX}$id"
        it.title = title
        it.artist = artist
        it.author = author
        it.description = description
        it.genre = genre?.joinToString(", ")
        it.status = status.toInt()
        it.thumbnail_url = thumbnailUrl
        it.initialized = true
    }
}
