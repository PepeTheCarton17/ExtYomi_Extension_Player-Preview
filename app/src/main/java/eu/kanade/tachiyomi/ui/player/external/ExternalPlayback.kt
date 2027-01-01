package eu.kanade.tachiyomi.ui.player.external

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.source.anime.ExternalVideoSource
import eu.kanade.tachiyomi.ui.player.loader.HosterCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.anime.interactor.GetAnimeByUrlAndSourceId
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.anime.model.AnimeUpdate
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.items.episode.interactor.GetEpisodeByUrlAndAnimeId
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.items.episode.repository.EpisodeRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.FileInputStream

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
    val thumbnail: String? = null,
    val qualities: List<ExternalQuality> = emptyList(),
)

/** One video entry of a resolver playlist or mixed gallery post. */
data class ExternalPlaybackItem(
    val url: String,
    val title: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val audio: List<ExternalTrack> = emptyList(),
    val thumbnail: String? = null,
    val qualities: List<ExternalQuality> = emptyList(),
)

/** Maps a resolver playlist/gallery video entry to the playback pipeline input. */
fun ResolvedVideoItem.toPlaybackItem(): ExternalPlaybackItem = ExternalPlaybackItem(
    url = url,
    title = title,
    headers = headers,
    audio = audio,
    thumbnail = thumbnail,
    qualities = qualities,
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
        thumbnail: String? = null,
        qualities: List<ExternalQuality> = emptyList(),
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
                thumbnail = thumbnail,
                qualities = qualities,
            ),
        )
    }

    /**
     * Turns a resolver playlist (or the video entries of a mixed gallery post) into one hidden
     * anime whose episodes are the playlist entries. A single entry keeps the normal single-video
     * path so existing history entries and behavior are unchanged.
     */
    suspend fun preparePlaylist(
        sourceUrl: String,
        title: String?,
        items: List<ExternalPlaybackItem>,
    ): PreparedExternalPlayback? {
        val uniqueItems = items.filter { it.url.isNotBlank() }.distinctBy { it.url }
        if (uniqueItems.isEmpty()) return null
        if (uniqueItems.size == 1) {
            val item = uniqueItems.first()
            return prepareUrl(
                url = item.url,
                title = item.title?.takeIf { it.isNotBlank() } ?: title,
                headers = item.headers,
                audio = item.audio,
                sourceUrl = sourceUrl,
                thumbnail = item.thumbnail,
                qualities = item.qualities,
            )
        }

        val normalizedSource = ExternalUrlRouter.normalize(sourceUrl) ?: sourceUrl
        val baseTitle = title?.takeIf { it.isNotBlank() }
            ?: normalizedSource.toHttpUrlOrNull()?.host
            ?: normalizedSource.substringAfterLast('/').substringBefore('?').ifBlank { "Video externo" }
        val defaultCover = "android.resource://${app.packageName}/mipmap/ic_default_source"
        val cover = uniqueItems.firstNotNullOfOrNull { item ->
            item.thumbnail?.takeIf { isCoverUri(it) }
        } ?: defaultCover
        val now = System.currentTimeMillis()

        // Base entry keyed by the page URL so ExternalVideoSource.getAnimeDetails finds the
        // playlist title and cover for anime.url == normalizedSource.
        store.put(
            ExternalPlaybackInfo(
                url = normalizedSource,
                title = baseTitle,
                sharedAt = now,
                sourceUrl = normalizedSource,
                thumbnail = cover,
            ),
        )

        return try {
            val existingAnime = getAnimeByUrlAndSourceId.await(normalizedSource, ExternalVideoSource.ID)
            val anime = existingAnime ?: run {
                val created = Anime.create().copy(
                    source = ExternalVideoSource.ID,
                    url = normalizedSource,
                    title = baseTitle,
                    favorite = false,
                    dateAdded = now,
                    lastUpdate = now,
                    status = SAnime.UNKNOWN.toLong(),
                    thumbnailUrl = cover,
                    initialized = true,
                    lastModifiedAt = now,
                    version = 1,
                )
                val id = animeRepository.insertAnime(created)
                    ?: getAnimeByUrlAndSourceId.await(normalizedSource, ExternalVideoSource.ID)?.id
                    ?: return null
                created.copy(id = id)
            }
            if (existingAnime != null && existingAnime.thumbnailUrl != cover) {
                animeRepository.updateAnime(
                    AnimeUpdate(id = existingAnime.id, thumbnailUrl = cover),
                )
            }

            val episodes = arrayOfNulls<Episode>(uniqueItems.size)
            val missing = mutableListOf<Pair<Int, Episode>>()
            uniqueItems.forEachIndexed { index, item ->
                val itemTitle = item.title?.takeIf { it.isNotBlank() }
                val itemCover = item.thumbnail?.takeIf { isCoverUri(it) } ?: cover
                store.put(
                    ExternalPlaybackInfo(
                        url = item.url,
                        title = itemTitle ?: baseTitle,
                        headers = item.headers.map { ExternalHeader(it.key, it.value) },
                        audio = item.audio,
                        sharedAt = now,
                        sourceUrl = normalizedSource,
                        thumbnail = itemCover,
                        qualities = item.qualities,
                    ),
                )
                // The quality list may have changed after a resolver update or a new playlist.
                runCatching {
                    HosterCache.shared().invalidateEpisode(ExternalVideoSource.ID, item.url)
                }

                val existingEpisode = getEpisodeByUrlAndAnimeId.await(item.url, anime.id)
                if (existingEpisode != null) {
                    episodes[index] = existingEpisode
                } else {
                    missing += index to Episode.create().copy(
                        animeId = anime.id,
                        url = item.url,
                        name = itemTitle ?: "$baseTitle ${index + 1}",
                        dateFetch = now,
                        dateUpload = now,
                        episodeNumber = (index + 1).toDouble(),
                        sourceOrder = (index + 1).toLong(),
                        lastModifiedAt = now,
                        version = 1,
                    )
                }
            }
            if (missing.isNotEmpty()) {
                val inserted = episodeRepository.addAllEpisodes(missing.map { it.second })
                missing.forEachIndexed { position, (index, episode) ->
                    val saved = inserted.getOrNull(position)
                        ?: getEpisodeByUrlAndAnimeId.await(episode.url, anime.id)
                    if (saved != null) {
                        episodes[index] = saved
                    }
                }
            }
            val firstEpisode = episodes.firstNotNullOfOrNull { it } ?: return null
            PreparedExternalPlayback(
                animeId = anime.id,
                episodeId = firstEpisode.id,
                positionMs = null,
            )
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "External playback: could not create playlist entry" }
            null
        }
    }

    /**
     * Copies a shared content:// video (a temporary grant tied to the share activity) into
     * ExtYomi's cache while the stream descriptor opened by the share receiver is still valid.
     * Playback and history then no longer depend on a grant that Android revokes right away.
     */
    suspend fun copySharedContent(
        context: Context,
        uri: Uri,
        fileDescriptor: ParcelFileDescriptor?,
        mime: String?,
        displayName: String?,
    ): File? = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "shared_videos").apply { mkdirs() }
        val extension = displayName
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?.takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
            ?: mime
                ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                ?.takeIf { it.isNotBlank() }
            ?: "mp4"
        val file = File(directory, "shared_${System.currentTimeMillis()}.$extension")
        val temp = File(directory, "${file.name}.part")
        try {
            val input = if (fileDescriptor != null) {
                FileInputStream(fileDescriptor.fileDescriptor)
            } else {
                context.contentResolver.openInputStream(uri) ?: return@withContext null
            }
            input.use { source ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = source.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            file
        } catch (e: CancellationException) {
            runCatching { temp.delete() }
            runCatching { file.delete() }
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "External playback: could not copy shared content" }
            runCatching { temp.delete() }
            runCatching { file.delete() }
            null
        }
    }

    /** Saves a frame of a local video as a small JPEG cover for the history entry. */
    suspend fun sharedVideoThumbnail(context: Context, videoFile: File): File? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            val bitmap = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
                ?: return@withContext null
            val directory = File(context.filesDir, "shared_video_thumbs").apply { mkdirs() }
            val thumbnail = File(directory, "thumb_${videoFile.nameWithoutExtension}.jpg")
            thumbnail.outputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)
            }
            bitmap.recycle()
            thumbnail
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "External playback: could not extract video thumbnail" }
            null
        } finally {
            runCatching { retriever.release() }
        }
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
        val cover = request.thumbnail?.takeIf { isCoverUri(it) }
        val defaultCover = "android.resource://${app.packageName}/mipmap/ic_default_source"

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
                thumbnail = cover,
                qualities = request.qualities,
            ),
        )
        // The quality list may have changed after a resolver update or re-share of the same URL.
        runCatching {
            HosterCache.shared().invalidateEpisode(ExternalVideoSource.ID, request.url)
        }

        return try {
            val existingAnime = getAnimeByUrlAndSourceId.await(request.url, ExternalVideoSource.ID)
            val anime = existingAnime ?: run {
                val created = Anime.create().copy(
                    source = ExternalVideoSource.ID,
                    url = request.url,
                    title = title,
                    favorite = false,
                    dateAdded = now,
                    lastUpdate = now,
                    status = SAnime.UNKNOWN.toLong(),
                    thumbnailUrl = cover ?: defaultCover,
                    initialized = true,
                    lastModifiedAt = now,
                    version = 1,
                )
                val id = animeRepository.insertAnime(created)
                    ?: getAnimeByUrlAndSourceId.await(request.url, ExternalVideoSource.ID)?.id
                    ?: return null
                created.copy(id = id)
            }
            if (existingAnime != null && cover != null && existingAnime.thumbnailUrl != cover) {
                animeRepository.updateAnime(
                    AnimeUpdate(id = existingAnime.id, thumbnailUrl = cover),
                )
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

    private fun isCoverUri(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("file://") ||
            lower.startsWith("content://") ||
            lower.startsWith("android.resource://")
    }

    private fun looksLikeDirectMedia(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("content://") || lower.startsWith("file://")) return true
        val path = url.toHttpUrlOrNull()?.encodedPath?.lowercase() ?: lower
        return VIDEO_EXTENSIONS.any { path.endsWith(".$it") } ||
            AUDIO_EXTENSIONS.any { path.endsWith(".$it") } ||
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

    // External players put heterogeneous extras here (String or arrays of String/Uri), and there
    // is no type-safe Bundle getter that can inspect the stored type without a deprecated call.
    @Suppress("DEPRECATION")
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

    // "position" arrives as Int, Long or String depending on the external player.
    @Suppress("DEPRECATION")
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

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "weba", "wma",
    )
}
