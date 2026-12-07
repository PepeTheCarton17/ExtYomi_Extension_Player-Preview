package eu.kanade.domain.ui.model

/**
 * Controls which of the Manga/Anime/Novel sub-tabs are shown in the split home sections
 * (Updates, History) and their default selection.
 */
enum class HomeTabsMode {
    /** All tabs. */
    ALL,

    /** Anime and manga tabs. */
    ANIME_MANGA,

    /** Anime and novel tabs. */
    ANIME_NOVEL,

    /** Manga and novel tabs. */
    MANGA_NOVEL,

    /** Only the Anime tab. */
    ANIME_ONLY,

    /** Only the Manga tab. */
    MANGA_ONLY,

    // Legacy values kept for preference deserialization compatibility.
    /** @deprecated Legacy alias for [ALL]. */
    ANIME_FIRST,

    /** @deprecated Legacy alias for [ALL]. */
    MANGA_FIRST,
    ;

    val showAnime: Boolean get() = when (this) {
        MANGA_ONLY, MANGA_NOVEL -> false
        else -> true
    }

    val showManga: Boolean get() = when (this) {
        ANIME_ONLY, ANIME_NOVEL -> false
        else -> true
    }

    val showNovel: Boolean get() = when (this) {
        ALL, ANIME_NOVEL, MANGA_NOVEL, ANIME_FIRST, MANGA_FIRST -> true
        else -> false
    }

    /** Index to select first in the resulting tab list. */
    val defaultIndex: Int get() = if (this == MANGA_FIRST) 1 else 0
}
