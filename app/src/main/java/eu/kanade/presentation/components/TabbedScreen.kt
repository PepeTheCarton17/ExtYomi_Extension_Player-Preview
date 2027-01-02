package eu.kanade.presentation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.icerock.moko.resources.StringResource
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TabText
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun TabbedScreen(
    titleRes: StringResource?,
    tabs: ImmutableList<TabContent>,
    modifier: Modifier = Modifier,
    state: PagerState = rememberPagerState { tabs.size },
    mangaSearchQuery: String? = null,
    onChangeMangaSearchQuery: (String?) -> Unit = {},
    scrollable: Boolean = false,
    animeSearchQuery: String? = null,
    onChangeAnimeSearchQuery: (String?) -> Unit = {},
    // Flips the direction of the page swipe without changing the tab order.
    reverseLayout: Boolean = false,
    userScrollEnabled: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    // The saved page can be past the end when the caller adds or removes tabs between visits.
    val safePage = state.currentPage.coerceIn(0, tabs.lastIndex.coerceAtLeast(0))
    val currentTab = tabs.getOrNull(safePage) ?: tabs.firstOrNull()
    // A tab may bring its own app bar (the new Home feed); then the shared one is not drawn.
    val ownsAppBar = currentTab?.ownsAppBar == true
    // While the shared search is open, the tab strip gives way to the search field.
    val searchActive = currentTab?.searchQuery != null

    Scaffold(
        topBar = {
            if (titleRes != null && !ownsAppBar && currentTab != null) {
                val tab = currentTab
                val searchEnabled = tab.searchEnabled

                // A tab can carry its own search binding. When it does, use it; otherwise fall back
                // to the legacy anime(even)/manga(odd) selection by page parity (still used by
                // History). Per-tab bindings are needed once novels add a 3rd media type that breaks
                // the even/odd assumption.
                val hasOwnSearch = tab.onChangeSearchQuery != null
                val actualQuery = if (hasOwnSearch) {
                    tab.searchQuery
                } else {
                    when (state.currentPage % 2) {
                        1 -> mangaSearchQuery
                        else -> animeSearchQuery
                    }
                }

                val actualOnChange = tab.onChangeSearchQuery
                    ?: when (state.currentPage % 2) {
                        1 -> onChangeMangaSearchQuery
                        else -> onChangeAnimeSearchQuery
                    }

                SearchToolbar(
                    titleContent = {
                        if (!tab.hideAppBarTitle) {
                            AppBarTitle(
                                stringResource(titleRes),
                                modifier = modifier,
                                null,
                                tab.numberTitle,
                            )
                        }
                    },
                    searchEnabled = searchEnabled,
                    searchQuery = if (searchEnabled) actualQuery else null,
                    onChangeSearchQuery = actualOnChange,
                    // Reveal a keyboard-hide action when a focused field would otherwise cover the
                    // tab content (the Home feed opts in; other tab searches keep their chrome).
                    showHideKeyboardAction = tab.hideKeyboardAction,
                    actions = { AppBarActions(tab.actions) },
                    navigateUp = tab.navigateUp,
                    onSearch = { tab.onSearch?.invoke() },
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .padding(
                    top = contentPadding.calculateTopPadding(),
                    start = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
                    end = contentPadding.calculateEndPadding(LocalLayoutDirection.current),
                )
                // The tab's own app bar lies below the status bar already reserved above.
                .then(
                    if (ownsAppBar) {
                        Modifier.consumeWindowInsets(WindowInsets.statusBars)
                    } else {
                        Modifier
                    },
                ),
        ) {
            // No point in a tab row for a single tab (e.g. when the user hides one of Manga/Anime).
            if (tabs.size > 1 && !searchActive) {
                FlexibleTabRow(
                    scrollable = scrollable,
                    selectedTabIndex = safePage,
                ) {
                    tabs.forEachIndexed { index, tab ->
                        Tab(
                            selected = safePage == index,
                            onClick = { scope.launch { state.animateScrollToPage(index) } },
                            text = {
                                TabText(
                                    text = stringResource(tab.titleRes),
                                    badgeCount = tab.badgeNumber,
                                )
                            },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            HorizontalPager(
                modifier = Modifier.fillMaxSize(),
                state = state,
                verticalAlignment = Alignment.Top,
                reverseLayout = reverseLayout,
                userScrollEnabled = userScrollEnabled,
            ) { page ->
                tabs[page].content(
                    PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                    snackbarHostState,
                )
            }
        }
    }
}

data class TabContent(
    val titleRes: StringResource,
    val badgeNumber: Int? = null,
    val searchEnabled: Boolean = false,
    val actions: ImmutableList<AppBar.AppBarAction> = persistentListOf(),
    val content: @Composable (contentPadding: PaddingValues, snackbarHostState: SnackbarHostState) -> Unit,
    val numberTitle: Int = 0,
    val cancelAction: () -> Unit = {},
    val navigateUp: (() -> Unit)? = null,
    // Optional per-tab search binding. When set it takes precedence over the legacy anime/manga
    // (currentPage % 2) selection, so a tab manages its own search regardless of its position.
    val searchQuery: String? = null,
    val onChangeSearchQuery: ((String?) -> Unit)? = null,
    /** Explicit Search action (IME/Enter), used by the feed to switch to extension search. */
    val onSearch: (() -> Unit)? = null,
    /** Shows a "hide keyboard" action while the search field is open. */
    val hideKeyboardAction: Boolean = false,
    // A tab that brings its own top app bar (e.g. the new Home feed) hides the shared one.
    val ownsAppBar: Boolean = false,
    // The improved home already has its own identity in the tab strip; avoid repeating "Home".
    val hideAppBarTitle: Boolean = false,
)

@Composable
private fun FlexibleTabRow(
    scrollable: Boolean,
    selectedTabIndex: Int,
    block: @Composable () -> Unit,
) {
    return if (scrollable) {
        PrimaryScrollableTabRow(
            selectedTabIndex = selectedTabIndex,
            edgePadding = 13.dp,
            modifier = Modifier.zIndex(1f),
        ) {
            block()
        }
    } else {
        PrimaryTabRow(
            selectedTabIndex = selectedTabIndex,
            modifier = Modifier.zIndex(1f),
        ) {
            block()
        }
    }
}
