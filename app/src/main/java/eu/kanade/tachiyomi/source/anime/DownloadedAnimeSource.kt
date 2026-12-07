package eu.kanade.tachiyomi.source.anime

import android.app.Application
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.UnmeteredSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.source.manga.DownloadedSourceIds
import rx.Observable
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.entries.anime.interactor.GetLibraryAnime
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class DownloadedAnimeSource(
    private val getLibraryAnime: GetLibraryAnime = Injekt.get(),
    private val animeRepository: AnimeRepository = Injekt.get(),
    private val downloadManager: AnimeDownloadManager = Injekt.get(),
    private val context: Application = Injekt.get(),
) : AnimeCatalogueSource, UnmeteredSource {

    override val id: Long = DownloadedSourceIds.ANIME
    override val name: String = context.stringResource(AYMR.strings.label_downloaded_source)
    override val lang: String = "all"
    override val supportsLatest: Boolean = false

    override suspend fun getPopularAnime(page: Int): AnimesPage = getDownloaded(page)

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
        getDownloaded(page, query)

    override suspend fun getLatestUpdates(page: Int): AnimesPage = AnimesPage(emptyList(), false)

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getPopularAnime"))
    override fun fetchPopularAnime(page: Int): Observable<AnimesPage> = throw UnsupportedOperationException("Not used")

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getSearchAnime"))
    override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> =
        throw UnsupportedOperationException("Not used")

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getLatestUpdates"))
    override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> = throw UnsupportedOperationException("Not used")

    override fun getFilterList(): AnimeFilterList = AnimeFilterList()

    override suspend fun getAnimeDetails(anime: SAnime): SAnime = anime

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = emptyList()

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = emptyList()

    override suspend fun getVideoList(episode: SEpisode): List<Video> = emptyList()

    private suspend fun getDownloaded(page: Int, query: String = ""): AnimesPage {
        if (page > 1) return AnimesPage(emptyList(), false)
        val q = query.trim()
        // Library entries plus rows that left the library but still have files on disk.
        val library = getLibraryAnime.await().map { it.anime }
        val all = runCatching { animeRepository.getAllAnime() }.getOrDefault(emptyList())
        val animes = (library + all)
            .asSequence()
            .distinctBy { it.id }
            // Local anime are already exposed by the local source, not by downloads.
            .filter { it.source != LocalAnimeSource.ID }
            .filter { downloadManager.getDownloadCount(it) > 0 }
            .filter { q.isBlank() || it.title.contains(q, ignoreCase = true) }
            .distinctBy { it.id }
            .sortedBy { it.title.lowercase() }
            .map { it.toSAnime() }
            .toList()
        return AnimesPage(animes, false)
    }

    private fun Anime.toSAnime(): SAnime = SAnime.create().also {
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
