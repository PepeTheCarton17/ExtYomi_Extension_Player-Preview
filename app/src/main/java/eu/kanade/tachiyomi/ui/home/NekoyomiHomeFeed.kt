package eu.kanade.tachiyomi.ui.home

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.HomeFeedStyle
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.tachiyomi.ui.home.StandaloneFeedScreenModel.ContinueItem
import eu.kanade.tachiyomi.ui.home.StandaloneFeedScreenModel.FeedItem
import eu.kanade.tachiyomi.ui.home.StandaloneFeedScreenModel.FeedRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceState

private data class NekoyomiVisibleFeed(
    val trending: List<FeedItem>,
    val recommended: List<FeedItem>,
    val popular: List<FeedItem>,
    val recent: List<FeedItem>,
    val continueList: List<ContinueItem>,
    val feedRows: List<Pair<FeedRow, List<FeedItem>>>,
)

/**
 * Popular is a ranking, so it always follows the score instead of the user's Home sort: highest
 * rating first, unrated/zero cards last, and the title as a stable tie-break.
 */
private val popularRatingComparator: Comparator<FeedItem> =
    compareByDescending<FeedItem> { it.ratingValue?.takeIf { rating -> rating > 0.0 } ?: -1.0 }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }

/**
 * Nekoyomi presentation of the existing Home feed. It owns no data: it receives the same state and
 * actions as the classic layout, so settings, previews and pagination stay in one place.
 */
@Composable
internal fun NekoyomiHomeFeedScreen(
    state: StandaloneFeedScreenModel.State,
    selectedFormat: FeedFormat,
    onFormatSelected: (FeedFormat) -> Unit,
    onItemClick: (FeedItem) -> Unit,
    onContinueClick: (ContinueItem) -> Unit,
    onHeroLongClick: (FeedItem, Long?, StandaloneFeedScreenModel.HeroPreview?) -> Unit,
    onSearch: () -> Unit,
    searchQuery: String?,
    onSearchQueryChange: (String?) -> Unit,
    showSearchToolbar: Boolean,
    searchExtensions: Boolean,
    onSearchExtensionsChange: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    heroPreviewAllowed: Boolean,
    resumeTick: Int,
    heroResumeState: HeroResumeState,
    onRequestPreview: (FeedItem) -> Unit,
    onStopPreview: () -> Unit,
    onRetryPreview: (FeedItem) -> Unit,
    onRefresh: () -> Unit,
    onLoadMoreSection: (String) -> Unit,
    onLoadMoreContinue: () -> Unit,
    onLoadNextPage: () -> Unit,
    onBrowse: () -> Unit,
    onOpenGenre: (String) -> Unit,
    libraryKeys: Set<String>,
    navBarPadding: PaddingValues,
    isExplore: Boolean,
    modifier: Modifier = Modifier,
) {
    val searchActive = !searchQuery.isNullOrBlank()
    val visible = remember(
        state.trending,
        state.recommended,
        state.popular,
        state.recent,
        state.continueList,
        state.feedRows,
        selectedFormat,
        state.sortMode,
        state.continueVisibleCount,
        searchQuery,
    ) {
        val comparator = homeFeedComparator(state.sortMode)
        fun FeedItem.matchesQuery() = !searchActive || fuzzyTitleMatch(title, searchQuery.orEmpty())
        fun List<FeedItem>.filtered() = filter {
            it.matches(selectedFormat) && it.matchesQuery()
        }.sortedWith(comparator)

        NekoyomiVisibleFeed(
            trending = state.trending.filtered(),
            recommended = state.recommended.filtered(),
            popular = state.popular
                .filter { it.matches(selectedFormat) && it.matchesQuery() }
                .sortedWith(popularRatingComparator),
            recent = state.recent.filtered(),
            continueList = state.continueList
                .filter {
                    it.matches(selectedFormat) &&
                        (
                            searchQuery.isNullOrBlank() ||
                                fuzzyTitleMatch(it.title, searchQuery)
                            )
                }
                .sortedByDescending { it.seenAt }
                .take(state.continueVisibleCount),
            feedRows = state.feedRows.mapNotNull { row ->
                val items = row.items.filter {
                    it.matches(selectedFormat) && (!searchActive || fuzzyTitleMatch(it.title, searchQuery.orEmpty()))
                }
                if (items.isEmpty()) null else row to items
            },
        )
    }

    val formatRows = remember(visible.feedRows, selectedFormat) {
        visible.feedRows.filter { (row, _) -> row.matchesFormat(selectedFormat) }
    }
    val baseHasContent = when (selectedFormat) {
        FeedFormat.RECENT -> visible.recent.isNotEmpty() || formatRows.isNotEmpty()
        FeedFormat.POPULAR -> visible.popular.isNotEmpty() || formatRows.isNotEmpty()
        else -> visible.trending.isNotEmpty() ||
            visible.recommended.isNotEmpty() ||
            visible.popular.isNotEmpty() ||
            visible.recent.isNotEmpty() ||
            visible.continueList.isNotEmpty() ||
            formatRows.isNotEmpty()
    }
    val canAutoLoad = !searchActive && formatHasActiveSources(state, selectedFormat)
    val hasContent = baseHasContent || (!searchActive && (state.hasPendingRows || state.isLoadingMoreRows))
    val heroItems = rememberStableHeroItems(visible.trending, selectedFormat)
    // Only the categories enabled in the feed settings; the grid shows every one of them.
    val activeGenres = remember(state.activeCategories) {
        state.activeCategories.distinct()
    }
    val genreCovers = remember(activeGenres, visible) {
        buildGenreCovers(activeGenres, visible)
    }

    NekoyomiImmersiveStatusBar()

    LaunchedEffect(
        selectedFormat,
        state.isRefreshing,
        state.showFeatured,
        visible.trending.size,
        visible.feedRows.size,
    ) {
        logcat(LogPriority.ERROR) {
            "HomeDiag UI: Nekoyomi format=$selectedFormat, refreshing=${state.isRefreshing}, " +
                "featured=${state.showFeatured}, hero=${visible.trending.size}, " +
                "rows=${visible.feedRows.size}, popular=${visible.popular.size}, " +
                "recent=${visible.recent.size}, recommended=${visible.recommended.size}, " +
                "previewAllowed=$heroPreviewAllowed"
        }
    }

    // Selecting Popular on an empty feed should recover by itself, once per visit. The flag keeps
    // recompositions and the refresh's own state changes from requesting it again in a loop.
    var popularRefreshRequested by remember { mutableStateOf(false) }
    LaunchedEffect(selectedFormat) {
        if (selectedFormat != FeedFormat.POPULAR) popularRefreshRequested = false
    }
    LaunchedEffect(
        selectedFormat,
        state.isLoading,
        state.isRefreshing,
        state.popular.isEmpty(),
        formatRows.isEmpty(),
    ) {
        if (selectedFormat == FeedFormat.POPULAR &&
            state.popular.isEmpty() &&
            formatRows.isEmpty() &&
            !state.isLoading &&
            !state.isRefreshing &&
            !popularRefreshRequested
        ) {
            popularRefreshRequested = true
            onRefresh()
        }
    }

    if (state.isLoading) {
        LoadingScreen(
            modifier = modifier
                .fillMaxSize()
                .padding(navBarPadding),
        )
        return
    }

    val listState = rememberLazyListState()
    val keyboardController = LocalSoftwareKeyboardController.current
    // On phones the keyboard must not stay open while the user browses the filtered feed. Hiding
    // it only clears focus; the query and the fuzzy results stay (no search is committed).
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) keyboardController?.hide()
    }
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
    val hasMoreRows = state.hasPendingRows ||
        state.continueList.size > state.continueVisibleCount ||
        state.sectionPages.values.any { it.hasNextPage && !it.isLoadingMore }
    LaunchedEffect(
        listState,
        hasMoreRows,
        selectedFormat,
        state.feedRows,
        state.hasPendingRows,
        state.isLoadingMoreRows,
        state.sectionPages.count { it.value.hasNextPage },
        canAutoLoad,
    ) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to info.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (hasMoreRows &&
                canAutoLoad &&
                !state.isLoadingMoreRows &&
                total > 0 &&
                lastVisible >= total - 4
            ) {
                onLoadNextPage()
            }
        }
    }
    var gridSections by remember { mutableStateOf(emptySet<String>()) }
    var fullScreenSection by remember { mutableStateOf<String?>(null) }

    fun toggleGrid(sectionKey: String) {
        gridSections = if (sectionKey in gridSections) {
            gridSections - sectionKey
        } else {
            gridSections + sectionKey
        }
    }

    fun toggleFullScreen(sectionKey: String) {
        fullScreenSection = if (fullScreenSection == sectionKey) null else sectionKey
    }

    BackHandler(enabled = fullScreenSection != null) {
        fullScreenSection = null
    }

    val fullScreenData = fullScreenSection?.let { key ->
        when (key) {
            StandaloneFeedScreenModel.SECTION_RECENT -> Triple(
                stringResource(MR.strings.standalone_feed_recent),
                visible.recent,
                key,
            )
            StandaloneFeedScreenModel.SECTION_POPULAR -> Triple(
                stringResource(MR.strings.standalone_feed_popular),
                visible.popular,
                key,
            )
            StandaloneFeedScreenModel.SECTION_RECOMMENDED -> Triple(
                stringResource(MR.strings.standalone_feed_recommended),
                visible.recommended,
                key,
            )
            else -> visible.feedRows.firstOrNull { it.first.key == key }?.let { (row, items) ->
                Triple(feedRowTitle(row), items, key)
            }
        }
    }?.takeIf { it.second.isNotEmpty() }

    if (fullScreenData != null) {
        val (title, items, key) = fullScreenData
        Column(modifier = modifier.fillMaxSize()) {
            GlobalFeedRow(
                loadMoreKey = key,
                title = title,
                items = items,
                itemsPerSection = state.itemsPerSection,
                hasNextPage = state.sectionPages[key]?.hasNextPage == true,
                isLoadingMore = state.sectionPages[key]?.isLoadingMore == true,
                sectionKey = key,
                fullScreen = true,
                onToggleFullScreen = { fullScreenSection = null },
                libraryKeys = libraryKeys,
                onClick = onItemClick,
                onLoadMore = { onLoadMoreSection(key) },
            )
        }
        return
    }

    val topBarOverHero = searchQuery == null &&
        selectedFormat != FeedFormat.POPULAR &&
        selectedFormat != FeedFormat.RECENT &&
        state.showFeatured &&
        heroItems.isNotEmpty()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.navigationBars,
        topBar = {
            // The in-place search bar lives in the Scaffold top bar, not inside the feed: a focused
            // text field inside the LazyColumn swallowed the vertical swipes meant to scroll it.
            if (showSearchToolbar && searchQuery != null) {
                SearchToolbar(
                    searchQuery = searchQuery,
                    onChangeSearchQuery = onSearchQueryChange,
                    navigateUp = {
                        onSearchExtensionsChange(false)
                        onSearchQueryChange(null)
                    },
                    titleContent = {},
                    searchEnabled = true,
                    showHideKeyboardAction = true,
                    onSearch = { onSearchExtensionsChange(true) },
                )
            }
        },
    ) { padding ->
        val localNavPadding = navBarPadding.calculateBottomPadding()
        val scaffoldBottom = padding.calculateBottomPadding()
        val extraBottom = (localNavPadding - scaffoldBottom).coerceAtLeast(0.dp)
        val bottomPadding = scaffoldBottom + extraBottom + 24.dp

        PullRefresh(
            refreshing = state.isRefreshing,
            enabled = true,
            onRefresh = onRefresh,
            modifier = Modifier.padding(top = padding.calculateTopPadding()),
            indicatorPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
        ) {
            if (!hasContent) {
                // The feed resolves extensions and enabled sources in several passes. Until the
                // first refresh finishes, an empty screen would wrongly claim there are no
                // extensions even when they are installed.
                if (state.isRefreshing) {
                    LoadingScreen(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(navBarPadding),
                    )
                } else if (!searchQuery.isNullOrBlank()) {
                    // The search field stays visible because it now lives in the Scaffold top bar.
                    EmptyScreen(
                        stringRes = MR.strings.no_results_found,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(navBarPadding),
                    )
                } else {
                    EmptyScreen(
                        stringRes = MR.strings.home_feed_no_sources,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(navBarPadding),
                        actions = persistentListOf(
                            EmptyScreenAction(
                                stringRes = MR.strings.browse,
                                icon = Icons.Outlined.Explore,
                                onClick = onBrowse,
                            ),
                        ),
                    )
                }
                return@PullRefresh
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item(key = "top") {
                    // While the search is active the bar lives in the Scaffold top bar; the hero and
                    // the feed title are hidden so the results start right under it.
                    if (searchQuery == null) {
                        if (topBarOverHero) {
                            Box(Modifier.fillMaxWidth()) {
                                HeroCarousel(
                                    items = heroItems,
                                    autoScroll = state.autoScrollHero,
                                    rotationSeconds = state.heroPreviewRotationSeconds,
                                    preview = state.heroPreview,
                                    previewAllowed = heroPreviewAllowed,
                                    previewSound = state.heroPreviewSound,
                                    requestTick = resumeTick,
                                    listScrolling = listState.isScrollInProgress,
                                    onClick = onItemClick,
                                    onLongClick = onHeroLongClick,
                                    onRequestPreview = onRequestPreview,
                                    onStopPreview = onStopPreview,
                                    onRetryPreview = onRetryPreview,
                                    resumeState = heroResumeState,
                                    presentation = HomeFeedStyle.NEKOYOMI,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (!isExplore) {
                                    NekoyomiTopBar(
                                        onSearch = onSearch,
                                        onOpenSettings = onOpenSettings,
                                        overlay = true,
                                        showTitle = true,
                                        modifier = Modifier.align(Alignment.TopCenter),
                                    )
                                }
                            }
                        } else if (!isExplore) {
                            NekoyomiTopBar(
                                onSearch = onSearch,
                                onOpenSettings = onOpenSettings,
                                overlay = false,
                                showTitle = true,
                            )
                        }
                    }
                }

                if (searchQuery == null) {
                    item(key = "tabs") {
                        FormatTabs(selectedFormat, onFormatSelected)
                    }
                }

                when (selectedFormat) {
                    FeedFormat.RECENT, FeedFormat.POPULAR -> {
                        if (formatRows.isNotEmpty()) {
                            formatRows.forEach { (row, items) ->
                                item(key = row.key) {
                                    HomeGeneratedFeedRow(
                                        row = row,
                                        items = items,
                                        state = state,
                                        libraryKeys = libraryKeys,
                                        gridMode = row.key in gridSections,
                                        fullScreen = fullScreenSection == row.key,
                                        onToggleView = { toggleGrid(row.key) },
                                        onToggleFullScreen = { toggleFullScreen(row.key) },
                                        onClick = onItemClick,
                                        onLoadMore = { onLoadMoreSection(row.key) },
                                    )
                                }
                            }
                        } else if (selectedFormat == FeedFormat.RECENT) {
                            item(key = "recent") {
                                GlobalFeedRow(
                                    loadMoreKey = StandaloneFeedScreenModel.SECTION_RECENT,
                                    title = stringResource(MR.strings.standalone_feed_recent),
                                    items = visible.recent,
                                    itemsPerSection = state.itemsPerSection,
                                    hasNextPage = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_RECENT,
                                    ]?.hasNextPage == true,
                                    isLoadingMore = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_RECENT,
                                    ]?.isLoadingMore == true,
                                    sectionKey = StandaloneFeedScreenModel.SECTION_RECENT,
                                    gridMode = StandaloneFeedScreenModel.SECTION_RECENT in gridSections,
                                    fullScreen = fullScreenSection == StandaloneFeedScreenModel.SECTION_RECENT,
                                    onToggleView = {
                                        toggleGrid(StandaloneFeedScreenModel.SECTION_RECENT)
                                    },
                                    onToggleFullScreen = {
                                        toggleFullScreen(StandaloneFeedScreenModel.SECTION_RECENT)
                                    },
                                    libraryKeys = libraryKeys,
                                    onClick = onItemClick,
                                    onLoadMore = {
                                        onLoadMoreSection(StandaloneFeedScreenModel.SECTION_RECENT)
                                    },
                                )
                            }
                        } else {
                            item(key = "popular") {
                                NekoyomiPopularSection(
                                    items = visible.popular,
                                    hasNextPage = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                    ]?.hasNextPage == true,
                                    isLoadingMore = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                    ]?.isLoadingMore == true,
                                    libraryKeys = libraryKeys,
                                    onClick = onItemClick,
                                    onLoadMore = {
                                        onLoadMoreSection(StandaloneFeedScreenModel.SECTION_POPULAR)
                                    },
                                    onToggleFullScreen = {
                                        toggleFullScreen(StandaloneFeedScreenModel.SECTION_POPULAR)
                                    },
                                )
                            }
                        }
                    }
                    else -> {
                        val hasContinue = state.showContinue && visible.continueList.isNotEmpty()
                        val hasPopular = state.showPopular && visible.popular.isNotEmpty()
                        val hasGenres = activeGenres.isNotEmpty() && !searchActive

                        if (wide) {
                            if (hasContinue || hasPopular || hasGenres) {
                                item(key = "wideSpotlight") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        if (hasContinue || hasGenres) {
                                            Column(
                                                modifier = Modifier.weight(if (hasPopular) 0.42f else 1f),
                                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                            ) {
                                                if (hasContinue) {
                                                    NekoyomiContinueSection(
                                                        items = visible.continueList,
                                                        hasMore = state.continueList.count {
                                                            it.matches(selectedFormat)
                                                        } > visible.continueList.size,
                                                        onClick = onContinueClick,
                                                        onLoadMore = onLoadMoreContinue,
                                                    )
                                                }
                                                if (hasGenres) {
                                                    NekoyomiGenreGrid(
                                                        genres = activeGenres,
                                                        covers = genreCovers,
                                                        onOpenGenre = onOpenGenre,
                                                    )
                                                }
                                            }
                                        }
                                        if (hasPopular) {
                                            Column(
                                                modifier = Modifier.weight(if (hasContinue || hasGenres) 0.58f else 1f),
                                            ) {
                                                NekoyomiPopularSection(
                                                    items = visible.popular,
                                                    hasNextPage = state.sectionPages[
                                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                                    ]?.hasNextPage == true,
                                                    isLoadingMore = state.sectionPages[
                                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                                    ]?.isLoadingMore == true,
                                                    libraryKeys = libraryKeys,
                                                    onClick = onItemClick,
                                                    onLoadMore = {
                                                        onLoadMoreSection(StandaloneFeedScreenModel.SECTION_POPULAR)
                                                    },
                                                    onToggleFullScreen = {
                                                        toggleFullScreen(StandaloneFeedScreenModel.SECTION_POPULAR)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            if (hasContinue) {
                                item(key = "continue") {
                                    NekoyomiContinueSection(
                                        items = visible.continueList,
                                        hasMore = state.continueList.count {
                                            it.matches(selectedFormat)
                                        } > visible.continueList.size,
                                        onClick = onContinueClick,
                                        onLoadMore = onLoadMoreContinue,
                                    )
                                }
                            }

                            if (hasPopular) {
                                item(key = "popular") {
                                    NekoyomiPopularSection(
                                        items = visible.popular,
                                        hasNextPage = state.sectionPages[
                                            StandaloneFeedScreenModel.SECTION_POPULAR,
                                        ]?.hasNextPage == true,
                                        isLoadingMore = state.sectionPages[
                                            StandaloneFeedScreenModel.SECTION_POPULAR,
                                        ]?.isLoadingMore == true,
                                        libraryKeys = libraryKeys,
                                        onClick = onItemClick,
                                        onLoadMore = {
                                            onLoadMoreSection(StandaloneFeedScreenModel.SECTION_POPULAR)
                                        },
                                        onToggleFullScreen = {
                                            toggleFullScreen(StandaloneFeedScreenModel.SECTION_POPULAR)
                                        },
                                    )
                                }
                            }

                            if (hasGenres) {
                                item(key = "genres") {
                                    NekoyomiGenreGrid(
                                        genres = activeGenres,
                                        covers = genreCovers,
                                        onOpenGenre = onOpenGenre,
                                    )
                                }
                            }
                        }

                        if (state.showRecommended && visible.recommended.isNotEmpty()) {
                            item(key = "recommended") {
                                GlobalFeedRow(
                                    loadMoreKey = StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    title = stringResource(MR.strings.standalone_feed_recommended),
                                    items = visible.recommended,
                                    itemsPerSection = state.itemsPerSection,
                                    hasNextPage = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    ]?.hasNextPage == true,
                                    isLoadingMore = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    ]?.isLoadingMore == true,
                                    sectionKey = StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    gridMode = StandaloneFeedScreenModel.SECTION_RECOMMENDED in gridSections,
                                    fullScreen = fullScreenSection == StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    onToggleView = {
                                        toggleGrid(StandaloneFeedScreenModel.SECTION_RECOMMENDED)
                                    },
                                    onToggleFullScreen = {
                                        toggleFullScreen(StandaloneFeedScreenModel.SECTION_RECOMMENDED)
                                    },
                                    libraryKeys = libraryKeys,
                                    onClick = onItemClick,
                                    onLoadMore = {
                                        onLoadMoreSection(StandaloneFeedScreenModel.SECTION_RECOMMENDED)
                                    },
                                )
                            }
                        }

                        formatRows.forEach { (row, items) ->
                            item(key = row.key) {
                                HomeGeneratedFeedRow(
                                    row = row,
                                    items = items,
                                    state = state,
                                    libraryKeys = libraryKeys,
                                    gridMode = row.key in gridSections,
                                    fullScreen = fullScreenSection == row.key,
                                    onToggleView = { toggleGrid(row.key) },
                                    onToggleFullScreen = { toggleFullScreen(row.key) },
                                    onClick = onItemClick,
                                    onLoadMore = { onLoadMoreSection(row.key) },
                                )
                            }
                        }
                    }
                }
                item(key = "home-load-more-footer") {
                    HomeFeedLoadMoreFooter(
                        state = state,
                        onLoadMore = onLoadNextPage,
                        enabled = canAutoLoad,
                    )
                }
            }
        }
    }
}

private val GenreTileHeight = 92.dp
private val GenreTileSpacing = 8.dp
private val GenreTileShape = RoundedCornerShape(12.dp)

@Composable
private fun NekoyomiGenreGrid(
    genres: List<String>,
    covers: Map<String, String?>,
    onOpenGenre: (String) -> Unit,
) {
    val tiles = genres.distinct()
    Column(verticalArrangement = Arrangement.spacedBy(GenreTileSpacing)) {
        Text(
            text = stringResource(MR.strings.home_feed_explore_genres),
            modifier = Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            val columns = when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }
            // Only the active categories are shown, but all of them. The grid keeps a compact
            // window (3 rows on phones, 4 on wide layouts) and scrolls vertically inside it, so
            // the remaining active categories are reachable without a nested infinite list.
            val maxRows = if (columns == 4) 4 else 3
            val rowCount = ((tiles.size + columns - 1) / columns).coerceAtLeast(1)
            val visibleRows = minOf(rowCount, maxRows)
            val gridHeight = GenreTileHeight * visibleRows.toFloat() +
                GenreTileSpacing * (visibleRows - 1).toFloat()
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = rememberLazyGridState(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(gridHeight),
                horizontalArrangement = Arrangement.spacedBy(GenreTileSpacing),
                verticalArrangement = Arrangement.spacedBy(GenreTileSpacing),
            ) {
                gridItemsIndexed(items = tiles, key = { _, genre -> genre }) { _, genre ->
                    NekoyomiGenreTile(
                        genre = genre,
                        coverUrl = covers[genre],
                        onClick = { onOpenGenre(genre) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * Genre tiles do not store their own artwork. Prefer the cover of the generated row for that
 * category, then any loaded card tagged with the genre, and finally cycle through the covers that
 * are already on screen so every active genre gets a picture while its row is still loading.
 */
private fun buildGenreCovers(
    genres: List<String>,
    visible: NekoyomiVisibleFeed,
): Map<String, String?> {
    val byCategory = mutableMapOf<String, String>()
    val byGenre = mutableMapOf<String, String>()
    val pool = LinkedHashSet<String>()

    fun FeedItem.rememberCover() {
        val cover = coverUrl?.takeIf { it.isNotBlank() } ?: return
        pool.add(cover)
        this.genres.forEach { genre -> byGenre.putIfAbsent(genreKey(genre), cover) }
    }

    visible.feedRows.forEach { (row, items) ->
        row.category?.let { category ->
            items.firstNotNullOfOrNull { it.coverUrl?.takeIf { cover -> cover.isNotBlank() } }
                ?.let { byCategory.putIfAbsent(genreKey(category), it) }
        }
        items.forEach { it.rememberCover() }
    }
    (visible.popular + visible.recommended + visible.trending).forEach { it.rememberCover() }

    val fallbackCovers = pool.toList()
    var fallbackIndex = 0
    return genres.distinct().associateWith { genre ->
        val key = genreKey(genre)
        byCategory[key] ?: byGenre[key] ?: if (fallbackCovers.isEmpty()) {
            null
        } else {
            fallbackCovers[fallbackIndex++ % fallbackCovers.size]
        }
    }
}

private fun genreKey(value: String): String = value.lowercase().trim()

@Composable
private fun NekoyomiGenreTile(
    genre: String,
    coverUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(GenreTileHeight)
            .clip(GenreTileShape)
            .clickable(onClick = onClick),
    ) {
        if (coverUrl.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        } else {
            AsyncImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.scrim.copy(alpha = 0.85f),
                        ),
                    ),
                ),
        )
        Text(
            text = genre,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
        )
    }
}

@Composable
private fun NekoyomiImmersiveStatusBar() {
    val activity = LocalContext.current.findActivity()
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller?.show(WindowInsetsCompat.Type.statusBars())
        }
    }
    LaunchedEffect(activity, view) {
        delay(3_000)
        val window = activity?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.statusBars())
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun NekoyomiTopBar(
    onSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    overlay: Boolean,
    showTitle: Boolean,
    modifier: Modifier = Modifier,
) {
    val titleColor = if (overlay) Color.White else MaterialTheme.colorScheme.onSurface
    val iconTint = if (overlay) Color.White else MaterialTheme.colorScheme.onSurface
    val background = if (overlay) {
        Brush.verticalGradient(
            listOf(
                MaterialTheme.colorScheme.scrim.copy(alpha = 0.62f),
                Color.Transparent,
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                MaterialTheme.colorScheme.surface,
                MaterialTheme.colorScheme.surface,
            ),
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showTitle) {
            Text(
                text = stringResource(MR.strings.standalone_feed_title),
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = titleColor,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        IconButton(onClick = onSearch) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = stringResource(MR.strings.action_search),
                tint = iconTint,
            )
        }
        IconButton(onClick = onOpenSettings) {
            Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = stringResource(MR.strings.standalone_feed_settings),
                tint = iconTint,
            )
        }
    }
}

@Composable
private fun NekoyomiContinueSection(
    items: List<ContinueItem>,
    hasMore: Boolean,
    onClick: (ContinueItem) -> Unit,
    onLoadMore: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(MR.strings.standalone_feed_continue),
            modifier = Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = items, key = { it.feedKey() }) { item ->
                ContinueCard(item, onClick = { onClick(item) })
            }
            if (hasMore) {
                item(key = "continue-more") {
                    LaunchedEffect(items.size, hasMore) {
                        if (hasMore) onLoadMore()
                    }
                    Spacer(Modifier.width(1.dp))
                }
            }
        }
    }
}

@Composable
private fun NekoyomiPopularSection(
    items: List<FeedItem>,
    hasNextPage: Boolean,
    isLoadingMore: Boolean,
    libraryKeys: Set<String>,
    onClick: (FeedItem) -> Unit,
    onLoadMore: () -> Unit,
    onToggleFullScreen: (() -> Unit)? = null,
) {
    var gridMode by remember { mutableStateOf(false) }
    val carouselRows by remember { Injekt.get<UiPreferences>() }.feedCarouselRows()
        .collectPreferenceState()

    SectionTitle(
        title = stringResource(MR.strings.standalone_feed_popular),
        gridMode = gridMode,
        onToggle = { gridMode = !gridMode },
        onToggleFullScreen = onToggleFullScreen,
        showToggle = true,
    )

    if (gridMode) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(120.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(420.dp)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            gridItemsIndexed(
                items = items,
                key = { _, item -> "${item.isAnime}-${item.localId ?: item.id}" },
            ) { index, item ->
                FeedCard(
                    item = item,
                    isInLibrary = item.isInLibrary(libraryKeys),
                    rank = index + 1,
                    onClick = { onClick(item) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (hasNextPage || isLoadingMore) {
                item(key = "popular-more-grid") {
                    LaunchedEffect(items.size, hasNextPage, isLoadingMore) {
                        if (!isLoadingMore && hasNextPage) onLoadMore()
                    }
                    Spacer(Modifier.height(1.dp))
                }
            }
        }
    } else if (carouselRows) {
        // Same Material 3 multi-browse carousel as the other Home strips; the rank stays visible
        // and reaching the end card pulls the next Popular page horizontally.
        FeedCarouselRow(
            items = items,
            hasMore = hasNextPage,
            isLoadingMore = isLoadingMore,
            onLoadMore = onLoadMore,
            libraryKeys = libraryKeys,
            onClick = onClick,
            ranked = true,
        )
    } else {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                items = items,
                key = { _, item -> "${item.isAnime}-${item.localId ?: item.id}" },
            ) { index, item ->
                FeedCard(
                    item = item,
                    isInLibrary = item.isInLibrary(libraryKeys),
                    rank = index + 1,
                    onClick = { onClick(item) },
                    modifier = Modifier.width(128.dp),
                )
            }
            if (hasNextPage || isLoadingMore) {
                item(key = "popular-more-row") {
                    LaunchedEffect(items.size, hasNextPage, isLoadingMore) {
                        if (!isLoadingMore && hasNextPage) onLoadMore()
                    }
                    Spacer(Modifier.width(1.dp))
                }
            }
        }
    }
}
