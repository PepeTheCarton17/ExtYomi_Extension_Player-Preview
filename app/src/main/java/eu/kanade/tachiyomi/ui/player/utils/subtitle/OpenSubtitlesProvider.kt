package eu.kanade.tachiyomi.ui.player.utils.subtitle

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.jsonMime
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy

/**
 * [SubtitleProvider] backed by the OpenSubtitles.com REST API
 * (https://api.opensubtitles.com/api/v1).
 *
 * Search is anonymous (only the [API_KEY] + [USER_AGENT] headers are required). Downloading goes
 * through the `/download` endpoint which, for a consumer with "anonymous downloads" enabled, works
 * without a user login up to the consumer's daily quota. See [API_KEY].
 */
class OpenSubtitlesProvider(
    private val client: OkHttpClient = Injekt.get<NetworkHelper>().client,
) : SubtitleProvider {

    private val json: Json by injectLazy()

    private fun headers(withBody: Boolean): Headers = Headers.Builder().apply {
        add("Api-Key", API_KEY)
        // OpenSubtitles requires an app-identifying User-Agent ("<name> vX"). Also send it as
        // X-User-Agent in case a network interceptor overrides the standard header.
        add("User-Agent", USER_AGENT)
        add("X-User-Agent", USER_AGENT)
        add("Accept", "application/json")
        if (withBody) add("Content-Type", "application/json")
    }.build()

    override suspend fun search(
        query: String,
        languages: List<String>,
        season: Int?,
        episode: Int?,
    ): List<RemoteSubtitle> {
        val trimmedQuery = query.trim()
        // The API rejects queries shorter than three characters with HTTP 400.
        if (trimmedQuery.length < MIN_QUERY_LENGTH) return emptyList()
        val variants = OpenSubtitlesSearch.titleVariants(trimmedQuery)
        if (variants.isEmpty()) return emptyList()
        // A season explicitly typed in the dialog title overrides the one inferred from the anime.
        val wantedSeason = OpenSubtitlesSearch.parseSeason(trimmedQuery) ?: season
        val attempts = buildList {
            variants.forEach { variant ->
                if (wantedSeason != null) add(SearchAttempt(variant, wantedSeason))
                add(SearchAttempt(variant, null))
            }
        }.distinctBy { it.query.lowercase() to it.season }

        val scored = LinkedHashMap<Int, ScoredSubtitle>()
        for (attempt in attempts) {
            val response = fetchSearch(attempt.query, languages, attempt.season, episode)
            val queryTokens = OpenSubtitlesSearch.tokens(attempt.query)
            response.data.forEach { item ->
                val parsed = parseItem(item) ?: return@forEach
                val score = OpenSubtitlesSearch.score(
                    info = parsed.matchInfo,
                    queryTokens = queryTokens,
                    languages = languages,
                    wantedSeason = wantedSeason,
                    wantedEpisode = episode,
                ) ?: return@forEach
                val existing = scored[parsed.subtitle.fileId]
                if (existing == null || score > existing.score) {
                    scored[parsed.subtitle.fileId] = ScoredSubtitle(parsed.subtitle, score)
                }
            }
            if (scored.size >= MIN_RESULTS_BEFORE_STOPPING) break
        }

        return scored.values
            .sortedWith(
                compareByDescending<ScoredSubtitle> { it.score }
                    .thenByDescending { it.subtitle.downloads },
            )
            .take(MAX_RESULTS)
            .map { it.subtitle }
    }

    override suspend fun searchByDownloads(
        query: String,
        languages: List<String>,
        season: Int?,
        episode: Int?,
    ): List<RemoteSubtitle> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.length < MIN_QUERY_LENGTH) return emptyList()
        return fetchSearch(trimmedQuery, languages, season, episode)
            .data
            .mapNotNull { parseItem(it)?.subtitle }
            .sortedByDescending { it.downloads }
    }

    private suspend fun fetchSearch(
        query: String,
        languages: List<String>,
        season: Int?,
        episode: Int?,
    ): SearchResponse {
        val url = searchUrl(query, languages, season, episode)
        return with(json) {
            client.newCall(GET(url, headers(withBody = false)))
                .awaitSuccess()
                .parseAs<SearchResponse>(json)
        }
    }

    override suspend fun download(subtitle: RemoteSubtitle): ByteArray {
        val payload = buildJsonObject { put("file_id", subtitle.fileId) }
            .toString()
            .toRequestBody(jsonMime)

        val download = with(json) {
            client.newCall(POST("$API_URL/download", headers(withBody = true), body = payload))
                .awaitSuccess()
                .parseAs<DownloadResponse>(json)
        }
        val link = download.link?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException(
                "OpenSubtitles download failed: ${download.message ?: "no link returned"}",
            )

        // The link points to the plain (already decompressed) subtitle file.
        return client.newCall(GET(link)).awaitSuccess().body.byteStream().use { it.readBytes() }
    }

    private fun parseItem(item: SubtitleItem): ParsedSubtitle? {
        val attributes = item.attributes ?: return null
        val file = attributes.files.firstOrNull() ?: return null
        val release = attributes.release?.takeIf { it.isNotBlank() }
        val name = file.fileName?.takeIf { it.isNotBlank() }
            ?: release
            ?: "subtitle"
        val extension = name.substringAfterLast('.', "").lowercase()
            .takeIf { it in SUBTITLE_EXTENSIONS }
            ?: "srt"
        val details = attributes.featureDetails
        val season = OpenSubtitlesSearch.parseSeason(release)
            ?: attributes.files.firstNotNullOfOrNull { OpenSubtitlesSearch.parseSeason(it.fileName) }
            ?: details?.seasonNumber
        val episode = OpenSubtitlesSearch.parseEpisode(release)
            ?: attributes.files.firstNotNullOfOrNull { OpenSubtitlesSearch.parseEpisode(it.fileName) }
            ?: details?.episodeNumber
        val subtitle = RemoteSubtitle(
            fileName = name,
            language = attributes.language?.uppercase().orEmpty(),
            languageCode = attributes.language.orEmpty(),
            downloads = attributes.downloadCount,
            release = attributes.release.orEmpty(),
            format = extension,
            fileId = file.fileId,
            season = season,
            episode = episode,
        )
        val matchInfo = OpenSubtitlesSearch.MatchInfo(
            release = attributes.release,
            fileNames = attributes.files.mapNotNull { it.fileName },
            parentTitle = details?.parentTitle,
            featureTitle = details?.title,
            movieName = details?.movieName,
            language = attributes.language,
            seasonNumber = season,
            episodeNumber = episode,
        )
        return ParsedSubtitle(subtitle, matchInfo)
    }

    private data class SearchAttempt(val query: String, val season: Int?)

    private data class ScoredSubtitle(val subtitle: RemoteSubtitle, val score: Int)

    private data class ParsedSubtitle(
        val subtitle: RemoteSubtitle,
        val matchInfo: OpenSubtitlesSearch.MatchInfo,
    )

    @Serializable
    private data class SearchResponse(
        val data: List<SubtitleItem> = emptyList(),
    )

    @Serializable
    private data class SubtitleItem(
        val attributes: Attributes? = null,
    )

    @Serializable
    private data class Attributes(
        val language: String? = null,
        @SerialName("download_count") val downloadCount: Int = 0,
        val release: String? = null,
        val files: List<SubtitleFile> = emptyList(),
        @SerialName("feature_details") val featureDetails: FeatureDetails? = null,
    )

    @Serializable
    private data class FeatureDetails(
        @SerialName("parent_title") val parentTitle: String? = null,
        val title: String? = null,
        @SerialName("movie_name") val movieName: String? = null,
        @SerialName("season_number") val seasonNumber: Int? = null,
        @SerialName("episode_number") val episodeNumber: Int? = null,
    )

    @Serializable
    private data class SubtitleFile(
        @SerialName("file_id") val fileId: Int,
        @SerialName("file_name") val fileName: String? = null,
    )

    @Serializable
    private data class DownloadResponse(
        val link: String? = null,
        @SerialName("file_name") val fileName: String? = null,
        val remaining: Int? = null,
        val message: String? = null,
    )

    companion object {
        private const val API_URL = "https://api.opensubtitles.com/api/v1"
        private const val MIN_QUERY_LENGTH = 3
        private const val MIN_RESULTS_BEFORE_STOPPING = 3
        private const val MAX_RESULTS = 50
        private const val MAX_PER_PAGE = 100
        private val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub")

        /**
         * Builds the already-canonical API URL (sorted query parameters, lowercase query) so
         * OpenSubtitles answers directly instead of redirecting with HTTP 301.
         */
        internal fun searchUrl(
            query: String,
            languages: List<String>,
            season: Int?,
            episode: Int?,
        ): String {
            val langParam = languages.map { it.lowercase() }.distinct().sorted().joinToString(",")
            val builder = "$API_URL/subtitles".toHttpUrl().newBuilder()
            if (episode != null) builder.addQueryParameter("episode_number", episode.toString())
            if (langParam.isNotBlank()) builder.addQueryParameter("languages", langParam)
            builder.addQueryParameter("per_page", MAX_PER_PAGE.toString())
            builder.addQueryParameter("query", query.trim().lowercase())
            if (season != null) builder.addQueryParameter("season_number", season.toString())
            return builder.build().toString()
        }

        // Public consumer api-key registered for Nekoyomi on opensubtitles.com. It only identifies
        // the app for rate limiting (not a secret); downloads count against each user's daily quota.
        private const val API_KEY = "s1RnR3VUaJwLQrZP7nGq2l20NJLPA1eO"
        private const val USER_AGENT = "Nekoyomi v0.19.1"
    }
}
