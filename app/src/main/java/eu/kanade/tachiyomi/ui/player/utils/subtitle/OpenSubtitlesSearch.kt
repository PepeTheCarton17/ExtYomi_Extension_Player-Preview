package eu.kanade.tachiyomi.ui.player.utils.subtitle

import java.text.Normalizer

/** Pure title, season and relevance helpers for OpenSubtitles results. */
object OpenSubtitlesSearch {

    data class MatchInfo(
        val release: String? = null,
        val fileNames: List<String> = emptyList(),
        val parentTitle: String? = null,
        val featureTitle: String? = null,
        val movieName: String? = null,
        val language: String? = null,
        val seasonNumber: Int? = null,
        val episodeNumber: Int? = null,
    )

    private val PARENTHETICAL_SUFFIX = Regex("""\s*\([^)]*\)\s*$""")
    private val SEASON_WORD = Regex("""(?i)\bseason\s*\d{1,2}\b""")
    private val ORDINAL_SEASON = Regex("""(?i)\b\d{1,2}(?:st|nd|rd|th)\s+season\b""")
    private val TEMPORADA_WORD = Regex("""(?i)\btemporada\s*\d{1,2}\b""")
    private val PART_WORD = Regex("""(?i)\b(?:part|cour)\s*\d{1,2}\b""")
    private val SHORT_SEASON = Regex("""(?i)(?:^|\s)s\d{1,2}$""")
    private val SEASON_EXTRACT = listOf(
        Regex("""(?i)\bseason\s*(\d{1,2})\b"""),
        Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)\s+season\b"""),
        Regex("""(?i)\btemporada\s*(\d{1,2})\b"""),
        Regex("""(?i)\bs(\d{1,2})[\s._-]*e\d{1,4}\b"""),
    )
    private val SXXEYY = Regex("""(?i)\bs(\d{1,2})[\s._-]*e(\d{1,4})\b""")
    private val EPISODE_EXTRACT = Regex("""(?i)\b(?:episode|ep\.?|cap[ií]tulo)\s*#?(\d{1,4})\b""")
    private val TOKEN_SPLIT = Regex("""[^\p{L}\p{N}]+""")
    private val DIACRITICS = Regex("""\p{M}+""")
    private val SPACES = Regex("""\s+""")

    private val STOP_WORDS = setOf(
        "the", "a", "an", "of", "and", "or", "in", "on", "to", "is", "it",
        "no", "wa", "ga", "de", "la", "el", "los", "las", "un", "una", "y", "o", "del", "al",
    )

    fun cleanTitle(rawTitle: String): String {
        var value = rawTitle.trim()
        while (true) {
            val next = value.replace(PARENTHETICAL_SUFFIX, "").trim()
            if (next == value) break
            value = next
        }
        listOf(SEASON_WORD, ORDINAL_SEASON, TEMPORADA_WORD, PART_WORD, SHORT_SEASON)
            .forEach { value = it.replace(value, " ") }
        value = value.replace(SPACES, " ").trim(' ', '-', ':', ',', ';')
        return value.ifBlank { rawTitle.trim() }
    }

    /**
     * Returns the full cleaned title first, then the part before a colon (e.g. the franchise name
     * for "Frieren: Beyond Journey's End" or "Kimetsu no Yaiba: Yuukaku-hen").
     */
    fun titleVariants(rawTitle: String): List<String> {
        val cleaned = cleanTitle(rawTitle)
        val beforeColon = cleanTitle(rawTitle.substringBefore(':'))
        return listOf(cleaned, beforeColon)
            .map { it.trim() }
            .filter { it.length >= 3 }
            .distinctBy { it.lowercase() }
            .take(2)
    }

    fun parseSeason(rawTitle: String?, episodeName: String? = null): Int? {
        for (text in listOfNotNull(rawTitle, episodeName)) {
            for (pattern in SEASON_EXTRACT) {
                pattern.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    fun parseEpisode(rawTitle: String?, episodeName: String? = null): Int? {
        for (text in listOfNotNull(rawTitle, episodeName)) {
            SXXEYY.find(text)?.groupValues?.getOrNull(2)?.toIntOrNull()?.let { return it }
            EPISODE_EXTRACT.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    fun detectSeason(rawTitle: String, storedSeason: Double?, episodeName: String? = null): Int? {
        if (storedSeason != null && storedSeason > 0.0 && storedSeason <= 100.0) {
            val whole = storedSeason.toInt()
            if (storedSeason == whole.toDouble()) return whole
        }
        return parseSeason(rawTitle, episodeName)
    }

    fun tokens(text: String): Set<String> = normalize(text)
        .split(TOKEN_SPLIT)
        .filter { (it.length >= 2 || it == "x") && it !in STOP_WORDS }
        .toSet()

    /**
     * Returns null when the result does not match enough title tokens. Higher scores mean a better
     * title match, then season/episode match, then device language preference.
     */
    fun score(
        info: MatchInfo,
        queryTokens: Set<String>,
        languages: List<String>,
        wantedSeason: Int?,
        wantedEpisode: Int?,
    ): Int? {
        val candidateTokens = buildSet {
            addAll(tokens(info.release.orEmpty()))
            info.fileNames.forEach { addAll(tokens(it)) }
            addAll(tokens(info.parentTitle.orEmpty()))
            addAll(tokens(info.featureTitle.orEmpty()))
            addAll(tokens(info.movieName.orEmpty()))
        }
        val matched = queryTokens.count { it in candidateTokens }
        if (queryTokens.isNotEmpty()) {
            val needed = if (queryTokens.size <= 2) {
                queryTokens.size
            } else {
                // At least 60% of the title tokens must appear (rounded up).
                (queryTokens.size * 3 + 4) / 5
            }
            if (matched < needed) return null
        }

        var score = matched * 1000
        if (queryTokens.size > 1 && matched == queryTokens.size) score += 200
        val parentTokens = tokens(info.parentTitle.orEmpty())
        if (queryTokens.isNotEmpty()) {
            when {
                parentTokens == queryTokens -> score += 1000
                parentTokens.containsAll(queryTokens) -> score += 200
            }
        }

        val season = candidateSeason(info)
        if (wantedSeason != null && season != null) {
            score += if (season == wantedSeason) 600 else -600
        }
        val episode = candidateEpisode(info)
        if (wantedEpisode != null && episode != null) {
            score += if (episode == wantedEpisode) 300 else -300
        }

        val languageIndex = languages.indexOfFirst { it.equals(info.language, ignoreCase = true) }
        if (languageIndex >= 0) {
            score += (languages.size - languageIndex) * 500
        }
        return score
    }

    private fun candidateSeason(info: MatchInfo): Int? {
        parseSeason(info.release)?.let { return it }
        for (fileName in info.fileNames) {
            parseSeason(fileName)?.let { return it }
        }
        return info.seasonNumber
    }

    private fun candidateEpisode(info: MatchInfo): Int? {
        parseEpisode(info.release)?.let { return it }
        for (fileName in info.fileNames) {
            parseEpisode(fileName)?.let { return it }
        }
        return info.episodeNumber
    }

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return decomposed.replace(DIACRITICS, "").lowercase()
    }
}
