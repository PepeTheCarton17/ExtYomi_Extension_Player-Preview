package eu.kanade.domain.ui.model

import dev.icerock.moko.resources.StringResource
import tachiyomi.i18n.aniyomi.AYMR

/**
 * How a horizontal swipe behaves inside the unified library.
 *
 * The section can always be changed from the chips at the top; this only decides what the gesture
 * itself does.
 */
enum class UnifiedLibrarySwipeMode(
    val titleRes: StringResource,
    val summaryRes: StringResource,
) {
    /** Categories first; at the first/last category the same drag moves to the next section. */
    EDGE(
        AYMR.strings.pref_unified_swipe_edge,
        AYMR.strings.pref_unified_swipe_edge_summary,
    ),

    /** The swipe always changes anime/manga/novels; categories are chosen in their tabs. */
    SECTION(
        AYMR.strings.pref_unified_swipe_section,
        AYMR.strings.pref_unified_swipe_section_summary,
    ),

    /** The swipe only moves through categories; the section is chosen at the top. */
    CATEGORY(
        AYMR.strings.pref_unified_swipe_category,
        AYMR.strings.pref_unified_swipe_category_summary,
    ),
}
