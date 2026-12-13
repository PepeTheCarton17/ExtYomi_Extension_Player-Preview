package eu.kanade.tachiyomi.ui.player.external

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class ExternalUrlKind {
    VIDEO,
    IMAGE,
    EPUB,
    UNSUPPORTED,
}

/**
 * Classifies a URL typed or pasted into Home. It intentionally keeps the first version simple:
 * direct media is played/downloaded. Everything else is left to the generic resolver module; this
 * class never contains per-site names or rules.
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
        val path = runCatching { url.toHttpUrlOrNull()?.encodedPath?.lowercase() }.getOrNull()
            ?: lower.substringBefore('?').substringBefore('#')
        return when {
            path.endsWith(".epub") -> ExternalUrlKind.EPUB
            IMAGE_EXTENSIONS.any { path.endsWith(".$it") } -> ExternalUrlKind.IMAGE
            VIDEO_EXTENSIONS.any { path.endsWith(".$it") } ||
                path.contains(".m3u8") ||
                path.contains(".mpd") -> ExternalUrlKind.VIDEO
            else -> ExternalUrlKind.UNSUPPORTED
        }
    }
}
