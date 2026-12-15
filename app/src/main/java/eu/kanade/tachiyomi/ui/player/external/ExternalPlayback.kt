package eu.kanade.tachiyomi.ui.player.external

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.source.anime.ExternalVideoSource
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.anime.interactor.GetAnimeByUrlAndSourceId
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.items.episode.interactor.GetEpisodeByUrlAndAnimeId
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.items.episode.repository.EpisodeRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** A video URL (and optional metadata) shared to ExtYomi by another app. */
data class ExternalPlaybackRequest(
    val url: String,
    val title: String?,
    val headers: List<ExternalHeader>,
    val subtitles: List<ExternalTrack>,
    val audio: List<ExternalTrack>,
    val positionSeconds: Long?,
    val mime: String?,
    val returnResult: Boolean,
    val sourceUrl: String? = null,
)

/** The normal-player ids created for a shared URL. */
data class PreparedExternalPlayback(
    val animeId: Long,
    val episodeId: Long,
    val positionMs: Long?,
)

/**
 * Turns an external ACTION_VIEW/ACTION_SEND into a real (but hidden) Anime + Episode pair, so the
 * existing PlayerActivity, History and download queue work without a second player.
 */
object ExternalPlayback {

    private val app: Application by lazy { Injekt.get() }
    private val store: ExternalPlaybackStore by lazy { Injekt.get() }
    private val getAnimeByUrlAndSourceId: GetAnimeByUrlAndSourceId by lazy { Injekt.get() }
    private val animeRepository: AnimeRepository by lazy { Injekt.get() }
    private val getEpisodeByUrlAndAnimeId: GetEpisodeByUrlAndAnimeId by lazy { Injekt.get() }
    private val episodeRepository: EpisodeRepository by lazy { Injekt.get() }

    /** Returns null for intents that are not an external video (deep links, mirrors, etc.). */
    fun fromIntent(intent: Intent): ExternalPlaybackRequest? {
        val action = intent.action ?: return null
        val stream = intent.getParcelableExtraCompat<Uri>(Intent.EXTRA_STREAM)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
        val data = intent.data

        var urlFromText = false
        val url = when {
            action == Intent.ACTION_VIEW -> data?.toString()
            stream != null && intent.type?.startsWith("video/") == true -> stream.toString()
            action == Intent.ACTION_SEND && !text.isNullOrBlank() -> {
                urlFromText = true
                firstUrl(text)
            }
            action == Intent.ACTION_SEND -> stream?.toString()
            else -> null
        }?.trim()?.takeIf { it.isNotBlank() } ?: return null

        if (!isSupportedUrl(url)) return null
        // A shared page link is not a direct stream (that needs the generic resolver module).
        // Only take text shares that point at a video file or manifest.
        if (urlFromText && !looksLikeDirectMedia(url)) return null

        val extras = intent.extras
        val headers = readHeaders(extras, intent.getStringExtra("http-header-fields"))
        val subtitles = readTracks(extras, "subs", "subs.name")
        val audio = readTracks(extras, "audio", "audio.name")
        // Aniyomi and its forks send seconds here, including for multi-hour videos.
        val position = readLongExtra(extras, "position")?.takeIf { it > 0 }
        val title = intent.getStringExtra("title")
            ?: intent.getStringExtra(Intent.EXTRA_TITLE)
            ?: stream?.lastPathSegment
            ?: data?.lastPathSegment
        return ExternalPlaybackRequest(
            url = url,
            title = title?.trim()?.takeIf { it.isNotBlank() },
            headers = headers,
            subtitles = subtitles,
            audio = audio,
            positionSeconds = position,
            mime = intent.type,
            // Aniyomi sets this explicitly; other senders may just launch us for result. Setting
            // it without a caller is harmless, so always return progress for external playback.
            returnResult = true,
            sourceUrl = url,
        )
    }

    /** Same pipeline as a shared URL, but for a link typed in Home. */
    suspend fun prepareUrl(
        url: String,
        title: String? = null,
        headers: Map<String, String> = emptyMap(),
        audio: List<ExternalTrack> = emptyList(),
        sourceUrl: String? = null,
    ): PreparedExternalPlayback? {
        val normalized = ExternalUrlRouter.normalize(url) ?: return null
        return prepare(
            ExternalPlaybackRequest(
                url = normalized,
                title = title,
                headers = headers.map { ExternalHeader(it.key, it.value) },
                subtitles = emptyList(),
                audio = audio,
                positionSeconds = null,
                mime = null,
                returnResult = false,
                sourceUrl = sourceUrl ?: normalized,
            ),
        )
    }

    /**
     * Stores the metadata and creates/reuses the hidden history entry. Runs on the caller's
     * coroutine; the DB interactors suspend on their own dispatchers.
     */
    suspend fun prepare(request: ExternalPlaybackRequest): PreparedExternalPlayback? {
        if (request.url.isBlank()) return null
        val fallbackTitle = request.url.toHttpUrlOrNull()?.host
            ?: request.url.substringAfterLast('/').substringBefore('?').ifBlank { "Video externo" }
        val title = request.title ?: fallbackTitle
        val now = System.currentTimeMillis()

        store.put(
            ExternalPlaybackInfo(
                url = request.url,
                title = title,
                headers = request.headers,
                subtitles = request.subtitles,
                audio = request.audio,
                positionSeconds = request.positionSeconds,
                mime = request.mime,
                sharedAt = now,
                sourceUrl = request.sourceUrl,
            ),
        )

        return try {
            val anime = getAnimeByUrlAndSourceId.await(request.url, ExternalVideoSource.ID)
                ?: run {
                    val created = Anime.create().copy(
                        source = ExternalVideoSource.ID,
                        url = request.url,
                        title = title,
                        favorite = false,
                        dateAdded = now,
                        lastUpdate = now,
                        status = SAnime.UNKNOWN.toLong(),
                        thumbnailUrl = "android.resource://${app.packageName}/mipmap/ic_default_source",
                        initialized = true,
                        lastModifiedAt = now,
                        version = 1,
                    )
                    val id = animeRepository.insertAnime(created)
                        ?: getAnimeByUrlAndSourceId.await(request.url, ExternalVideoSource.ID)?.id
                        ?: return null
                    created.copy(id = id)
                }

            val episode = getEpisodeByUrlAndAnimeId.await(request.url, anime.id)
                ?: run {
                    val inserted = episodeRepository.addAllEpisodes(
                        listOf(
                            Episode.create().copy(
                                animeId = anime.id,
                                url = request.url,
                                name = title,
                                dateFetch = now,
                                dateUpload = now,
                                episodeNumber = 1.0,
                                sourceOrder = 1,
                                lastModifiedAt = now,
                                version = 1,
                            ),
                        ),
                    ).firstOrNull()
                    inserted
                        ?: getEpisodeByUrlAndAnimeId.await(request.url, anime.id)
                        ?: return null
                }

            PreparedExternalPlayback(
                animeId = anime.id,
                episodeId = episode.id,
                positionMs = request.positionSeconds?.times(1_000),
            )
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "External playback: could not create history entry" }
            null
        }
    }

    private fun isSupportedUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("content://") ||
            lower.startsWith("file://")
    }

    private fun looksLikeDirectMedia(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("content://") || lower.startsWith("file://")) return true
        val path = url.toHttpUrlOrNull()?.encodedPath?.lowercase() ?: lower
        return VIDEO_EXTENSIONS.any { path.endsWith(".$it") } ||
            path.contains(".m3u8") ||
            path.contains(".mpd")
    }

    private fun firstUrl(text: String): String? {
        val match = URL_REGEX.find(text)?.value ?: return null
        return match.trimEnd(')', '.', ',', ';', ']', '}')
    }

    @Suppress("DEPRECATION")
    private fun readHeaders(extras: Bundle?, httpHeaderFields: String?): List<ExternalHeader> {
        val result = mutableListOf<ExternalHeader>()
        when (val raw = extras?.get("headers")) {
            is Bundle -> raw.keySet().forEach { key ->
                raw.getString(key)?.let { result += ExternalHeader(key, it) }
            }
            is Array<*> -> {
                val strings = raw.mapNotNull { it?.toString() }
                strings.chunked(2).forEach { pair ->
                    if (pair.size == 2) result += ExternalHeader(pair[0], pair[1])
                }
            }
            is String -> result += parseHeaderLines(raw)
        }
        httpHeaderFields?.let { result += parseHeaderLines(it) }
        return result.distinctBy { it.name.lowercase() to it.value }
    }

    private fun parseHeaderLines(raw: String): List<ExternalHeader> {
        return raw.lineSequence()
            .mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) {
                    null
                } else {
                    ExternalHeader(line.substring(0, separator).trim(), line.substring(separator + 1).trim())
                }
            }
            .filter { it.name.isNotBlank() && it.value.isNotBlank() }
            .toList()
    }

    private fun readTracks(extras: Bundle?, urlKey: String, nameKey: String): List<ExternalTrack> {
        val urls = when (val raw = extras?.get(urlKey)) {
            is Array<*> -> raw.mapNotNull { it?.toString() }
            is String -> listOf(raw)
            else -> emptyList()
        }
        val names = when (val raw = extras?.get(nameKey)) {
            is Array<*> -> raw.mapNotNull { it?.toString() }
            is String -> listOf(raw)
            else -> emptyList()
        }
        return urls.mapIndexedNotNull { index, url ->
            if (url.isBlank()) null else ExternalTrack(url, names.getOrNull(index) ?: "")
        }
    }

    private fun readLongExtra(extras: Bundle?, key: String): Long? {
        val value = extras?.get(key) ?: return null
        return when (value) {
            is Long -> value
            is Int -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private inline fun <reified T : android.os.Parcelable> Intent.getParcelableExtraCompat(
        key: String,
    ): T? {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(key, T::class.java)
        } else {
            getParcelableExtra(key) as? T
        }
    }

    private val URL_REGEX = Regex("""https?://[^\s<>"']+""")

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "flv", "ts", "m2ts", "mpd", "m3u8",
    )
}
