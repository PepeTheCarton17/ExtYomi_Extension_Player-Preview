package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.ui.player.PlayerViewModel.VideoTrack
import kotlinx.serialization.Serializable

/**
 * A subtitle or audio track the user picked, kept to pick the same one in later videos of the
 * source. Track ids and the numbering in names change between videos and reloads, so only the
 * name and language are kept.
 *
 * @property off the user turned the track type off.
 */
@Serializable
data class RememberedTrack(
    val name: String = "",
    val language: String? = null,
    val off: Boolean = false,
) {

    /**
     * The track in [tracks] that is the one remembered: same name, else the same name once
     * numbering is ignored, else the closest name among the tracks in the same language. A track
     * in another language never matches, whatever its name.
     *
     * @return null when no track is a safe match, or when the user turned the type [off].
     */
    fun findIn(tracks: List<VideoTrack>): VideoTrack? {
        if (off) return null
        val candidates = tracks.filter { track ->
            languageOf(track).let {
                it == null || language == null || it == language
            }
        }
        if (name.isNotBlank()) {
            candidates.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
        }

        val words = words(name)
        candidates.firstOrNull { words.isNotEmpty() && words(it.name) == words }?.let { return it }

        val sameLanguage = language?.let { lang -> candidates.filter { languageOf(it) == lang } }.orEmpty()
        return sameLanguage.maxByOrNull { similarity(words, words(it.name)) }
    }

    companion object {
        val OFF = RememberedTrack(off = true)

        fun of(track: VideoTrack): RememberedTrack =
            RememberedTrack(name = track.name, language = languageOf(track))

        private fun languageOf(track: VideoTrack): String? =
            normalizeLanguage(track.language) ?: normalizeLanguage(track.name)

        // "Spanish (Track 37 (SPA))" and "Spanish (Track 12 (SPA))" are the same track
        private val NUMBERING = Regex("""\btrack\b|\d+""", RegexOption.IGNORE_CASE)
        private val SEPARATORS = Regex("""[^\p{L}]+""")

        private val LANGUAGE_ALIASES = mapOf(
            "es" to "es",
            "spa" to "es",
            "spanish" to "es",
            "español" to "es",
            "latino" to "es",
            "castellano" to "es",
            "en" to "en",
            "eng" to "en",
            "english" to "en",
            "inglés" to "en",
            "ja" to "ja",
            "jpn" to "ja",
            "japanese" to "ja",
            "japonés" to "ja",
            "pt" to "pt",
            "por" to "pt",
            "portuguese" to "pt",
            "portugués" to "pt",
            "fr" to "fr",
            "fra" to "fr",
            "fre" to "fr",
            "french" to "fr",
            "francés" to "fr",
        )

        /** Normalises ISO 639 codes and English/Spanish language names to a short code. */
        private fun normalizeLanguage(raw: String?): String? {
            val value = raw?.lowercase()?.trim() ?: return null
            if (value.isBlank()) return null
            val direct = value.substringBefore('-').substringBefore(' ').trim()
            LANGUAGE_ALIASES[direct]?.let { return it }
            LANGUAGE_ALIASES.entries.firstOrNull { (alias, _) ->
                Regex("""\b${Regex.escape(alias)}\b""").containsMatchIn(value)
            }?.let { return it.value }
            return direct.takeIf { it.length in 2..3 }
        }

        private fun words(name: String): Set<String> =
            name.replace(NUMBERING, " ").lowercase().split(SEPARATORS).filter { it.isNotEmpty() }.toSet()

        private fun similarity(a: Set<String>, b: Set<String>): Float {
            val union = (a + b).size
            return if (union == 0) 0f else (a intersect b).size.toFloat() / union
        }
    }
}
