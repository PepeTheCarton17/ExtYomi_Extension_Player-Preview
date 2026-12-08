package eu.kanade.tachiyomi.ui.reader.translation

/**
 * Process-wide on-device translation for the novel viewer.
 *
 * The reader toggles it from the top bar and the text viewer asks it to translate each page in
 * place, so nothing covers the chapter title or the exit button while a translation runs.
 */
object NovelTranslationRuntime {

    /** Shared controller: keeps the ML Kit translator and the per-page cache alive across screens. */
    val controller = NovelTranslationController()

    @Volatile
    var enabled: Boolean = false
        private set

    @Volatile
    var language: NovelTranslationLanguage = NovelTranslationLanguage.ENGLISH

    /** Toggles translation and returns its new state. */
    fun toggle(): Boolean {
        enabled = !enabled
        return enabled
    }

    fun updateEnabled(value: Boolean) {
        enabled = value
    }

    fun updateLanguage(value: NovelTranslationLanguage) {
        language = value
    }
}
