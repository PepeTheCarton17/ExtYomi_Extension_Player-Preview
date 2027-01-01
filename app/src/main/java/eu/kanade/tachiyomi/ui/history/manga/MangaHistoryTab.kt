package eu.kanade.tachiyomi.ui.history.manga

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import eu.kanade.presentation.entries.manga.DuplicateMangaDialog
import eu.kanade.presentation.history.HistoryActions
import eu.kanade.presentation.history.HistoryDeleteAllDialog
import eu.kanade.presentation.history.HistoryDeleteDialog
import eu.kanade.presentation.history.HistoryScreen
import eu.kanade.presentation.history.manga.MangaHistoryScreen
import eu.kanade.presentation.util.LocalNavigateUp
import eu.kanade.tachiyomi.ui.browse.manga.migration.search.MigrateMangaDialog
import eu.kanade.tachiyomi.ui.browse.manga.migration.search.MigrateMangaDialogScreenModel
import eu.kanade.tachiyomi.ui.category.CategoriesTab
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import eu.kanade.tachiyomi.ui.history.historyLayoutAction
import eu.kanade.tachiyomi.ui.history.showHistoryRemoved
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.items.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

val resumeLastChapterReadEvent = Channel<Unit>()

@Composable
fun Screen.mangaHistoryTab(
    context: Context,
    fromMore: Boolean,
    // When true this is the novel-only history feed shown alongside the manga one.
    novelOnly: Boolean = false,
): TabContent {
    val snackbarHostState = remember { SnackbarHostState() }

    val navigator = LocalNavigator.currentOrThrow
    val screenModel = rememberScreenModel(tag = "novel-history".takeIf { novelOnly }) {
        MangaHistoryScreenModel(novelOnly = novelOnly)
    }
    val state by screenModel.state.collectAsState()
    val searchQuery by screenModel.query.collectAsState()

    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val historyDesign by uiPreferences.historyDesign().collectPreferenceAsState()
    val legacyHistory = historyDesign == HistoryDesign.SYSTEM_DEFAULT
    val layout = when (historyDesign) {
        HistoryDesign.DETAILED -> HistoryLayout.Detailed
        HistoryDesign.COMPACT, HistoryDesign.SYSTEM_DEFAULT -> HistoryLayout.Compact
    }

    suspend fun openChapter(context: Context, chapter: Chapter?) {
        if (chapter != null) {
            val intent = ReaderActivity.newIntent(context, chapter.mangaId, chapter.id)
            context.startActivity(intent)
        } else {
            snackbarHostState.showSnackbar(context.stringResource(MR.strings.no_next_chapter))
        }
    }

    val navigateUp: (() -> Unit)? = if (fromMore) LocalNavigateUp.current else null

    fun readEntries(entries: List<HistoryEntry>) {
        val entry = entries.maxByOrNull { it.viewedAt } ?: return
        context.startActivity(ReaderActivity.newIntent(context, entry.titleId, entry.itemId))
    }

    val historyActions = HistoryActions(
        onClickCover = { navigator.push(MangaScreen(it.titleId)) },
        onClickResume = { screenModel.getNextChapterForManga(it.titleId, it.itemId) },
        onClickFavorite = { if (!it.isInLibrary) screenModel.addFavorite(it.titleId) },
        onRemove = { screenModel.removeFromHistory(it) },
        onRemoveTitle = screenModel::removeTitleFromHistory,
        onMarkSeen = screenModel::markChaptersRead,
        onCast = null,
        onPlaySelected = ::readEntries,
        onCastSelected = null,
    )

    val clearHistoryAction = AppBar.Action(
        title = stringResource(MR.strings.pref_clear_history),
        icon = Icons.Outlined.DeleteSweep,
        onClick = { screenModel.setDialog(MangaHistoryScreenModel.Dialog.DeleteAll) },
    )
    val toolbarActions = if (legacyHistory) {
        persistentListOf<AppBar.AppBarAction>(clearHistoryAction)
    } else {
        persistentListOf<AppBar.AppBarAction>(historyLayoutAction(), clearHistoryAction)
    }

    return TabContent(
        titleRes = if (novelOnly) AYMR.strings.label_novel else AYMR.strings.label_history,
        searchEnabled = true,
        // The novel tab sits at index 2 where the legacy anime/manga (% 2) search mapping breaks, so
        // it carries its own search binding.
        searchQuery = if (novelOnly) searchQuery else null,
        onChangeSearchQuery = if (novelOnly) screenModel::search else null,
        content = { contentPadding, _ ->
            if (legacyHistory) {
                MangaHistoryScreen(
                    state = state,
                    searchQuery = searchQuery,
                    snackbarHostState = snackbarHostState,
                    onClickCover = { navigator.push(MangaScreen(it)) },
                    onClickResume = screenModel::getNextChapterForManga,
                    onDialogChange = screenModel::setDialog,
                    onClickFavorite = screenModel::addFavorite,
                )
            } else {
                HistoryScreen(
                    content = state.historyContent,
                    media = HistoryMedia.Manga,
                    searchQuery = searchQuery,
                    snackbarHostState = snackbarHostState,
                    actions = historyActions,
                    contentPadding = contentPadding,
                    layout = layout,
                )
            }

            val onDismissRequest = { screenModel.setDialog(null) }
            when (val dialog = state.dialog) {
                is MangaHistoryScreenModel.Dialog.Delete -> {
                    HistoryDeleteDialog(
                        onDismissRequest = onDismissRequest,
                        onDelete = { all ->
                            if (all) {
                                screenModel.removeAllFromHistory(dialog.history.mangaId)
                            } else {
                                screenModel.removeFromHistory(dialog.history)
                            }
                        },
                        isManga = true,
                    )
                }
                is MangaHistoryScreenModel.Dialog.DeleteAll -> {
                    HistoryDeleteAllDialog(
                        onDismissRequest = onDismissRequest,
                        onDelete = screenModel::removeAllHistory,
                    )
                }
                is MangaHistoryScreenModel.Dialog.DuplicateManga -> {
                    DuplicateMangaDialog(
                        onDismissRequest = onDismissRequest,
                        onConfirm = {
                            screenModel.addFavorite(dialog.manga)
                        },
                        onOpenManga = { navigator.push(MangaScreen(dialog.duplicate.id)) },
                        onMigrate = {
                            screenModel.showMigrateDialog(dialog.manga, dialog.duplicate)
                        },
                    )
                }
                is MangaHistoryScreenModel.Dialog.ChangeCategory -> {
                    ChangeCategoryDialog(
                        initialSelection = dialog.initialSelection,
                        onDismissRequest = onDismissRequest,
                        onEditCategories = {
                            navigator.push(CategoriesTab)
                            CategoriesTab.showMangaCategory()
                        },
                        onConfirm = { include, _ ->
                            screenModel.moveMangaToCategoriesAndAddToLibrary(dialog.manga, include)
                        },
                    )
                }
                is MangaHistoryScreenModel.Dialog.Migrate -> {
                    MigrateMangaDialog(
                        oldManga = dialog.oldManga,
                        newManga = dialog.newManga,
                        screenModel = MigrateMangaDialogScreenModel(),
                        onDismissRequest = onDismissRequest,
                        onClickTitle = { navigator.push(MangaScreen(dialog.oldManga.id)) },
                        onPopScreen = { navigator.replace(MangaScreen(dialog.newManga.id)) },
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
                        MangaHistoryScreenModel.Event.InternalError ->
                            snackbarHostState.showSnackbar(context.stringResource(MR.strings.internal_error))
                        MangaHistoryScreenModel.Event.HistoryCleared ->
                            snackbarHostState.showSnackbar(context.stringResource(MR.strings.clear_history_completed))
                        is MangaHistoryScreenModel.Event.OpenChapter -> openChapter(context, e.chapter)
                        is MangaHistoryScreenModel.Event.EntriesRemoved -> {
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
                resumeLastChapterReadEvent.receiveAsFlow().collectLatest {
                    openChapter(context, screenModel.getNextChapter())
                }
            }
        },
        actions = toolbarActions,
        navigateUp = navigateUp,
    )
}
