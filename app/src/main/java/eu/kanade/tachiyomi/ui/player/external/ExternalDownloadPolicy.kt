package eu.kanade.tachiyomi.ui.player.external

import java.net.URI

/**
 * Decides how an episode of [ExternalVideoSource][eu.kanade.tachiyomi.source.anime.ExternalVideoSource]
 * should be downloaded. Local files shared to ExtYomi and direct media links must not go through
 * URL Module; only media extracted from a web page needs the resolver.
 */
object ExternalDownloadPolicy {

    private val DIRECT_MEDIA_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "flv", "ts", "m2ts", "mpd", "m3u8",
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "weba", "wma",
    )

    fun requiresResolverDownload(episodeUrl: String, sourceUrl: String?): Boolean {
        val page = sourceUrl?.trim().orEmpty()
        if (!page.startsWith("http://", ignoreCase = true) &&
            !page.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        if (looksLikeDirectMedia(page)) return false
        if (page == episodeUrl.trim() && looksLikeDirectMedia(episodeUrl)) return false
        return true
    }

    /** Returns the filesystem path of a shared local video, or null for non-file URLs. */
    fun localMediaPath(episodeUrl: String): String? {
        val url = episodeUrl.trim()
        if (!url.startsWith("file://", ignoreCase = true)) return null
        return runCatching { URI(url).path }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: url.substring(7).takeIf { it.isNotBlank() }
    }

    private fun looksLikeDirectMedia(url: String): Boolean {
        val path = runCatching { URI(url.trim()).rawPath }
            .getOrNull()
            ?.lowercase()
            ?: url.trim().lowercase().substringBefore('?').substringBefore('#')
        return DIRECT_MEDIA_EXTENSIONS.any { path.endsWith(".$it") } ||
            path.contains(".m3u8") ||
            path.contains(".mpd")
    }
}
