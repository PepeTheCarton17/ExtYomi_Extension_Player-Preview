package eu.kanade.presentation.updates.anime

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.entries.anime.components.EpisodeDownloadAction
import eu.kanade.presentation.updates.components.UpdatesQuickFilterRow
import eu.kanade.presentation.updates.components.compactUpdatesColumns
import eu.kanade.presentation.updates.components.rememberCompactRowDesign
import eu.kanade.presentation.updates.components.rememberNow
import eu.kanade.presentation.updates.components.rememberToday
import eu.kanade.presentation.updates.components.updatesCompactItems
import eu.kanade.tachiyomi.ui.updates.anime.AnimeUpdatesItem
import eu.kanade.tachiyomi.ui.updates.anime.AnimeUpdatesScreenModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tachiyomi.domain.updates.model.UpdatesQuickFilter
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import kotlin.time.Duration.Companion.seconds

@Composable
fun AnimeUpdatesCompactScreen(
    state: AnimeUpdatesScreenModel.State,
    snackbarHostState: SnackbarHostState,
    onClickCover: (AnimeUpdatesItem) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onInvertSelection: () -> Unit,
    onUpdateLibrary: () -> Boolean,
    onDownloadEpisode: (List<AnimeUpdatesItem>, EpisodeDownloadAction) -> Unit,
    onMultiBookmarkClicked: (List<AnimeUpdatesItem>, bookmark: Boolean) -> Unit,
    onMultiFillermarkClicked: (List<AnimeUpdatesItem>, fillermark: Boolean) -> Unit,
    onMultiMarkAsSeenClicked: (List<AnimeUpdatesItem>, seen: Boolean) -> Unit,
    onMultiDeleteClicked: (List<AnimeUpdatesItem>) -> Unit,
    onGroupSelected: (List<AnimeUpdatesItem>, Boolean) -> Unit,
    onUpdateSelected: (AnimeUpdatesItem, Boolean, Boolean, Boolean) -> Unit,
    onOpenEpisode: (AnimeUpdatesItem, altPlayer: Boolean) -> Unit,
    onCastClicked: ((List<AnimeUpdatesItem>) -> Unit)? = null,
    onQuickFilterSelected: (UpdatesQuickFilter) -> Unit,
    onOpenMoreFilters: () -> Unit,
) {
    BackHandler(enabled = state.selectionMode, onBack = { onSelectAll(false) })

    val unseenLabel = stringResource(AYMR.strings.unseen)

    Scaffold(
        bottomBar = {
            DetailedAnimeUpdatesBottomBar(
                selected = state.selected,
                onDownloadEpisode = onDownloadEpisode,
                onMultiBookmarkClicked = onMultiBookmarkClicked,
                onMultiFillermarkClicked = onMultiFillermarkClicked,
                onMultiMarkAsSeenClicked = onMultiMarkAsSeenClicked,
                onMultiDeleteClicked = onMultiDeleteClicked,
                onOpenEpisode = onOpenEpisode,
                onCastClicked = onCastClicked,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        when {
            state.isLoading -> LoadingScreen(Modifier.padding(contentPadding))

            state.items.isEmpty() &&
                state.quickFilter == UpdatesQuickFilter.ALL &&
                state.activeFilterCount == 0 -> EmptyScreen(
                stringRes = MR.strings.information_no_recent,
                modifier = Modifier.padding(contentPadding),
            )

            state.items.isEmpty() -> Column(Modifier.padding(bottom = contentPadding.calculateBottomPadding())) {
                UpdatesQuickFilterRow(
                    selected = state.quickFilter,
                    activeMoreFilters = state.activeFilterCount,
                    onOpenMoreFilters = onOpenMoreFilters,
                    unseenLabel = unseenLabel,
                    onSelect = onQuickFilterSelected,
                    modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
                )
                EmptyScreen(stringRes = MR.strings.information_no_recent)
            }

            else -> {
                val scope = rememberCoroutineScope()
                var isRefreshing by remember { mutableStateOf(false) }

                PullRefresh(
                    refreshing = isRefreshing,
                    onRefresh = {
                        val started = onUpdateLibrary()
                        if (!started) return@PullRefresh
                        scope.launch {
                            // Fake refresh status but hide it after a second as it's a long running task
                            isRefreshing = true
                            delay(1.seconds)
                            isRefreshing = false
                        }
                    },
                    enabled = !state.selectionMode,
                    indicatorPadding = contentPadding,
                ) {
                    val today = rememberToday()
                    val now = rememberNow()
                    val compactDesign = rememberCompactRowDesign()
                    val columns = compactUpdatesColumns()

                    FastScrollLazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(
                            start = MaterialTheme.padding.medium,
                            end = MaterialTheme.padding.medium,
                            // The parent TabbedScreen already sits below the status bar and tabs.
                            top = 0.dp,
                            bottom = contentPadding.calculateBottomPadding(),
                        ),
                        verticalArrangement = Arrangement.spacedBy(
                            compactDesign.rowSpacing.takeIf { columns == 1 } ?: MaterialTheme.padding.small,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    ) {
                        item(key = "updates-quickFilter", span = {
                            GridItemSpan(maxLineSpan)
                        }, contentType = "filters") {
                            UpdatesQuickFilterRow(
                                selected = state.quickFilter,
                                activeMoreFilters = state.activeFilterCount,
                                onOpenMoreFilters = onOpenMoreFilters,
                                unseenLabel = unseenLabel,
                                onSelect = onQuickFilterSelected,
                            )
                        }

                        updatesCompactItems(
                            entries = state.uiModel,
                            today = today,
                            firstDayOfWeek = state.firstDayOfWeek,
                            columns = columns,
                            itemKey = ::animeUpdateKey,
                        ) { group, position ->
                            AnimeUpdatesCompactItem(
                                group = group,
                                now = now,
                                design = compactDesign,
                                position = position,
                                selectionMode = state.selectionMode,
                                onUpdateSelected = onUpdateSelected,
                                onGroupSelected = onGroupSelected,
                                onClickCover = onClickCover,
                                onClickUpdate = onOpenEpisode,
                                onDownloadEpisode = onDownloadEpisode,
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}
