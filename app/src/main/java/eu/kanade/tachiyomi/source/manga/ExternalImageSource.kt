package eu.kanade.tachiyomi.source.manga

import eu.kanade.domain.items.chapter.model.toSChapter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Request
import okhttp3.Response
import tachiyomi.domain.entries.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.items.chapter.interactor.GetChaptersByMangaId
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Pseudo-source behind image URLs opened from More > Play URL. A single image becomes a one-page
 * manga chapter, so the normal reader (zoom, page save/share, history and downloads) is used.
 */
class ExternalImageSource : HttpSource() {

    companion object {
        // MD5("extyomi imagenes/other/1"), sign bit cleared, matching HttpSource.generateId().
        const val ID = 7950239862117458078L
        const val NAME = "ExtYomi imagenes"
    }

    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId by lazy { Injekt.get() }
    private val getChaptersByMangaId: GetChaptersByMangaId by lazy { Injekt.get() }

    override val name: String = NAME
    override val lang: String = "other"
    override val baseUrl: String = "https://extyomi.local"
    override val supportsLatest: Boolean = false

    override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(emptyList(), false)

    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(emptyList(), false)

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = MangasPage(emptyList(), false)

    override suspend fun getMangaDetails(manga: SManga): SManga = manga.apply { initialized = true }

    override suspend fun getChapterList(manga: SManga): List<SChapter> {
        val dbManga = getMangaByUrlAndSourceId.await(manga.url, ID) ?: return emptyList()
        return getChaptersByMangaId.await(dbManga.id).map { it.toSChapter() }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        if (chapter.url.isBlank()) return emptyList()
        return listOf(Page(index = 0, url = chapter.url, imageUrl = chapter.url))
    }

    // Catalogue stubs required by HttpSource; this source is never listed or searched.
    override fun popularMangaRequest(page: Int): Request = Request.Builder().url(baseUrl).build()

    override fun popularMangaParse(response: Response): MangasPage = MangasPage(emptyList(), false)

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request =
        Request.Builder().url(baseUrl).build()

    override fun searchMangaParse(response: Response): MangasPage = MangasPage(emptyList(), false)

    override fun latestUpdatesRequest(page: Int): Request = Request.Builder().url(baseUrl).build()

    override fun latestUpdatesParse(response: Response): MangasPage = MangasPage(emptyList(), false)

    override fun mangaDetailsParse(response: Response): SManga = SManga.create()

    override fun chapterListParse(response: Response): List<SChapter> = emptyList()

    override fun chapterPageParse(response: Response): SChapter = SChapter.create()

    override fun pageListParse(response: Response): List<Page> = emptyList()

    override fun imageUrlParse(response: Response): String = ""
}
