package eu.kanade.tachiyomi.source.anime

import eu.kanade.domain.items.episode.model.toSEpisode
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.ui.player.external.ExternalPlaybackStore
import okhttp3.Headers
import okhttp3.Request
import okhttp3.Response
import tachiyomi.domain.entries.anime.interactor.GetAnimeByUrlAndSourceId
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Pseudo-source for videos shared to ExtYomi from an Aniyomi fork, the browser or a file manager.
 *
 * It is not an extension and never appears in Browse. Its only job is to give the normal player a
 * real source, so shared URLs can use the complete player, be written to Anime History and be
 * downloaded with the existing download queue.
 */
class ExternalVideoSource : AnimeHttpSource() {

    companion object {
        // MD5("extyomi externo/other/1"), first 64 bits with the sign bit cleared: the same id
        // AnimeHttpSource generates from NAME/lang/versionId. History rows store it, so keep the
        // three inputs stable.
        const val ID = 8881530599269080698L
        const val NAME = "ExtYomi externo"
    }

    private val store: ExternalPlaybackStore by lazy { Injekt.get() }
    private val getAnimeByUrlAndSourceId: GetAnimeByUrlAndSourceId by lazy { Injekt.get() }
    private val getEpisodesByAnimeId: GetEpisodesByAnimeId by lazy { Injekt.get() }

    override val name: String = NAME
    override val lang: String = "other"
    override val baseUrl: String = "https://extyomi.local"
    override val supportsLatest: Boolean = false

    // The pseudo-source is never browsed; these keep the AnimeHttpSource contract satisfied.
    override suspend fun getPopularAnime(page: Int): AnimesPage = AnimesPage(emptyList(), false)

    override suspend fun getLatestUpdates(page: Int): AnimesPage = AnimesPage(emptyList(), false)

    override suspend fun getSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): AnimesPage = AnimesPage(emptyList(), false)

    override suspend fun getAnimeDetails(anime: SAnime): SAnime {
        val info = store.get(anime.url)
        return anime.apply {
            info?.title?.takeIf { it.isNotBlank() }?.let { title = it }
            initialized = true
        }
    }

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val dbAnime = getAnimeByUrlAndSourceId.await(anime.url, ID) ?: return emptyList()
        return getEpisodesByAnimeId.await(dbAnime.id).map { it.toSEpisode() }
    }

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = emptyList()

    /**
     * AnimeHttpSource declares hosterListParse, so EpisodeLoader's reflection path asks for the
     * hoster list instead of the video list. Return both from the same direct URL.
     */
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val videos = getVideoList(episode)
        return if (videos.isEmpty()) emptyList() else listOf(Hoster(NAME, NAME, videos))
    }

    override suspend fun getVideoList(episode: SEpisode): List<Video> {
        if (episode.url.isBlank()) return emptyList()
        val info = store.get(episode.url)
        val headers = runCatching {
            info?.headers
                ?.takeIf { it.isNotEmpty() }
                ?.let { list ->
                    Headers.Builder().apply {
                        list.forEach { add(it.name, it.value) }
                    }.build()
                }
        }.getOrNull()
        return listOf(
            Video(
                videoUrl = episode.url,
                videoTitle = info?.title?.takeIf { it.isNotBlank() } ?: episode.name,
                headers = headers,
                preferred = true,
                subtitleTracks = info?.subtitles.orEmpty().map { Track(it.url, it.lang) },
                audioTracks = info?.audio.orEmpty().map { Track(it.url, it.lang) },
                initialized = true,
            ),
        )
    }

    // Unused catalogue endpoints required by AnimeHttpSource.
    override fun popularAnimeRequest(page: Int): Request = Request.Builder().url(baseUrl).build()

    override fun popularAnimeParse(response: Response): AnimesPage = AnimesPage(emptyList(), false)

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request =
        Request.Builder().url(baseUrl).build()

    override fun searchAnimeParse(response: Response): AnimesPage = AnimesPage(emptyList(), false)

    override fun latestUpdatesRequest(page: Int): Request = Request.Builder().url(baseUrl).build()

    override fun latestUpdatesParse(response: Response): AnimesPage = AnimesPage(emptyList(), false)

    override fun animeDetailsParse(response: Response): SAnime = SAnime.create()

    override fun episodeListParse(response: Response): List<SEpisode> = emptyList()

    override fun episodeVideoParse(response: Response): SEpisode = SEpisode.create()

    override fun seasonListParse(response: Response): List<SAnime> = emptyList()

    override fun hosterListParse(response: Response): List<Hoster> = emptyList()

    override fun videoListParse(response: Response, hoster: Hoster): List<Video> = emptyList()

    override fun videoListParse(response: Response): List<Video> = emptyList()

    override fun videoUrlParse(response: Response): String = ""
}
