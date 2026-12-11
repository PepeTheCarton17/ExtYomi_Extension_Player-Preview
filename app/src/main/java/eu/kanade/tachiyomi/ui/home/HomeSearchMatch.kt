package eu.kanade.tachiyomi.ui.home

import java.text.Normalizer

/**
 * Forgiving title match for the Home's in-place search: direct substring or an ordered character
 * subsequence, with accents/case folded. "golku" matches "Goku"; "goku" matches "Dragon Ball Goku".
 */
internal fun fuzzyTitleMatch(title: String, query: String): Boolean {
    val needle = foldSearchText(query)
    if (needle.isEmpty()) return true
    val text = foldSearchText(title)
    if (text.contains(needle)) return true
    var index = 0
    for (character in text) {
        if (character == needle[index]) {
            index++
            if (index == needle.length) return true
        }
    }
    return false
}

private fun foldSearchText(value: String): String =
    Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
        .replace(SEARCH_DIACRITICS, "")
        .trim()

private val SEARCH_DIACRITICS = Regex("\\p{M}+")
