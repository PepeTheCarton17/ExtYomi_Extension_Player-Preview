package eu.kanade.tachiyomi.ui.player.external

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class ExternalUrlKind {
    YOUTUBE,
    VIDEO,
    IMAGE,
    UNSUPPORTED,
}

/**
 * Classifies a URL typed or pasted into Home. It intentionally keeps the first version simple:
 * direct media is played/downloaded, YouTube uses the WebView embed until the yt-dlp module exists,
 * and anything else asks for a direct link.
 */
object ExternalUrlRouter {

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "heic", "heif",
    )

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "flv", "ts", "m2ts", "mpd", "m3u8",
    )

    fun normalize(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return null
        val withScheme = when {
            trimmed.startsWith("http://", true) ||
                trimmed.startsWith("https://", true) ||
                trimmed.startsWith("content://", true) ||
                trimmed.startsWith("file://", true) -> trimmed
            trimmed.startsWith("www.", true) -> "https://$trimmed"
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> return null
        }
        return withScheme.takeIf { it.toHttpUrlOrNull() != null || !it.startsWith("https://") }
    }

    fun kind(url: String): ExternalUrlKind {
        val lower = url.lowercase()
        if (youtubeId(url) != null) return ExternalUrlKind.YOUTUBE
        val path = runCatching { url.toHttpUrlOrNull()?.encodedPath?.lowercase() }.getOrNull()
            ?: lower.substringBefore('?').substringBefore('#')
        return when {
            IMAGE_EXTENSIONS.any { path.endsWith(".$it") } -> ExternalUrlKind.IMAGE
            VIDEO_EXTENSIONS.any { path.endsWith(".$it") } ||
                path.contains(".m3u8") ||
                path.contains(".mpd") -> ExternalUrlKind.VIDEO
            else -> ExternalUrlKind.UNSUPPORTED
        }
    }

    /**
     * The embed page answers Error 153 in the app's WebView (the player requires a verified
     * embedding origin). The normal mobile watch page works without that restriction; it may show
     * YouTube ads until the yt-dlp module replaces it.
     */
    fun youtubeWatchUrl(url: String): String? {
        val id = youtubeId(url) ?: return null
        return "https://m.youtube.com/watch?v=$id"
    }

    private fun youtubeId(url: String): String? {
        val uri = runCatching { url.toHttpUrlOrNull() }.getOrNull() ?: return null
        return when (uri.host.lowercase()) {
            "youtu.be" -> uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() }
            "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com" -> {
                when (uri.pathSegments.firstOrNull()) {
                    "watch" -> uri.queryParameter("v")?.takeIf { it.isNotBlank() }
                    "shorts", "embed", "live" -> uri.pathSegments.getOrNull(1)?.takeIf { it.isNotBlank() }
                    else -> null
                }
            }
            else -> null
        }
    }
}
