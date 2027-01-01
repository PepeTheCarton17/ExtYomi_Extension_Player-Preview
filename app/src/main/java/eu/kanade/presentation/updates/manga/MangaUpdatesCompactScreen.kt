package eu.kanade.presentation.updates.manga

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
import eu.kanade.presentation.entries.manga.components.ChapterDownloadAction
import eu.kanade.presentation.updates.components.UpdatesQuickFilterRow
import eu.kanade.presentation.updates.components.compactUpdatesColumns
import eu.kanade.presentation.updates.components.rememberCompactRowDesign
import eu.kanade.presentation.updates.components.rememberNow
import eu.kanade.presentation.updates.components.rememberToday
import eu.kanade.presentation.updates.components.updatesCompactItems
import eu.kanade.tachiyomi.ui.updates.manga.MangaUpdatesItem
import eu.kanade.tachiyomi.ui.updates.manga.MangaUpdatesScreenModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tachiyomi.domain.updates.model.UpdatesQuickFilter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import kotlin.time.Duration.Companion.seconds

@Composable
fun MangaUpdatesCompactScreen(
    state: MangaUpdatesScreenModel.State,
    snackbarHostState: SnackbarHostState,
    onClickCover: (MangaUpdatesItem) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onInvertSelection: () -> Unit,
    onUpdateLibrary: () -> Boolean,
    onDownloadChapter: (List<MangaUpdatesItem>, ChapterDownloadAction) -> Unit,
    onMultiBookmarkClicked: (List<MangaUpdatesItem>, bookmark: Boolean) -> Unit,
    onMultiMarkAsReadClicked: (List<MangaUpdatesItem>, read: Boolean) -> Unit,
    onMultiDeleteClicked: (List<MangaUpdatesItem>) -> Unit,
    onGroupSelected: (List<MangaUpdatesItem>, Boolean) -> Unit,
    onUpdateSelected: (MangaUpdatesItem, Boolean, Boolean, Boolean) -> Unit,
    onOpenChapter: (MangaUpdatesItem) -> Unit,
    onQuickFilterSelected: (UpdatesQuickFilter) -> Unit,
    onOpenMoreFilters: () -> Unit,
) {
    BackHandler(enabled = state.selectionMode, onBack = { onSelectAll(false) })

    val unseenLabel = stringResource(MR.strings.unread)

    Scaffold(
        bottomBar = {
            DetailedMangaUpdatesBottomBar(
                selected = state.selected,
                onDownloadChapter = onDownloadChapter,
                onMultiBookmarkClicked = onMultiBookmarkClicked,
                onMultiMarkAsReadClicked = onMultiMarkAsReadClicked,
                onMultiDeleteClicked = onMultiDeleteClicked,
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
                            itemKey = ::mangaUpdateKey,
                        ) { group, position ->
                            MangaUpdatesCompactItem(
                                group = group,
                                now = now,
                                design = compactDesign,
                                position = position,
                                selectionMode = state.selectionMode,
                                onUpdateSelected = onUpdateSelected,
                                onGroupSelected = onGroupSelected,
                                onClickCover = onClickCover,
                                onClickUpdate = onOpenChapter,
                                onDownloadChapter = onDownloadChapter,
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}
