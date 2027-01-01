package eu.kanade.tachiyomi.ui.updates.manga

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.UpdatesDesign
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.more.settings.screen.appearance.UpdatesGridScreen
import eu.kanade.presentation.updates.UpdatesDeleteConfirmationDialog
import eu.kanade.presentation.updates.UpdatesFilterDialog
import eu.kanade.presentation.updates.manga.DetailedMangaUpdatesScreen
import eu.kanade.presentation.updates.manga.MangaUpdateScreen
import eu.kanade.presentation.updates.manga.MangaUpdatesCompactScreen
import eu.kanade.presentation.util.LocalNavigateUp
import eu.kanade.presentation.util.pushOnce
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.updates.updatesLayoutAction
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.collectLatest
import mihon.feature.upcoming.manga.UpcomingMangaScreen
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.updates.service.UpdatesPreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

@Composable
fun Screen.mangaUpdatesTab(
    context: Context,
    fromMore: Boolean,
    // When true this is the novel-only updates feed shown alongside the manga one.
    novelOnly: Boolean = false,
): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val screenModel = rememberScreenModel(tag = "novel-updates".takeIf { novelOnly }) {
        MangaUpdatesScreenModel(novelOnly = novelOnly)
    }
    val state by screenModel.state.collectAsState()
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val updatesPreferences = remember { Injekt.get<UpdatesPreferences>() }
    val updatesDesign = remember { uiPreferences.updatesDesign() }
    val design by updatesDesign.collectPreferenceAsState()

    val navigateUp: (() -> Unit)? = if (fromMore) LocalNavigateUp.current else null

    return TabContent(
        titleRes = if (novelOnly) AYMR.strings.label_novel else AYMR.strings.label_updates,
        searchEnabled = false,
        content = { contentPadding, _ ->
            val openChapter: (MangaUpdatesItem) -> Unit = {
                val intent =
                    ReaderActivity.newIntent(context, it.update.mangaId, it.update.chapterId)
                context.startActivity(intent)
            }
            when (design) {
                UpdatesDesign.DETAILED -> DetailedMangaUpdatesScreen(
                    state = state,
                    snackbarHostState = screenModel.snackbarHostState,
                    onClickCover = { item -> navigator.push(MangaScreen(item.update.mangaId)) },
                    onSelectAll = screenModel::toggleAllSelection,
                    onInvertSelection = screenModel::invertSelection,
                    onUpdateLibrary = screenModel::updateLibrary,
                    onDownloadChapter = screenModel::downloadChapters,
                    onMultiBookmarkClicked = screenModel::bookmarkUpdates,
                    onMultiMarkAsReadClicked = screenModel::markUpdatesRead,
                    onMultiDeleteClicked = screenModel::showConfirmDeleteChapters,
                    onGroupSelected = screenModel::toggleGroupSelection,
                    onUpdateSelected = screenModel::toggleSelection,
                    onOpenChapter = openChapter,
                    onQuickFilterSelected = screenModel::setQuickFilter,
                    onOpenMoreFilters = screenModel::showFilterDialog,
                )

                UpdatesDesign.COMPACT -> MangaUpdatesCompactScreen(
                    state = state,
                    snackbarHostState = screenModel.snackbarHostState,
                    onClickCover = { item -> navigator.push(MangaScreen(item.update.mangaId)) },
                    onSelectAll = screenModel::toggleAllSelection,
                    onInvertSelection = screenModel::invertSelection,
                    onUpdateLibrary = screenModel::updateLibrary,
                    onDownloadChapter = screenModel::downloadChapters,
                    onMultiBookmarkClicked = screenModel::bookmarkUpdates,
                    onMultiMarkAsReadClicked = screenModel::markUpdatesRead,
                    onMultiDeleteClicked = screenModel::showConfirmDeleteChapters,
                    onGroupSelected = screenModel::toggleGroupSelection,
                    onUpdateSelected = screenModel::toggleSelection,
                    onOpenChapter = openChapter,
                    onQuickFilterSelected = screenModel::setQuickFilter,
                    onOpenMoreFilters = screenModel::showFilterDialog,
                )

                UpdatesDesign.SYSTEM_DEFAULT -> MangaUpdateScreen(
                    state = state,
                    snackbarHostState = screenModel.snackbarHostState,
                    lastUpdated = screenModel.lastUpdated,
                    onClickCover = { item -> navigator.push(MangaScreen(item.update.mangaId)) },
                    onSelectAll = screenModel::toggleAllSelection,
                    onInvertSelection = screenModel::invertSelection,
                    onUpdateLibrary = screenModel::updateLibrary,
                    onDownloadChapter = screenModel::downloadChapters,
                    onMultiBookmarkClicked = screenModel::bookmarkUpdates,
                    onMultiMarkAsReadClicked = screenModel::markUpdatesRead,
                    onMultiDeleteClicked = screenModel::showConfirmDeleteChapters,
                    onUpdateSelected = screenModel::toggleSelection,
                    onOpenChapter = openChapter,
                )
            }

            val onDismissDialog = { screenModel.setDialog(null) }
            when (val dialog = state.dialog) {
                is MangaUpdatesScreenModel.Dialog.FilterSheet -> {
                    UpdatesFilterDialog(
                        onDismissRequest = onDismissDialog,
                        preferences = updatesPreferences,
                        novelOnly = novelOnly,
                    )
                }
                is MangaUpdatesScreenModel.Dialog.DeleteConfirmation -> {
                    UpdatesDeleteConfirmationDialog(
                        onDismissRequest = onDismissDialog,
                        onConfirm = { screenModel.deleteChapters(dialog.toDelete) },
                        isManga = true,
                    )
                }
                null -> {}
            }

            LaunchedEffect(Unit) {
                screenModel.events.collectLatest { event ->
                    when (event) {
                        MangaUpdatesScreenModel.Event.InternalError -> screenModel.snackbarHostState.showSnackbar(
                            context.stringResource(
                                MR.strings.internal_error,
                            ),
                        )
                        is MangaUpdatesScreenModel.Event.LibraryUpdateTriggered -> {
                            val msg = if (event.started) {
                                MR.strings.updating_library
                            } else {
                                MR.strings.update_already_running
                            }
                            screenModel.snackbarHostState.showSnackbar(context.stringResource(msg))
                        }
                    }
                }
            }

            LaunchedEffect(state.selectionMode) {
                HomeScreen.showBottomNav(!state.selectionMode)
            }

            LaunchedEffect(state.isLoading) {
                if (!state.isLoading) {
                    (context as? MainActivity)?.ready = true
                }
            }
            DisposableEffect(Unit) {
                screenModel.resetNewUpdatesCount()

                onDispose {
                    screenModel.resetNewUpdatesCount()
                }
            }
        },
        actions =
        if (screenModel.state.collectAsState().value.selected.isNotEmpty()) {
            persistentListOf(
                AppBar.Action(
                    title = stringResource(MR.strings.action_select_all),
                    icon = Icons.Outlined.SelectAll,
                    onClick = { screenModel.toggleAllSelection(true) },
                ),
                AppBar.Action(
                    title = stringResource(MR.strings.action_select_inverse),
                    icon = Icons.Outlined.FlipToBack,
                    onClick = { screenModel.invertSelection() },
                ),
            )
        } else {
            persistentListOf(
                updatesLayoutAction(),
                AppBar.Action(
                    title = stringResource(MR.strings.action_view_upcoming),
                    icon = Icons.Outlined.CalendarMonth,
                    onClick = { navigator.push(UpcomingMangaScreen()) },
                ),
                AppBar.Action(
                    title = stringResource(MR.strings.action_update_library),
                    icon = Icons.Outlined.Refresh,
                    onClick = { screenModel.updateLibrary() },
                ),
                AppBar.Action(
                    title = stringResource(TLMR.strings.updates_appearance_settings_title),
                    icon = Icons.Outlined.Tune,
                    onClick = { navigator.pushOnce(UpdatesGridScreen()) },
                ),
            )
        },
        navigateUp = navigateUp,
    )
}
