package eu.kanade.tachiyomi.ui.updates.anime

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
import androidx.compose.runtime.rememberCoroutineScope
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.UpdatesDesign
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.NavigatorAdaptiveSheet
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.entries.anime.EpisodeOptionsDialogScreen
import eu.kanade.presentation.more.settings.screen.appearance.UpdatesGridScreen
import eu.kanade.presentation.updates.AnimeUpdatesFilterDialog
import eu.kanade.presentation.updates.UpdatesDeleteConfirmationDialog
import eu.kanade.presentation.updates.anime.AnimeUpdateScreen
import eu.kanade.presentation.updates.anime.AnimeUpdatesCompactScreen
import eu.kanade.presentation.updates.anime.DetailedAnimeUpdatesScreen
import eu.kanade.presentation.util.LocalNavigateUp
import eu.kanade.presentation.util.pushOnce
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastDialogs
import eu.kanade.tachiyomi.ui.entries.anime.cast.rememberAnimeCastController
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.updates.updatesLayoutAction
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import mihon.feature.upcoming.anime.UpcomingAnimeScreen
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.updates.service.UpdatesPreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

@Composable
fun Screen.animeUpdatesTab(
    context: Context,
    fromMore: Boolean,
): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val screenModel = rememberScreenModel { AnimeUpdatesScreenModel() }
    val scope = rememberCoroutineScope()
    val state by screenModel.state.collectAsState()
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val updatesPreferences = remember { Injekt.get<UpdatesPreferences>() }
    val updatesDesign = remember { uiPreferences.updatesDesign() }
    val design by updatesDesign.collectPreferenceAsState()
    val cast = rememberAnimeCastController()

    val navigateUp: (() -> Unit)? = if (fromMore) LocalNavigateUp.current else null

    suspend fun openEpisode(updateItem: AnimeUpdatesItem, altPlayer: Boolean = false) {
        val playerPreferences: PlayerPreferences by injectLazy()
        val update = updateItem.update
        val extPlayer = playerPreferences.alwaysUseExternalPlayer().get() != altPlayer
        MainActivity.startPlayerActivity(context, update.animeId, update.episodeId, extPlayer)
    }

    fun castUpdates(updates: List<AnimeUpdatesItem>) {
        scope.launch {
            val episodes = screenModel.castEpisodes(updates)
            if (episodes.isNotEmpty()) {
                cast.send(episodes, onDispatched = { screenModel.toggleAllSelection(false) })
            }
        }
    }

    return TabContent(
        titleRes = AYMR.strings.label_anime_updates,
        searchEnabled = false,
        content = { contentPadding, _ ->
            when (design) {
                UpdatesDesign.DETAILED -> DetailedAnimeUpdatesScreen(
                    state = state,
                    snackbarHostState = screenModel.snackbarHostState,
                    onClickCover = { item -> navigator.push(AnimeScreen(item.update.animeId)) },
                    onSelectAll = screenModel::toggleAllSelection,
                    onInvertSelection = screenModel::invertSelection,
                    onUpdateLibrary = screenModel::updateLibrary,
                    onDownloadEpisode = screenModel::downloadEpisodes,
                    onMultiBookmarkClicked = screenModel::bookmarkUpdates,
                    onMultiFillermarkClicked = screenModel::fillermarkUpdates,
                    onMultiMarkAsSeenClicked = screenModel::markUpdatesSeen,
                    onMultiDeleteClicked = screenModel::showConfirmDeleteEpisodes,
                    onGroupSelected = screenModel::toggleGroupSelection,
                    onUpdateSelected = screenModel::toggleSelection,
                    onOpenEpisode = { updateItem: AnimeUpdatesItem, altPlayer: Boolean ->
                        scope.launchIO {
                            openEpisode(updateItem, altPlayer)
                        }
                        Unit
                    },
                    onCastClicked = ::castUpdates.takeIf { cast.canSendEpisodes },
                    onQuickFilterSelected = screenModel::setQuickFilter,
                    onOpenMoreFilters = screenModel::showFilterDialog,
                )

                UpdatesDesign.COMPACT -> AnimeUpdatesCompactScreen(
                    state = state,
                    snackbarHostState = screenModel.snackbarHostState,
                    onClickCover = { item -> navigator.push(AnimeScreen(item.update.animeId)) },
                    onSelectAll = screenModel::toggleAllSelection,
                    onInvertSelection = screenModel::invertSelection,
                    onUpdateLibrary = screenModel::updateLibrary,
                    onDownloadEpisode = screenModel::downloadEpisodes,
                    onMultiBookmarkClicked = screenModel::bookmarkUpdates,
                    onMultiFillermarkClicked = screenModel::fillermarkUpdates,
                    onMultiMarkAsSeenClicked = screenModel::markUpdatesSeen,
                    onMultiDeleteClicked = screenModel::showConfirmDeleteEpisodes,
                    onGroupSelected = screenModel::toggleGroupSelection,
                    onUpdateSelected = screenModel::toggleSelection,
                    onOpenEpisode = { updateItem: AnimeUpdatesItem, altPlayer: Boolean ->
                        scope.launchIO {
                            openEpisode(updateItem, altPlayer)
                        }
                        Unit
                    },
                    onCastClicked = ::castUpdates.takeIf { cast.canSendEpisodes },
                    onQuickFilterSelected = screenModel::setQuickFilter,
                    onOpenMoreFilters = screenModel::showFilterDialog,
                )

                UpdatesDesign.SYSTEM_DEFAULT -> AnimeUpdateScreen(
                    state = state,
                    snackbarHostState = screenModel.snackbarHostState,
                    lastUpdated = screenModel.lastUpdated,
                    onClickCover = { item -> navigator.push(AnimeScreen(item.update.animeId)) },
                    onSelectAll = screenModel::toggleAllSelection,
                    onInvertSelection = screenModel::invertSelection,
                    onUpdateLibrary = screenModel::updateLibrary,
                    onDownloadEpisode = screenModel::downloadEpisodes,
                    onMultiBookmarkClicked = screenModel::bookmarkUpdates,
                    onMultiFillermarkClicked = screenModel::fillermarkUpdates,
                    onMultiMarkAsSeenClicked = screenModel::markUpdatesSeen,
                    onMultiDeleteClicked = screenModel::showConfirmDeleteEpisodes,
                    onUpdateSelected = screenModel::toggleSelection,
                    onOpenEpisode = { updateItem: AnimeUpdatesItem, altPlayer: Boolean ->
                        scope.launchIO {
                            openEpisode(updateItem, altPlayer)
                        }
                        Unit
                    },
                    onCastClicked = ::castUpdates.takeIf { cast.canSendEpisodes },
                )
            }
            AnimeCastDialogs(cast)

            val onDismissDialog = { screenModel.setDialog(null) }
            when (val dialog = state.dialog) {
                is AnimeUpdatesScreenModel.Dialog.FilterSheet -> {
                    AnimeUpdatesFilterDialog(
                        onDismissRequest = onDismissDialog,
                        preferences = updatesPreferences,
                    )
                }
                is AnimeUpdatesScreenModel.Dialog.DeleteConfirmation -> {
                    UpdatesDeleteConfirmationDialog(
                        onDismissRequest = onDismissDialog,
                        onConfirm = { screenModel.deleteEpisodes(dialog.toDelete) },
                        isManga = false,
                    )
                }
                is AnimeUpdatesScreenModel.Dialog.ShowQualities -> {
                    EpisodeOptionsDialogScreen.onDismissDialog = onDismissDialog
                    NavigatorAdaptiveSheet(
                        screen = EpisodeOptionsDialogScreen(
                            useExternalDownloader = screenModel.useExternalDownloader,
                            episodeTitle = dialog.episodeTitle,
                            episodeId = dialog.episodeId,
                            animeId = dialog.animeId,
                            sourceId = dialog.sourceId,
                        ),
                        onDismissRequest = onDismissDialog,
                    )
                }
                null -> {}
            }

            LaunchedEffect(Unit) {
                screenModel.events.collectLatest { event ->
                    when (event) {
                        AnimeUpdatesScreenModel.Event.InternalError -> screenModel.snackbarHostState.showSnackbar(
                            context.stringResource(
                                MR.strings.internal_error,
                            ),
                        )
                        is AnimeUpdatesScreenModel.Event.LibraryUpdateTriggered -> {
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
                    onClick = { navigator.push(UpcomingAnimeScreen()) },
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
