package eu.kanade.domain.ui.model

import dev.icerock.moko.resources.StringResource
import tachiyomi.i18n.aniyomi.AYMR

/** How the unified library lets the user pick anime/manga/novels. */
enum class UnifiedLibrarySectionStyle(val titleRes: StringResource) {
    CHIPS(AYMR.strings.pref_unified_section_chips),
    DROPDOWN(AYMR.strings.pref_unified_section_dropdown),
}

/** What a horizontal swipe does in Explore's grouped tabs. */
enum class ExploreSwipeMode(
    val titleRes: StringResource,
    val summaryRes: StringResource,
) {
    MEDIA(AYMR.strings.pref_explore_swipe_media, AYMR.strings.pref_explore_swipe_media_summary),
    GROUP(AYMR.strings.pref_explore_swipe_group, AYMR.strings.pref_explore_swipe_group_summary),
}
