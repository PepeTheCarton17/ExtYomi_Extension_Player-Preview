package eu.kanade.tachiyomi.data.home

import eu.kanade.domain.ui.model.ContentFormat
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * Optional content-format hook for the new Home.
 *
 * Extension authors can opt in by exposing either
 * `fun getContentFormats(): Collection<String>` or a public `contentFormats` field on the source
 * (strings such as "MOVIE", "MANHWA", "WEBTOON", "LIGHT_NOVEL"). Nothing is required: when the hook
 * is absent we infer the format from AniList's value and from genre/filter names. See
 * `docs/HOME_FEED_FORMATS.md`.
 */
object HomeFeedFormatMetadata {

    fun detect(
        source: Any?,
        genres: List<String>,
        apiFormat: String,
    ): Set<ContentFormat> = buildSet {
        declaredFormats(source).mapNotNull(::parse).forEach(::add)
        parse(apiFormat)?.let(::add)
        genres.mapNotNull(::parse).forEach(::add)
    }

    fun isMovie(formats: Set<ContentFormat>) = ContentFormat.MOVIE in formats

    fun isSeries(formats: Set<ContentFormat>) = ContentFormat.SERIES in formats

    /** Reads the opt-in hook without making the host depend on any new extension interface. */
    private fun declaredFormats(source: Any?): Set<String> {
        if (source == null) return emptySet()
        val values = runCatching {
            source.javaClass.methods.firstOrNull {
                it.name == "getContentFormats" && it.parameterCount == 0
            }?.invoke(source)
        }.onFailure { error ->
            logcat(LogPriority.WARN, error) { "Home format hook failed on ${source.javaClass.simpleName}" }
        }.getOrNull() ?: runCatching {
            source.javaClass.getField("contentFormats").get(source)
        }.getOrNull() ?: return emptySet()

        return when (values) {
            is Collection<*> -> values.mapNotNull { it?.toString() }.toSet()
            is Array<*> -> values.mapNotNull { it?.toString() }.toSet()
            is String -> values.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }.toSet()
            else -> emptySet()
        }
    }

    private fun parse(raw: String): ContentFormat? {
        val value = normalized(raw)
        if (value.isEmpty()) return null
        return when {
            value == "movie" ||
                value == "movies" ||
                value == "film" ||
                value == "films" ||
                value == "cine" ||
                value == "pelicula" ||
                value == "peliculas" ||
                value.contains("movie") ||
                value.contains("pelicula") ||
                value.contains("film") ->
                ContentFormat.MOVIE

            value == "tv" ||
                value == "tv short" ||
                value == "ona" ||
                value == "serie" ||
                value == "series" ||
                value == "programa" ||
                value == "programas" ||
                value.contains("serie") ||
                value.contains("tv show") -> ContentFormat.SERIES

            value.contains("webtoon") -> ContentFormat.WEBTOON
            value.contains("webnovel") -> ContentFormat.WEBNOVEL
            value.contains("light novel") -> ContentFormat.LIGHT_NOVEL
            value == "manhwa" -> ContentFormat.MANHWA
            value == "comic" -> ContentFormat.COMIC
            value == "manga" -> ContentFormat.MANGA
            value == "anime" -> ContentFormat.ANIME
            else -> null
        }
    }

    private fun normalized(raw: String): String =
        java.text.Normalizer.normalize(raw.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .replace(NON_ALPHANUMERIC, " ")
            .trim()
}

private val COMBINING_MARKS = Regex("\\p{M}+")
private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")
