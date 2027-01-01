package tachiyomi.domain.updates.service

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.getEnum
import tachiyomi.domain.updates.model.CompactRowSize
import tachiyomi.domain.updates.model.CompactRowStyle
import tachiyomi.domain.updates.model.UpdatesQuickFilter

class UpdatesPreferences(
    preferenceStore: PreferenceStore,
) {

    val filterBookmarked: Preference<TriState> = preferenceStore.getEnum(
        "pref_filter_updates_bookmarked",
        TriState.DISABLED,
    )

    val filterExcludedScanlators: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_filter_updates_hide_excluded_scanlators",
        false,
    )

    val filterIncludedCategories: Preference<List<Long>> = preferenceStore.getObject(
        key = "pref_filter_updates_included_categories",
        defaultValue = emptyList(),
        serializer = { it.joinToString(",") },
        deserializer = { value ->
            value.split(",").mapNotNull { it.trim().toLongOrNull() }
        },
    )

    val filterExcludedCategories: Preference<List<Long>> = preferenceStore.getObject(
        key = "pref_filter_updates_excluded_categories",
        defaultValue = emptyList(),
        serializer = { it.joinToString(",") },
        deserializer = { value ->
            value.split(",").mapNotNull { it.trim().toLongOrNull() }
        },
    )

    val animeFilterBookmarked: Preference<TriState> = preferenceStore.getEnum(
        "pref_filter_updates_anime_bookmarked",
        TriState.DISABLED,
    )

    val animeFilterFillermarked: Preference<TriState> = preferenceStore.getEnum(
        "pref_filter_updates_anime_fillermarked",
        TriState.DISABLED,
    )

    val animeQuickFilter: Preference<UpdatesQuickFilter> = preferenceStore.getEnum(
        "pref_updates_anime_quick_filter",
        UpdatesQuickFilter.ALL,
    )

    val mangaQuickFilter: Preference<UpdatesQuickFilter> = preferenceStore.getEnum(
        "pref_updates_manga_quick_filter",
        UpdatesQuickFilter.ALL,
    )

    /** Columns of the detailed updates grid in portrait; 0 fits as many cells as the width allows. */
    val gridPortraitColumns: Preference<Int> = preferenceStore.getInt("pref_updates_grid_portrait_columns", 0)

    /** Columns of the detailed updates grid in landscape; 0 fits as many 120 dp cells as the width allows. */
    val gridLandscapeColumns: Preference<Int> = preferenceStore.getInt("pref_updates_grid_landscape_columns", 0)

    /** Size of the rows of the compact Updates design. */
    val compactRowSize: Preference<CompactRowSize> = preferenceStore.getEnum(
        "pref_updates_compact_size",
        CompactRowSize.SMALL,
    )

    /** How the rows of one day sit together in the compact Updates design. */
    val compactRowStyle: Preference<CompactRowStyle> = preferenceStore.getEnum(
        "pref_updates_compact_style",
        CompactRowStyle.JOINED,
    )

    /** Blurred cover behind each compact row. */
    val compactBlurredBackground: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_updates_compact_blur",
        false,
    )

    /** Whether compact rows show their cover on the left. */
    val compactShowCovers: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_updates_compact_covers",
        true,
    )

    /** Whether compact rows are laid out for screens that show genres. */
    val compactShowGenres: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_updates_compact_genres",
        true,
    )
}
