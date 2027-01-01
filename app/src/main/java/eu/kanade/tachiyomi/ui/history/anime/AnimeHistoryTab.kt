package eu.kanade.tachiyomi.ui.history.anime

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.history.HistoryEntry
import eu.kanade.domain.history.HistoryLayout
import eu.kanade.domain.history.HistoryMedia
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.HistoryDesign
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.entries.anime.DuplicateAnimeDialog
import eu.kanade.presentation.history.HistoryActions
import eu.kanade.presentation.history.HistoryDeleteAllDialog
import eu.kanade.presentation.history.HistoryDeleteDialog
import eu.kanade.presentation.history.HistoryScreen
import eu.kanade.presentation.history.anime.AnimeHistoryScreen
import eu.kanade.presentation.util.LocalNavigateUp
import eu.kanade.tachiyomi.ui.browse.anime.migration.anime.season.MigrateSeasonSelectScreen
import eu.kanade.tachiyomi.ui.browse.anime.migration.search.MigrateAnimeDialog
import eu.kanade.tachiyomi.ui.browse.anime.migration.search.MigrateAnimeDialogScreenModel
import eu.kanade.tachiyomi.ui.category.CategoriesTab
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastDialogs
import eu.kanade.tachiyomi.ui.entries.anime.cast.rememberAnimeCastController
import eu.kanade.tachiyomi.ui.history.historyLayoutAction
import eu.kanade.tachiyomi.ui.history.showHistoryRemoved
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

val resumeLastEpisodeSeenEvent = Channel<Unit>()

@Composable
fun Screen.animeHistoryTab(
    context: Context,
    fromMore: Boolean,
): TabContent {
    val snackbarHostState = remember { SnackbarHostState() }

    val navigator = LocalNavigator.currentOrThrow
    val screenModel = rememberScreenModel { AnimeHistoryScreenModel() }
    val state by screenModel.state.collectAsState()
    val searchQuery by screenModel.query.collectAsState()
    val cast = rememberAnimeCastController()
    val scope = rememberCoroutineScope()

    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val historyDesign by uiPreferences.historyDesign().collectPreferenceAsState()
    val legacyHistory = historyDesign == HistoryDesign.SYSTEM_DEFAULT
    val layout = when (historyDesign) {
        HistoryDesign.DETAILED -> HistoryLayout.Detailed
        HistoryDesign.COMPACT, HistoryDesign.SYSTEM_DEFAULT -> HistoryLayout.Compact
    }

    suspend fun openEpisode(context: Context, episode: Episode?) {
        val playerPreferences: PlayerPreferences by injectLazy()
        val extPlayer = playerPreferences.alwaysUseExternalPlayer().get()
        if (episode != null) {
            MainActivity.startPlayerActivity(context, episode.animeId, episode.id, extPlayer)
        } else {
            snackbarHostState.showSnackbar(context.stringResource(AYMR.strings.no_next_episode))
        }
    }

    val navigateUp: (() -> Unit)? = if (fromMore) LocalNavigateUp.current else null

    suspend fun castEpisode(episode: Episode) {
        val anime = screenModel.getAnime(episode.animeId) ?: return
        cast.send(anime, listOf(episode))
    }

    fun castEntries(entries: List<HistoryEntry>, onDispatched: () -> Unit) {
        scope.launch {
            val episodes = screenModel.castEpisodes(entries)
            if (episodes.isNotEmpty()) cast.send(episodes, onDispatched = onDispatched)
        }
    }

    fun playEntries(entries: List<HistoryEntry>) {
        scope.launch {
            val single = entries.singleOrNull()
            if (single != null) {
                openEpisode(context, screenModel.getEpisode(single.itemId))
            } else {
                context.startActivity(PlayerActivity.newQueueIntent(context, entries.map { it.titleId to it.itemId }))
            }
        }
    }

    val historyActions = HistoryActions(
        onClickCover = { navigator.push(AnimeScreen(it.titleId)) },
        onClickResume = {
            screenModel.getNextEpisodeForAnime(it.titleId, it.itemId, toCast = cast.castsTappedEpisodes)
        },
        onClickFavorite = { if (!it.isInLibrary) screenModel.addFavorite(it.titleId) },
        onRemove = { screenModel.removeFromHistory(it) },
        onRemoveTitle = screenModel::removeTitleFromHistory,
        onMarkSeen = { animeId, episodeIds -> screenModel.markEpisodesSeen(animeId, episodeIds) },
        onCast = if (cast.canSendEpisodes) {
            { screenModel.getNextEpisodeForAnime(it.titleId, it.itemId, toCast = true) }
        } else {
            null
        },
        onPlaySelected = ::playEntries,
        onCastSelected = ::castEntries.takeIf { cast.canSendEpisodes },
    )

    val clearHistoryAction = AppBar.Action(
        title = stringResource(MR.strings.pref_clear_history),
        icon = Icons.Outlined.DeleteSweep,
        onClick = { screenModel.setDialog(AnimeHistoryScreenModel.Dialog.DeleteAll) },
    )
    val toolbarActions = if (legacyHistory) {
        persistentListOf<AppBar.AppBarAction>(clearHistoryAction)
    } else {
        persistentListOf<AppBar.AppBarAction>(historyLayoutAction(), clearHistoryAction)
    }

    return TabContent(
        titleRes = AYMR.strings.label_anime_history,
        searchEnabled = true,
        content = { contentPadding, _ ->
            if (legacyHistory) {
                AnimeHistoryScreen(
                    state = state,
                    searchQuery = searchQuery,
                    snackbarHostState = snackbarHostState,
                    onClickCover = { navigator.push(AnimeScreen(it)) },
                    onClickResume = screenModel::getNextEpisodeForAnime,
                    onDialogChange = screenModel::setDialog,
                    onClickFavorite = screenModel::addFavorite,
                )
            } else {
                HistoryScreen(
                    content = state.historyContent,
                    media = HistoryMedia.Anime,
                    searchQuery = searchQuery,
                    snackbarHostState = snackbarHostState,
                    actions = historyActions,
                    contentPadding = contentPadding,
                    layout = layout,
                )
            }
            AnimeCastDialogs(cast)

            val onDismissRequest = { screenModel.setDialog(null) }
            when (val dialog = state.dialog) {
                is AnimeHistoryScreenModel.Dialog.Delete -> {
                    HistoryDeleteDialog(
                        onDismissRequest = onDismissRequest,
                        onDelete = { all ->
                            if (all) {
                                screenModel.removeAllFromHistory(dialog.history.animeId)
                            } else {
                                screenModel.removeFromHistory(dialog.history)
                            }
                        },
                        isManga = false,
                    )
                }
                is AnimeHistoryScreenModel.Dialog.DeleteAll -> {
                    HistoryDeleteAllDialog(
                        onDismissRequest = onDismissRequest,
                        onDelete = screenModel::removeAllHistory,
                    )
                }
                is AnimeHistoryScreenModel.Dialog.DuplicateAnime -> {
                    DuplicateAnimeDialog(
                        onDismissRequest = onDismissRequest,
                        onConfirm = {
                            screenModel.addFavorite(dialog.anime)
                        },
                        onOpenAnime = { navigator.push(AnimeScreen(dialog.duplicate.id)) },
                        onMigrate = {
                            screenModel.showMigrateDialog(dialog.anime, dialog.duplicate)
                        },
                    )
                }
                is AnimeHistoryScreenModel.Dialog.ChangeCategory -> {
                    ChangeCategoryDialog(
                        initialSelection = dialog.initialSelection,
                        onDismissRequest = onDismissRequest,
                        onEditCategories = { navigator.push(CategoriesTab) },
                        onConfirm = { include, _ ->
                            screenModel.moveAnimeToCategoriesAndAddToLibrary(dialog.anime, include)
                        },
                    )
                }
                is AnimeHistoryScreenModel.Dialog.Migrate -> {
                    MigrateAnimeDialog(
                        oldAnime = dialog.oldAnime,
                        newAnime = dialog.newAnime,
                        screenModel = MigrateAnimeDialogScreenModel(),
                        onDismissRequest = onDismissRequest,
                        onClickTitle = { navigator.push(AnimeScreen(dialog.oldAnime.id)) },
                        onClickSeasons = {
                            navigator.push(MigrateSeasonSelectScreen(dialog.oldAnime, dialog.newAnime))
                        },
                        onPopScreen = { navigator.replace(AnimeScreen(dialog.oldAnime.id)) },
                    )
                }
                null -> {}
            }

            LaunchedEffect(state.list) {
                if (state.list != null) {
                    (context as? MainActivity)?.ready = true
                }
            }

            LaunchedEffect(Unit) {
                var removalSnackbar: Job? = null
                screenModel.events.collect { e ->
                    when (e) {
                        is AnimeHistoryScreenModel.Event.OpenEpisode -> openEpisode(context, e.episode)
                        is AnimeHistoryScreenModel.Event.CastEpisode -> castEpisode(e.episode)
                        AnimeHistoryScreenModel.Event.InternalError ->
                            snackbarHostState.showSnackbar(context.stringResource(MR.strings.internal_error))
                        AnimeHistoryScreenModel.Event.HistoryCleared ->
                            snackbarHostState.showSnackbar(context.stringResource(MR.strings.clear_history_completed))
                        is AnimeHistoryScreenModel.Event.EntriesRemoved -> {
                            // Cancelling commits the previous removal and frees the host for this snackbar.
                            removalSnackbar?.cancelAndJoin()
                            removalSnackbar = launch {
                                snackbarHostState.showHistoryRemoved(
                                    message = context.stringResource(MR.strings.history_removed),
                                    undoLabel = context.stringResource(MR.strings.history_undo),
                                    onUndo = { screenModel.restoreHistory(e.historyIds) },
                                    onCommit = { screenModel.commitRemoval(e.historyIds) },
                                )
                            }
                        }
                    }
                }
            }

            LaunchedEffect(Unit) {
                resumeLastEpisodeSeenEvent.receiveAsFlow().collectLatest {
                    val episode = screenModel.getNextEpisode()
                    if (episode != null && cast.castsTappedEpisodes) {
                        castEpisode(episode)
                    } else {
                        openEpisode(context, episode)
                    }
                }
            }
        },
        actions = toolbarActions,
        navigateUp = navigateUp,
    )
}
