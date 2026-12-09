package eu.kanade.tachiyomi.ui.reader.tts

import java.util.Locale

/**
 * Resolves the language a novel should be read in.
 *
 * The preference can be an explicit BCP-47/ISO code or `"auto"`. For `"auto"` the displayed text
 * wins: when inline translation is on, that is the translation target; otherwise the source
 * language and finally the system locale are used. This keeps read-aloud in the same language as
 * the text on screen instead of the original source language.
 */
internal object NovelTtsLanguage {

    fun resolve(override: String, displayed: String, source: String, system: String): String =
        sequenceOf(override, displayed, source, system)
            .map(String::trim)
            .firstOrNull { it.isNotBlank() && it !in setOf("auto", "all", "other") }
            .orEmpty()

    fun availableLocales(displayLocale: Locale): List<Locale> = Locale.getAvailableLocales()
        .filter { it.language.isNotBlank() && it.language != "und" }
        .distinctBy(Locale::toLanguageTag)
        .sortedBy { it.getDisplayName(displayLocale) }
}
