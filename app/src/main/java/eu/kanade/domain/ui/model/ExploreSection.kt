package eu.kanade.domain.ui.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.ui.graphics.vector.ImageVector
import dev.icerock.moko.resources.StringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR

/**
 * One customizable tab of Explore, either a grouped media section or an individual media tab.
 * The enum order is also the default tab order.
 */
enum class ExploreSection(
    val prefKey: String,
    val titleRes: StringResource,
    val icon: ImageVector,
) {
    Home("home", MR.strings.label_home, Icons.Outlined.Home),
    SourcesAnime("sources_anime", AYMR.strings.label_anime_sources, Icons.Outlined.TravelExplore),
    SourcesManga("sources_manga", AYMR.strings.label_manga_sources, Icons.Outlined.TravelExplore),
    SourcesNovel("sources_novel", AYMR.strings.label_novel_sources, Icons.Outlined.TravelExplore),
    ExtensionsAnime("extensions_anime", AYMR.strings.label_anime_extensions, Icons.Outlined.Extension),
    ExtensionsManga("extensions_manga", AYMR.strings.label_manga_extensions, Icons.Outlined.Extension),
    ExtensionsNovel("extensions_novel", AYMR.strings.label_novel_extensions, Icons.Outlined.Extension),
    MigrateAnime("migrate_anime", AYMR.strings.label_migration_anime, Icons.Outlined.SwapHoriz),
    MigrateManga("migrate_manga", AYMR.strings.label_migration_manga, Icons.Outlined.SwapHoriz),
    MigrateNovel("migrate_novel", AYMR.strings.label_migration_novel, Icons.Outlined.SwapHoriz),
    StandaloneApps("standalone_apps", MR.strings.label_standalone_apps, Icons.Outlined.Apps),
    ;

    /** Canonical media index (0 anime, 1 manga, 2 novel), or null for non-media sections. */
    val media: Int?
        get() = when (this) {
            SourcesAnime, ExtensionsAnime, MigrateAnime -> 0
            SourcesManga, ExtensionsManga, MigrateManga -> 1
            SourcesNovel, ExtensionsNovel, MigrateNovel -> 2
            Home, StandaloneApps -> null
        }

    /** Grouped tab that hosts this section, or null when it is a standalone tab. */
    val group: ExploreSectionGroup?
        get() = when (this) {
            SourcesAnime, SourcesManga, SourcesNovel -> ExploreSectionGroup.Sources
            ExtensionsAnime, ExtensionsManga, ExtensionsNovel -> ExploreSectionGroup.Extensions
            MigrateAnime, MigrateManga, MigrateNovel -> ExploreSectionGroup.Migrate
            Home, StandaloneApps -> null
        }
}

enum class ExploreSectionGroup(val titleRes: StringResource) {
    Sources(MR.strings.label_sources),
    Extensions(MR.strings.label_extensions),
    Migrate(MR.strings.label_migration),
}

/** All sections sorted by [order] (a comma-separated list of prefKeys); unknown ones keep enum order. */
fun orderedExploreSections(order: String): List<ExploreSection> {
    val keys = order.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    return ExploreSection.entries.sortedBy { section ->
        keys.indexOf(section.prefKey).let { if (it < 0) Int.MAX_VALUE else it }
    }
}

/** Whether [section] is enabled by the user's saved preferences, ignoring screen-specific limits. */
fun exploreSectionEnabled(
    section: ExploreSection,
    showNewHome: Boolean,
    showStandaloneApps: Boolean,
    hiddenSections: Set<String>,
): Boolean = when (section) {
    ExploreSection.Home -> showNewHome
    ExploreSection.StandaloneApps -> showStandaloneApps
    else -> section.prefKey !in hiddenSections
}

/**
 * Sections Explore can show right now, in the user's order. Home is skipped while it already has a
 * bottom-bar tab and standalone apps are skipped inside generated apps.
 */
fun visibleExploreSections(
    order: String,
    showNewHome: Boolean,
    showStandaloneApps: Boolean,
    hiddenSections: Set<String>,
    homeInBottomNav: Boolean,
    standalone: Boolean,
): List<ExploreSection> {
    return orderedExploreSections(order).filter { section ->
        when (section) {
            ExploreSection.Home -> showNewHome && !homeInBottomNav
            ExploreSection.StandaloneApps -> showStandaloneApps && !standalone
            else -> section.prefKey !in hiddenSections
        }
    }
}

/** The saved default section when still visible, otherwise the first visible section. */
fun resolveDefaultExploreSection(preferred: String, visible: List<ExploreSection>): ExploreSection? {
    return visible.firstOrNull { it.prefKey == preferred } ?: visible.firstOrNull()
}
