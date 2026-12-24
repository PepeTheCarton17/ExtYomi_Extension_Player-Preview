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
        sourceNameHints(source).mapNotNull(::parseSourceName).forEach(::add)
        parse(apiFormat)?.let(::add)
        genres.mapNotNull(::parse).forEach(::add)
    }

    /** Formats inferred from an extension/source display name when no source object is at hand. */
    fun detectName(name: String): Set<ContentFormat> {
        val format = name.takeIf { it.isNotBlank() }?.let(::parseSourceName) ?: return emptySet()
        return setOf(format)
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

    private fun sourceNameHints(source: Any?): List<String> {
        if (source == null) return emptyList()
        val declaredName = runCatching {
            source.javaClass.methods.firstOrNull {
                it.name == "getName" && it.parameterCount == 0
            }?.invoke(source) as? String
        }.getOrNull()
        return listOfNotNull(declaredName?.takeIf { it.isNotBlank() }, source.javaClass.simpleName)
    }

    private fun parse(raw: String): ContentFormat? {
        val value = normalized(raw)
        if (value.isEmpty()) return null
        return when {
            value in MOVIE_WORDS || MOVIE_HINTS.any { it in value } -> ContentFormat.MOVIE
            value in SERIES_WORDS || SERIES_HINTS.any { it in value } -> ContentFormat.SERIES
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

    /**
     * Source display names in the wild use site names rather than clean format words. Keep the
     * general genre parser strict (Drama is a genre, not a series marker) and add name-only hints here.
     */
    private fun parseSourceName(raw: String): ContentFormat? {
        val value = normalized(raw)
        if (value.isEmpty()) return null
        if ("drama" in value || "kisskh" in value) return ContentFormat.SERIES
        if (value in MOVIE_NAME_HINTS || MOVIE_NAME_HINTS.any { it in value }) return ContentFormat.MOVIE
        return parse(value)
    }

    private fun normalized(raw: String): String =
        java.text.Normalizer.normalize(raw.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .replace(NON_ALPHANUMERIC, " ")
            .trim()
}

private val COMBINING_MARKS = Regex("\\p{M}+")
private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")

private val MOVIE_WORDS = setOf("movie", "movies", "film", "films", "cine", "pelicula", "peliculas")
private val MOVIE_HINTS = listOf("movie", "pelicula", "pelis", "film", "cine")
private val MOVIE_NAME_HINTS = listOf(
    "porn",
    "xvideos",
    "xnxx",
    "missav",
    "supjav",
)
private val SERIES_WORDS = setOf(
    "tv",
    "tv short",
    "ona",
    "serie",
    "series",
    "programa",
    "programas",
    "tv show",
)
private val SERIES_HINTS = listOf("serie", "tv show", "tv")
