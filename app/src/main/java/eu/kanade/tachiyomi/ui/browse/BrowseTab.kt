package eu.kanade.tachiyomi.ui.browse

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.ExploreSwipeMode
import eu.kanade.domain.ui.model.HomeFeedStyle
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.presentation.components.AppBar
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
import eu.kanade.tachiyomi.ui.browse.manga.source.globalsearch.GlobalMangaSearchScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.mangaSourcesTab
import eu.kanade.tachiyomi.ui.browse.novel.migrateNovelSourceTab
import eu.kanade.tachiyomi.ui.browse.novel.novelExtensionsTab
import eu.kanade.tachiyomi.ui.browse.novel.novelSourcesTab
import eu.kanade.tachiyomi.ui.browse.standalone.standaloneAppsTab
import eu.kanade.tachiyomi.ui.home.HomeFeedTab
import eu.kanade.tachiyomi.ui.home.HomeFeedTabContent
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.loader.NovelSourceCompat
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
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

    // Explore's pages are built inside Content(); these fields let onReselect know which media
    // (anime/manga/novel), whether the Home feed page is first, and whether that page is showing.
    private var currentPage = 0
    private var currentMedia = 0
    private var showsHomePage = false
    private var groupedExplore = false
    private var appsPageIndex = -1

    override suspend fun onReselect(navigator: Navigator) {
        // The Home feed lives at the start of Explore by default. Re-tapping Explore there must
        // open the feed's own search instead of a global source search.
        if (showsHomePage && currentPage == 0) {
            if (HomeFeedTab.feedSearchQuery.value == null) {
                HomeFeedTab.feedSearchQuery.value = ""
            }
            return
        }
        // "Apps" is not a media page; there is nothing to search there.
        if (currentPage == appsPageIndex) return

        when (if (groupedExplore) currentMedia else flatMediaForPage(currentPage)) {
            1 -> navigator.push(GlobalMangaSearchScreen())
            2 -> navigator.push(GlobalMangaSearchScreen(novelOnly = true))
            // The Home page and any unknown page fall back to anime, like the old behaviour.
            else -> navigator.push(GlobalAnimeSearchScreen())
        }
    }

    /** Media index (0 anime, 1 manga, 2 novel) of a flat Explore page, or null if it has none. */
    private fun flatMediaForPage(page: Int): Int? {
        val offset = if (showsHomePage) 1 else 0
        val relative = page - offset
        return if (relative in 0..8) relative % 3 else null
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
        val homeFeedStyle by uiPreferences.homeFeedStyle().collectPreferenceAsState()
        val nekoyomiHome = homeFeedStyle == HomeFeedStyle.NEKOYOMI
        val showStandaloneApps by uiPreferences.exploreShowStandaloneApps().collectPreferenceAsState()
        val invertSwipe by uiPreferences.exploreInvertSwipe().collectPreferenceAsState()
        val groupMedia by uiPreferences.exploreGroupMedia().collectPreferenceAsState()
        val exploreSwipeMode by uiPreferences.exploreSwipeMode().collectPreferenceAsState()
        // Shared by the three grouped tabs so switching anime/manga/novel in one also switches the
        // others, and so re-tapping Explore searches the media the user is looking at.
        var mediaIndex by remember { mutableIntStateOf(currentMedia) }
        LaunchedEffect(mediaIndex) { currentMedia = mediaIndex }

        // Order grouped by function: all Sources, then all Extensions, then all Migrate (each in
        // anime/manga/novel order). The extension tabs carry their own search binding (see
        // TabContent.onChangeSearchQuery), so this order no longer depends on the legacy
        // currentPage % 2 parity in TabbedScreen.
        val animeSources = animeSourcesTab()
        val mangaSources = mangaSourcesTab()
        val novelSources = novelSourcesTab()
        val animeExtensions = animeExtensionsTab(animeExtensionsScreenModel)
        val mangaExtensions = mangaExtensionsTab(mangaExtensionsScreenModel)
        val novelExtensions = novelExtensionsTab(novelExtensionsScreenModel)
        val migrateAnime = migrateAnimeSourceTab()
        val migrateManga = migrateMangaSourceTab()
        val migrateNovel = migrateNovelSourceTab()

        // Explore groups sources, extensions and migrate into one tab each and swipes between
        // anime/manga/novels, like the unified library. The flat nine tabs remain available.
        val tabs = buildList {
            if (showNewHome) {
                add(
                    homeFeedTab(
                        nekoyomi = nekoyomiHome,
                        searchQuery = HomeFeedTab.feedSearchQuery.value,
                        onChangeSearchQuery = { HomeFeedTab.feedSearchQuery.value = it },
                        searchExtensions = HomeFeedTab.feedSearchExtensions.value,
                        onSearchExtensionsChange = {
                            HomeFeedTab.feedSearchExtensions.value = it
                            if (it) HomeFeedTab.feedSearchNonce.value++
                        },
                        searchNonce = HomeFeedTab.feedSearchNonce.value,
                    ),
                )
            }
            if (groupMedia) {
                add(
                    groupedMediaTab(
                        titleRes = MR.strings.label_sources,
                        mediaTabs = listOf(animeSources, mangaSources, novelSources),
                        invertSwipe = invertSwipe,
                        swipeMedia = exploreSwipeMode == ExploreSwipeMode.MEDIA,
                        selectedMedia = mediaIndex,
                        onMediaSelected = { mediaIndex = it },
                    ),
                )
                add(
                    groupedMediaTab(
                        titleRes = MR.strings.label_extensions,
                        mediaTabs = listOf(animeExtensions, mangaExtensions, novelExtensions),
                        invertSwipe = invertSwipe,
                        swipeMedia = exploreSwipeMode == ExploreSwipeMode.MEDIA,
                        selectedMedia = mediaIndex,
                        onMediaSelected = { mediaIndex = it },
                    ),
                )
                add(
                    groupedMediaTab(
                        titleRes = MR.strings.label_migration,
                        mediaTabs = listOf(migrateAnime, migrateManga, migrateNovel),
                        invertSwipe = invertSwipe,
                        swipeMedia = exploreSwipeMode == ExploreSwipeMode.MEDIA,
                        selectedMedia = mediaIndex,
                        onMediaSelected = { mediaIndex = it },
                    ),
                )
            } else {
                addAll(
                    listOf(
                        animeSources,
                        mangaSources,
                        novelSources,
                        animeExtensions,
                        mangaExtensions,
                        novelExtensions,
                        migrateAnime,
                        migrateManga,
                        migrateNovel,
                    ),
                )
            }
            // A generated standalone app must not offer a way to generate more apps.
            if (!StandaloneScope.isActive && showStandaloneApps) add(standaloneAppsTab())
        }.toImmutableList()
        // Source-extension shortcuts address the flat order; offset them by the new Home tab and
        // collapse them into the grouped tab when grouping is on.
        val tabOffset = if (showNewHome) 1 else 0

        val state = rememberPagerState { tabs.size }
        // Keep onReselect aware of the page and media currently shown by Explore.
        LaunchedEffect(state.currentPage, showNewHome, groupMedia, tabs.size) {
            showsHomePage = showNewHome
            groupedExplore = groupMedia
            appsPageIndex = if (!StandaloneScope.isActive && showStandaloneApps) tabs.lastIndex else -1
            currentPage = state.currentPage
            if (!groupMedia) {
                flatMediaForPage(state.currentPage)?.let {
                    currentMedia = it
                    mediaIndex = it
                }
            }
        }
        // Turning the Home tab on/off changes the number of pages; keep the index in range.
        LaunchedEffect(tabs.size) {
            if (state.currentPage > tabs.lastIndex) {
                state.scrollToPage(tabs.lastIndex.coerceAtLeast(0))
            }
        }
        // Leave the feed's inline search when the user moves to another Explore tab.
        LaunchedEffect(state.currentPage, showNewHome) {
            if (showNewHome && state.currentPage != 0) {
                HomeFeedTab.feedSearchQuery.value = null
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
        LaunchedEffect(groupMedia, tabOffset, tabs.size) {
            switchToTabNumberChannel.receiveAsFlow()
                .collectLatest { flatIndex ->
                    val target = if (groupMedia) {
                        val groupIndex = when (flatIndex) {
                            in 3..5 -> 1
                            in 6..8 -> 2
                            else -> 0
                        }
                        groupIndex + tabOffset
                    } else {
                        flatIndex + tabOffset
                    }
                    state.scrollToPage(target.coerceIn(0, tabs.lastIndex))
                }
        }

        LaunchedEffect(Unit) {
            (context as? MainActivity)?.ready = true
        }
    }
}

/** The new Home feed, shown as the first Explore tab. */
@Composable
private fun homeFeedTab(
    nekoyomi: Boolean,
    searchQuery: String?,
    onChangeSearchQuery: (String?) -> Unit,
    searchExtensions: Boolean,
    onSearchExtensionsChange: (Boolean) -> Unit,
    searchNonce: Int,
): TabContent = TabContent(
    titleRes = MR.strings.label_home,
    ownsAppBar = !nekoyomi,
    hideAppBarTitle = nekoyomi,
    searchEnabled = nekoyomi,
    hideKeyboardAction = true,
    searchQuery = searchQuery,
    onChangeSearchQuery = onChangeSearchQuery,
    onSearch = { onSearchExtensionsChange(true) },
    actions = if (nekoyomi) {
        persistentListOf(
            AppBar.Action(
                title = stringResource(MR.strings.standalone_feed_settings),
                icon = Icons.Filled.Tune,
                onClick = { HomeFeedTab.feedSettingsRequested.value = true },
            ),
        )
    } else {
        persistentListOf()
    },
    content = { padding, _ ->
        // Keep the last cards clear of the floating navigation bar.
        Box(modifier = Modifier.padding(bottom = padding.calculateBottomPadding())) {
            HomeFeedTabContent(
                isExplore = true,
                searchQuery = searchQuery,
                onSearchQueryChange = onChangeSearchQuery,
                searchExtensions = searchExtensions,
                onSearchExtensionsChange = onSearchExtensionsChange,
                searchNonce = searchNonce,
            )
        }
    },
)

/**
 * One Explore tab that hosts the anime/manga/novel variants of the same panel (sources, extensions
 * or migrate) behind a chip row and a horizontal pager, sharing the app bar with the current media.
 */
@Composable
private fun groupedMediaTab(
    titleRes: StringResource,
    mediaTabs: List<TabContent>,
    invertSwipe: Boolean,
    swipeMedia: Boolean,
    selectedMedia: Int,
    onMediaSelected: (Int) -> Unit,
): TabContent {
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState { mediaTabs.size }
    val currentIndex = pagerState.currentPage.coerceIn(0, mediaTabs.lastIndex)
    // The three groups share one media selection: anime/manga/novel stays in sync across Sources,
    // Extensions and Migrate, including when Explore is re-tapped to open the right search.
    LaunchedEffect(selectedMedia) {
        val target = selectedMedia.coerceIn(0, mediaTabs.lastIndex)
        if (pagerState.currentPage != target) pagerState.animateScrollToPage(target)
    }
    var reportedInitialPage by remember { mutableStateOf(false) }
    LaunchedEffect(pagerState.currentPage) {
        if (reportedInitialPage) {
            onMediaSelected(pagerState.currentPage.coerceIn(0, mediaTabs.lastIndex))
        } else {
            // The pager starts at 0 before selectedMedia is applied; don't overwrite the shared
            // selection with that transient page.
            reportedInitialPage = true
        }
    }
    val current = mediaTabs[currentIndex]
    return TabContent(
        titleRes = titleRes,
        searchEnabled = current.searchEnabled,
        searchQuery = current.searchQuery,
        onChangeSearchQuery = current.onChangeSearchQuery,
        actions = current.actions,
        navigateUp = current.navigateUp,
        content = { padding, snackbar ->
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .consumeHorizontalDrags(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    mediaTabs.forEachIndexed { index, tab ->
                        FilterChip(
                            modifier = Modifier.weight(1f),
                            selected = index == currentIndex,
                            onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                            label = {
                                Text(
                                    text = stringResource(mediaLabel(index)),
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    reverseLayout = invertSwipe,
                    // In "between Explore tabs" mode the group pager owns the swipe and the media
                    // is chosen with the chips above.
                    userScrollEnabled = swipeMedia,
                ) { page ->
                    mediaTabs[page].content(padding, snackbar)
                }
            }
        },
    )
}

private fun Modifier.consumeHorizontalDrags(): Modifier = pointerInput(Unit) {
    detectHorizontalDragGestures { change, _ -> change.consume() }
}

private fun mediaLabel(index: Int): StringResource = when (index) {
    1 -> AYMR.strings.label_manga
    2 -> AYMR.strings.label_novel
    else -> AYMR.strings.label_anime
}
