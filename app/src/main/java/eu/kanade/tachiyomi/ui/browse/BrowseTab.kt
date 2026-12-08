package eu.kanade.tachiyomi.ui.browse

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.components.TabbedScreen
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.browse.anime.extension.AnimeExtensionsScreenModel
import eu.kanade.tachiyomi.ui.browse.anime.extension.animeExtensionsTab
import eu.kanade.tachiyomi.ui.browse.anime.migration.sources.migrateAnimeSourceTab
import eu.kanade.tachiyomi.ui.browse.anime.source.animeSourcesTab
import eu.kanade.tachiyomi.ui.browse.anime.source.globalsearch.GlobalAnimeSearchScreen
import eu.kanade.tachiyomi.ui.browse.manga.extension.MangaExtensionsScreenModel
import eu.kanade.tachiyomi.ui.browse.manga.extension.mangaExtensionsTab
import eu.kanade.tachiyomi.ui.browse.manga.migration.sources.migrateMangaSourceTab
import eu.kanade.tachiyomi.ui.browse.manga.source.mangaSourcesTab
import eu.kanade.tachiyomi.ui.browse.novel.migrateNovelSourceTab
import eu.kanade.tachiyomi.ui.browse.novel.novelExtensionsTab
import eu.kanade.tachiyomi.ui.browse.novel.novelSourcesTab
import eu.kanade.tachiyomi.ui.browse.standalone.standaloneAppsTab
import eu.kanade.tachiyomi.ui.home.HomeFeedTab
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.loader.NovelSourceCompat
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

data object BrowseTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current is BrowseTab
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_browse_enter)
            return TabOptions(
                index = 3u,
                title = stringResource(MR.strings.browse),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    // TODO: Find a way to let it open Global Anime/Manga Search depending on what Tab(e.g. Anime/Manga Source Tab) is open
    override suspend fun onReselect(navigator: Navigator) {
        navigator.push(GlobalAnimeSearchScreen())
    }

    private val switchToTabNumberChannel = Channel<Int>(1, BufferOverflow.DROP_OLDEST)

    fun showExtension() {
        switchToTabNumberChannel.trySend(4) // Manga extensions: tab no. 4
    }

    fun showAnimeExtension() {
        switchToTabNumberChannel.trySend(3) // Anime extensions: tab no. 3
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current

        // Hoisted for extensions tab's search bar
        // Manga extensions exclude novel extensions (they show in the Novel extensions tab instead).
        val mangaExtensionsScreenModel = rememberScreenModel {
            MangaExtensionsScreenModel(packageFilter = { !NovelSourceCompat.isNovelExtensionPkg(it) })
        }
        val mangaExtensionsState by mangaExtensionsScreenModel.state.collectAsState()

        val novelExtensionsScreenModel = rememberScreenModel("novel-extensions") {
            MangaExtensionsScreenModel(packageFilter = { NovelSourceCompat.isNovelExtensionPkg(it) })
        }

        val animeExtensionsScreenModel = rememberScreenModel { AnimeExtensionsScreenModel() }
        val animeExtensionsState by animeExtensionsScreenModel.state.collectAsState()

        // Explore also hosts the new Home feed (first tab) and, optionally, the standalone apps.
        // If the Home tab is already enabled in the navigation bar, Explore does not repeat it.
        val uiPreferences: UiPreferences = remember { Injekt.get<UiPreferences>() }
        val exploreShowNewHome by uiPreferences.exploreShowNewHome().collectPreferenceAsState()
        val navTabs by uiPreferences.bottomNavTabs().collectPreferenceAsState()
        val showNewHome = exploreShowNewHome && NavTab.Home.prefKey !in navTabs
        val showStandaloneApps by uiPreferences.exploreShowStandaloneApps().collectPreferenceAsState()
        val invertSwipe by uiPreferences.exploreInvertSwipe().collectPreferenceAsState()

        // Order grouped by function: all Sources, then all Extensions, then all Migrate (each in
        // anime/manga/novel order). The extension tabs carry their own search binding (see
        // TabContent.onChangeSearchQuery), so this order no longer depends on the legacy
        // currentPage % 2 parity in TabbedScreen.
        val baseTabs = persistentListOf(
            animeSourcesTab(),
            mangaSourcesTab(),
            novelSourcesTab(),
            animeExtensionsTab(animeExtensionsScreenModel),
            mangaExtensionsTab(mangaExtensionsScreenModel),
            novelExtensionsTab(novelExtensionsScreenModel),
            migrateAnimeSourceTab(),
            migrateMangaSourceTab(),
            migrateNovelSourceTab(),
        )
        // A generated standalone app must not offer a way to generate more apps.
        val tabs = buildList {
            if (showNewHome) add(homeFeedTab())
            addAll(baseTabs)
            if (!StandaloneScope.isActive && showStandaloneApps) add(standaloneAppsTab())
        }.toImmutableList()
        // Source-extension shortcuts address the fixed base order; offset them by the new Home tab.
        val tabOffset = if (showNewHome) 1 else 0

        val state = rememberPagerState { tabs.size }
        // Turning the Home tab on/off changes the number of pages; keep the index in range.
        LaunchedEffect(tabs.size) {
            if (state.currentPage > tabs.lastIndex) {
                state.scrollToPage(tabs.lastIndex.coerceAtLeast(0))
            }
        }

        TabbedScreen(
            titleRes = MR.strings.browse,
            tabs = tabs,
            state = state,
            mangaSearchQuery = mangaExtensionsState.searchQuery,
            onChangeMangaSearchQuery = mangaExtensionsScreenModel::search,
            animeSearchQuery = animeExtensionsState.searchQuery,
            onChangeAnimeSearchQuery = animeExtensionsScreenModel::search,
            scrollable = true,
            reverseLayout = invertSwipe,
        )
        LaunchedEffect(tabOffset, tabs.size) {
            switchToTabNumberChannel.receiveAsFlow()
                .collectLatest { state.scrollToPage((it + tabOffset).coerceIn(0, tabs.lastIndex)) }
        }

        LaunchedEffect(Unit) {
            (context as? MainActivity)?.ready = true
        }
    }
}

/** The new Home feed, shown as the first Explore tab. */
@Composable
private fun homeFeedTab(): TabContent = TabContent(
    titleRes = MR.strings.label_home,
    ownsAppBar = true,
    content = { padding, _ ->
        // Keep the last cards clear of the floating navigation bar.
        Box(modifier = Modifier.padding(bottom = padding.calculateBottomPadding())) {
            HomeFeedTab.Content()
        }
    },
)
