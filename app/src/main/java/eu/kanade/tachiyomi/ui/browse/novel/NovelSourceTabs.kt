package eu.kanade.tachiyomi.ui.browse.novel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.more.settings.screen.browse.NovelExtensionReposScreen
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.ui.browse.novel.plugin.NovelJsPluginsScreenModel
import eu.kanade.tachiyomi.ui.browse.novel.plugin.NovelPluginsExtensionsSection
import eu.kanade.tachiyomi.ui.browse.manga.extension.MangaExtensionsScreenModel
import eu.kanade.tachiyomi.ui.browse.manga.extension.mangaExtensionsTab
import eu.kanade.tachiyomi.ui.browse.manga.migration.sources.MigrateMangaSourceScreenModel
import eu.kanade.tachiyomi.ui.browse.manga.migration.sources.migrateMangaSourceTab
import eu.kanade.tachiyomi.ui.browse.manga.source.MangaSourcesScreenModel
import eu.kanade.tachiyomi.ui.browse.manga.source.mangaSourcesTab
import eu.kanade.tachiyomi.ui.browse.novel.plugin.NovelJsPluginsScreen
import eu.kanade.tachiyomi.ui.reader.loader.NovelSourceCompat
import kotlinx.collections.immutable.toImmutableList
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Browse tabs for novels. Novels are manga sources/extensions in the tsundoku / NovelSourcery format
 * (they implement the `NovelSource` marker), so these REUSE the exact manga source/extension screens
 * (identical UI) with a filter that keeps only novels.
 */

@Composable
fun Screen.novelSourcesTab(): TabContent {
    val screenModel = rememberScreenModel("novel-sources") {
        MangaSourcesScreenModel(sourceFilter = { NovelSourceCompat.isNovelSource(it.id) })
    }
    return mangaSourcesTab(screenModel, AYMR.strings.label_novel_sources, novelOnly = true)
}

@Composable
fun Screen.novelExtensionsTab(screenModel: MangaExtensionsScreenModel): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val pluginModel = rememberScreenModel("novel-js-extensions") { NovelJsPluginsScreenModel() }
    val pluginState by pluginModel.state.collectAsState()
    val extensionState by screenModel.state.collectAsState()
    val sourcePreferences = remember { Injekt.get<SourcePreferences>() }
    val enabledLanguages by sourcePreferences.enabledLanguages().changes()
        .collectAsState(initial = sourcePreferences.enabledLanguages().get())
    val tab = mangaExtensionsTab(
        extensionsScreenModel = screenModel,
        titleRes = AYMR.strings.label_novel_extensions,
        reposScreen = NovelExtensionReposScreen(),
        // The tab now carries its own search binding (see TabContent.onChangeSearchQuery), so the
        // novel search stays on the novel model regardless of tab position.
        searchEnabled = true,
        // Scope the language filter to novel extensions.
        novelOnly = true,
        extraContent = {
            NovelPluginsExtensionsSection(
                state = pluginState,
                searchQuery = extensionState.searchQuery.orEmpty(),
                enabledLanguages = enabledLanguages,
                onInstall = pluginModel::install,
                onUpdate = pluginModel::update,
                onUninstall = pluginModel::uninstall,
                onToggleEnabled = pluginModel::setEnabled,
                hasUpdate = pluginModel::hasUpdate,
                isEnabled = pluginModel::isEnabled,
            )
        },
    )
    return tab.copy(
        actions = (
            tab.actions + AppBar.OverflowAction(
                title = stringResource(AYMR.strings.novel_js_plugins),
                onClick = { navigator.push(NovelJsPluginsScreen()) },
            )
            ).toImmutableList(),
    )
}

@Composable
fun Screen.migrateNovelSourceTab(): TabContent {
    val screenModel = rememberScreenModel("novel-migrate") {
        MigrateMangaSourceScreenModel(sourceFilter = { NovelSourceCompat.isNovelSource(it.id) })
    }
    return migrateMangaSourceTab(screenModel, AYMR.strings.label_migration_novel)
}
