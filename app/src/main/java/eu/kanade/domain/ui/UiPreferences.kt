package eu.kanade.domain.ui

import eu.kanade.domain.ui.model.AppIcon
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ExploreSwipeMode
import eu.kanade.domain.ui.model.HistoryDesign
import eu.kanade.domain.ui.model.HomeFeedSort
import eu.kanade.domain.ui.model.HomeFeedStyle
import eu.kanade.domain.ui.model.HomeTabsMode
import eu.kanade.domain.ui.model.NavBarLabelMode
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.domain.ui.model.StandaloneHomeMode
import eu.kanade.domain.ui.model.StartScreen
import eu.kanade.domain.ui.model.TabletUiMode
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.domain.ui.model.UnifiedLibrarySectionStyle
import eu.kanade.domain.ui.model.UnifiedLibrarySwipeMode
import eu.kanade.domain.ui.model.UpdatesDesign
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.isDynamicColorAvailable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

class UiPreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun themeMode() = preferenceStore.getEnum("pref_theme_mode_key", ThemeMode.SYSTEM)

    fun appTheme() = preferenceStore.getEnum(
        "pref_app_theme",
        if (DeviceUtil.isDynamicColorAvailable) {
            AppTheme.MONET
        } else {
            AppTheme.DEFAULT
        },
    )

    fun themeDarkAmoled() = preferenceStore.getBoolean("pref_theme_dark_amoled_key", false)

    /** Custom accent (ARGB) overriding the selected theme's primary; 0 means the theme color. */
    fun appCustomPrimaryColor() = preferenceStore.getLong("pref_app_custom_primary_color", 0L)

    /** Custom text color (ARGB) overriding the selected theme's onSurface; 0 means the theme color. */
    fun appCustomTextColor() = preferenceStore.getLong("pref_app_custom_text_color", 0L)

    fun relativeTime() = preferenceStore.getBoolean("relative_time_v2", true)

    fun dateFormat() = preferenceStore.getString("app_date_format", "")

    fun tabletUiMode() = preferenceStore.getEnum("tablet_ui_mode", TabletUiMode.AUTOMATIC)

    fun startScreen() = preferenceStore.getEnum("start_screen", StartScreen.ANIME)

    // Cards shown per horizontal row/section in the new Home (host and standalone).
    fun newHomeItemsPerSection() = preferenceStore.getInt("pref_new_home_items_per_section", 6)
    fun newHomeCacheJson() = preferenceStore.getString("pref_new_home_cache_json", "")
    fun newHomeCacheTime() = preferenceStore.getLong("pref_new_home_cache_time", 0L)

    /** The Home feed can keep its classic layout or use the Nekoyomi editorial presentation. */
    fun homeFeedStyle() = preferenceStore.getEnum("pref_home_feed_style", HomeFeedStyle.CLASSIC)

    // New Home (host): independent source blocks for anime / manga / novel. Only the enabled ids
    // take part in the feed, and the CSV order decides which extension is tried first. These are
    // deliberately separate from migration/player fallback priorities.
    fun homeFeedSourceOrder(kind: String) = preferenceStore.getString("pref_home_feed_source_order_$kind", "")

    fun homeFeedDisabledSources(kind: String) = preferenceStore.getStringSet(
        "pref_home_feed_disabled_sources_$kind",
        emptySet(),
    )

    // Category filter/reorder state of the new Home. Until the user explicitly saves a set, only
    // DEFAULT_HOST_CATEGORIES are active; discovered categories are still offered but inactive.
    fun homeFeedBlockedCategories() = preferenceStore.getStringSet("pref_home_feed_blocked_categories", emptySet())

    fun homeFeedEnabledCategories() = preferenceStore.getStringSet("pref_home_feed_enabled_categories", emptySet())

    fun homeFeedCategoryOrder() = preferenceStore.getString("pref_home_feed_category_order", "")

    fun homeFeedSort() = preferenceStore.getEnum("pref_home_feed_sort", HomeFeedSort.NONE)

    // Featured hero of the new Home. The preview plays muted with the shared MPV engine, so it stays
    // off on mobile data unless the user opts in; the rotation only advances while it plays.
    fun homeHeroPreviewEnabled() = preferenceStore.getBoolean("pref_home_hero_preview_enabled", true)
    fun homeHeroPreviewMobileData() = preferenceStore.getBoolean("pref_home_hero_preview_mobile_data", false)
    fun homeHeroPreviewRotationSeconds() = preferenceStore.getInt("pref_home_hero_rotation_seconds", 60)
    fun homeHeroPreviewSound() = preferenceStore.getBoolean("pref_home_hero_preview_sound", true)
    fun homeHeroAutoScroll() = preferenceStore.getBoolean("pref_home_hero_auto_scroll", true)

    fun bottomNavTabs() = preferenceStore.getStringSet("bottom_nav_tabs", NavTab.DEFAULT)

    // Unified library: anime, manga and novels share one Library tab and are switched with a
    // horizontal swipe. The last visited section is restored on the next start.
    fun unifiedLibrary() = preferenceStore.getBoolean("pref_unified_library", false)

    // Reverses which swipe goes to the next/previous section in the unified library.
    fun unifiedLibraryInvertSwipe() =
        preferenceStore.getBoolean("pref_unified_library_invert_swipe", false)

    // What a horizontal swipe does inside the unified library (edge hand-off by default).
    fun unifiedLibrarySwipeMode() = preferenceStore.getEnum(
        "pref_unified_library_swipe_mode",
        UnifiedLibrarySwipeMode.EDGE,
    )

    // Buttons or a dropdown for choosing anime/manga/novels in the unified library.
    fun unifiedLibrarySectionStyle() = preferenceStore.getEnum(
        "pref_unified_library_section_style",
        UnifiedLibrarySectionStyle.CHIPS,
    )

    fun unifiedLibrarySection() = preferenceStore.getInt("pref_unified_library_section", 0)

    // Explore hosts the new Home feed and the optional standalone apps panel next to the usual
    // sources/extensions/migrate tabs. All of them can be turned off from Appearance.
    fun exploreShowNewHome() = preferenceStore.getBoolean("pref_explore_show_new_home", true)

    fun exploreShowStandaloneApps() =
        preferenceStore.getBoolean("pref_explore_show_standalone_apps", true)

    // Explore tabs hidden from its settings (Home and standalone apps keep their own preferences).
    fun exploreHiddenSections() = preferenceStore.getStringSet("pref_explore_hidden_sections", emptySet())

    // Order of the Explore tabs, as a comma-separated list of ExploreSection prefKeys.
    fun exploreOrder() = preferenceStore.getString("pref_explore_order", "")

    // ExploreSection prefKey opened by default when entering Explore.
    fun exploreDefaultSection() = preferenceStore.getString("pref_explore_default_section", "")

    fun exploreInvertSwipe() = preferenceStore.getBoolean("pref_explore_invert_swipe", false)

    // Library selection actions as a vertical list under the entries instead of the bottom bar row.
    fun libraryActionsAsList() = preferenceStore.getBoolean("pref_library_actions_as_list", false)

    // Explore groups sources, extensions and migrate into one tab each, swiping between anime,
    // manga and novels instead of showing nine separate tabs.
    fun exploreGroupMedia() = preferenceStore.getBoolean("pref_explore_group_media", false)

    // Material 3 multi-browse carousel for the Home horizontal sections; can be turned off to get
    // the classic flat row back.
    fun feedCarouselRows() = preferenceStore.getBoolean("pref_feed_carousel_rows", true)

    // What a horizontal swipe does inside a grouped Explore tab.
    fun exploreSwipeMode() = preferenceStore.getEnum(
        "pref_explore_swipe_mode",
        ExploreSwipeMode.MEDIA,
    )

    // Which Manga/Anime sub-tabs are shown (and the default) in Updates/History/Browse.
    fun homeTabsMode() = preferenceStore.getEnum("home_tabs_mode", HomeTabsMode.ALL)

    // Design of the History screen; SYSTEM_DEFAULT keeps the legacy history.
    fun historyDesign() = preferenceStore.getEnum("pref_history_design", HistoryDesign.COMPACT)

    // Design of the Updates screen; COMPACT keeps the classic list, DETAILED the day-grouped grid.
    fun updatesDesign() = preferenceStore.getEnum("pref_updates_design", UpdatesDesign.COMPACT)

    // Scope of a generated standalone app: the single extension it is built around.
    fun standaloneSourceId() = preferenceStore.getLong("standalone_source_id", -1L)

    fun standaloneKind() = preferenceStore.getString("standalone_kind", "")

    fun standaloneExtensionPkg() = preferenceStore.getString("standalone_extension_pkg", "")

    fun standaloneInstanceId() = preferenceStore.getString("standalone_instance_id", "")

    fun standaloneSyncAuthority() = preferenceStore.getString("standalone_sync_authority", "")

    fun standaloneDownloadsUri() = preferenceStore.getString("standalone_downloads_uri", "")

    // Two-way sync runs by itself; Home > Filtrar can switch it off in either app.
    fun standaloneAutoSync() = preferenceStore.getBoolean("standalone_auto_sync", true)

    // Which screen a generated standalone app opens on: its source feed or its library.
    fun standaloneHomeMode() = preferenceStore.getEnum("standalone_home_mode", StandaloneHomeMode.FEED)

    // SAF tree where generated standalone APKs are written.
    fun standaloneOutputUri() = preferenceStore.getString("standalone_output_uri", "")

    // Registry of generated APKs, so they can be installed/updated/opened from the same tab.
    fun standaloneApps() = preferenceStore.getObject(
        "standalone_apps",
        emptyList<GeneratedStandaloneApp>(),
        serializer = { json.encodeToString(generatedAppsSerializer, it) },
        deserializer = { json.decodeFromString(generatedAppsSerializer, it) },
    )

    private val generatedAppsSerializer = ListSerializer(GeneratedStandaloneApp.serializer())
    private val json = Json { ignoreUnknownKeys = true }

    // Order of the bottom nav tabs, as a comma-separated list of NavTab prefKeys. Empty = enum order.
    fun bottomNavOrder() = preferenceStore.getString("bottom_nav_order", "")

    fun bottomNavFloating() = preferenceStore.getBoolean("pref_bottom_nav_floating", true)

    // How the nav bar shows tab labels: hidden, beside the selected icon (pill), or below every icon.
    fun bottomNavLabelMode() = preferenceStore.getEnum("pref_bottom_nav_label_mode", NavBarLabelMode.HIDDEN)

    // Opacity of the floating nav bar, as a percentage (0 = fully translucent, 100 = solid).
    fun bottomNavFloatingAlpha() = preferenceStore.getInt("pref_bottom_nav_floating_alpha", 81)

    // Backdrop blur radius of the floating nav bar, in dp (0 = off / no blur).
    fun bottomNavFloatingBlur() = preferenceStore.getInt("pref_bottom_nav_floating_blur", 0)

    // Height of the floating nav bar, as a percentage of the default (100 = default).
    fun bottomNavFloatingHeight() = preferenceStore.getInt("pref_bottom_nav_floating_height", 100)

    // Size of the navigation bar icons, as a percentage (100 = default).
    fun bottomNavIconScale() = preferenceStore.getInt("pref_bottom_nav_icon_scale", 100)

    fun showDownloadSize() = preferenceStore.getBoolean("pref_show_download_size", false)

    fun appIcon() = preferenceStore.getEnum("app_icon", AppIcon.Default)

    // Blurred cover backdrop on the manga/anime entry screen (values as percentages / dp).
    fun entryBackdropOpacity() = preferenceStore.getInt("pref_entry_backdrop_opacity", 20)

    fun entryBackdropBlur() = preferenceStore.getInt("pref_entry_backdrop_blur", 4)

    fun entryBackdropDim() = preferenceStore.getInt("pref_entry_backdrop_dim", 0)

    companion object {
        fun dateFormat(format: String): DateTimeFormatter = when (format) {
            "" -> DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
            else -> DateTimeFormatter.ofPattern(format, Locale.getDefault())
        }
    }
}
