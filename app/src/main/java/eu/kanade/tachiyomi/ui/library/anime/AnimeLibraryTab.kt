package eu.kanade.tachiyomi.ui.library.anime

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.graphics.ExperimentalAnimationGraphicsApi
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.util.fastAll
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.entries.anime.components.cast.CastEpisode
import eu.kanade.presentation.entries.components.DeleteRemovedDownloadsDialog
import eu.kanade.presentation.entries.components.LibraryBottomActionMenu
import eu.kanade.presentation.entries.components.LibrarySelectionActionsPopup
import eu.kanade.presentation.library.DeleteLibraryEntryDialog
import eu.kanade.presentation.library.anime.AnimeLibraryContent
import eu.kanade.presentation.library.anime.AnimeLibrarySettingsDialog
import eu.kanade.presentation.library.components.FolderActionsDialog
import eu.kanade.presentation.library.components.LibrarySelectionAnchorState
import eu.kanade.presentation.library.components.LibraryToolbar
import eu.kanade.presentation.library.components.RenameFolderDialog
import eu.kanade.presentation.library.components.SeriesGroupDialog
import eu.kanade.presentation.more.onboarding.GETTING_STARTED_URL
import eu.kanade.presentation.util.LocalNavigateUp
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.library.anime.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.ui.browse.anime.source.globalsearch.GlobalAnimeSearchScreen
import eu.kanade.tachiyomi.ui.category.CategoriesTab
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastDialogs
import eu.kanade.tachiyomi.ui.entries.anime.cast.rememberAnimeCastController
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.library.LocalUnifiedLibraryCategoryTabsVisible
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.util.standalone.sync.StandaloneAutoSync
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.library.anime.LibraryAnime
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.library.service.LibraryPreferences.Companion.ENTRY_OUTSIDE_RELEASE_PERIOD
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.source.local.entries.anime.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import kotlin.math.roundToInt

data object AnimeLibraryTab : Tab {

    @OptIn(ExperimentalAnimationGraphicsApi::class)
    override val options: TabOptions
        @Composable
        get() {
            val title = AYMR.strings.label_anime_library
            val isSelected = LocalTabNavigator.current.current.key == key
            val image = AnimatedImageVector.animatedVectorResource(
                R.drawable.anim_animelibrary_leave,
            )
            return TabOptions(
                index = 0u,
                title = stringResource(title),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    override suspend fun onReselect(navigator: Navigator) {
        requestOpenSettingsSheet()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current

        val screenModel = rememberScreenModel { AnimeLibraryScreenModel() }
        val settingsScreenModel = rememberScreenModel { AnimeLibrarySettingsScreenModel() }
        val state by screenModel.state.collectAsState()
        val cast = rememberAnimeCastController()

        val snackbarHostState = remember { SnackbarHostState() }
        val selectionAnchorState = remember { LibrarySelectionAnchorState() }
        var bottomBarTop by remember { mutableStateOf<Int?>(null) }

        // Custom cover picker for a selected series group.
        var pendingCoverSeries by remember { mutableStateOf<String?>(null) }
        val groupCoverPicker = rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent(),
        ) { uri ->
            val series = pendingCoverSeries
            pendingCoverSeries = null
            if (uri != null && series != null) {
                screenModel.setSeriesCover(series, uri, context)
            }
        }

        val libraryPreferences = remember { Injekt.get<LibraryPreferences>() }
        val updateRestrictions by remember { libraryPreferences.autoUpdateItemRestrictions() }.collectAsState()
        val manualUpdateChecksEverything by remember {
            libraryPreferences.manualUpdateIgnoresReleasePeriod()
        }.collectAsState()

        fun startUpdate(category: Category?, checkEveryEntry: Boolean): Boolean {
            val started = AnimeLibraryUpdateJob.startNow(
                context = context,
                category = category,
                checkEveryEntry = checkEveryEntry,
            )
            scope.launch {
                val msgRes = when {
                    !started -> MR.strings.update_already_running
                    category == null -> MR.strings.updating_library
                    else -> MR.strings.updating_category
                }
                snackbarHostState.showSnackbar(context.stringResource(msgRes))
            }
            return started
        }
        val onClickRefresh: (Category?) -> Boolean = { startUpdate(it, checkEveryEntry = false) }
        val onClickCheckEveryEntry: (() -> Unit)? = if (
            ENTRY_OUTSIDE_RELEASE_PERIOD in updateRestrictions && !manualUpdateChecksEverything
        ) {
            { startUpdate(null, checkEveryEntry = true) }
        } else {
            null
        }

        val onClickSync: () -> Unit = {
            scope.launchIO {
                // A big library can take minutes to merge, so acknowledge the tap immediately.
                scope.launchIO {
                    snackbarHostState.showSnackbar(
                        message = context.stringResource(MR.strings.standalone_sync_working),
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                val result = runCatching { StandaloneAutoSync.runNow(context.applicationContext) }
                    .getOrElse { Result.failure(it) }
                snackbarHostState.currentSnackbarData?.dismiss()
                val text = result.fold(
                    onSuccess = { detail ->
                        if (detail.isNotBlank()) {
                            context.stringResource(
                                MR.strings.standalone_sync_success_detail,
                                detail,
                            )
                        } else {
                            context.stringResource(MR.strings.standalone_sync_success)
                        }
                    },
                    onFailure = { error ->
                        val detail = error.message?.takeIf { it.isNotBlank() }
                        if (detail == null) {
                            context.stringResource(MR.strings.standalone_sync_failed)
                        } else {
                            context.stringResource(MR.strings.standalone_sync_error_detail, detail)
                        }
                    },
                )
                snackbarHostState.showSnackbar(text)
            }
        }

        suspend fun openEpisode(episode: Episode) {
            val playerPreferences: PlayerPreferences by injectLazy()
            val extPlayer = playerPreferences.alwaysUseExternalPlayer().get()
            MainActivity.startPlayerActivity(context, episode.animeId, episode.id, extPlayer)
        }

        fun castSelection() {
            scope.launch {
                val episodes = withIOContext {
                    state.selection.mapNotNull { item ->
                        screenModel.getNextUnseenEpisode(item.anime)?.let { CastEpisode(item.anime, it) }
                    }
                }
                if (episodes.isEmpty()) {
                    context.toast(TLMR.strings.cast_library_nothing_to_watch)
                } else {
                    cast.send(episodes, toQueue = true, onDispatched = screenModel::clearSelection)
                }
            }
        }

        val fromMore = NavTab.Anime.prefKey !in currentBottomNavTabs() &&
            !LocalUnifiedLibraryCategoryTabsVisible.current
        val navigateUp: (() -> Unit)? = if (fromMore) LocalNavigateUp.current else null

        val defaultTitle = stringResource(AYMR.strings.label_anime_library)

        // Hoisted so both the normal library and the drill-in folder view share the same behaviour.
        val onContinueWatching: ((LibraryAnime) -> Unit)? = if (state.showAnimeContinueButton) {
            { entry: LibraryAnime ->
                scope.launch {
                    val episode = withIOContext { screenModel.getNextUnseenEpisode(entry.anime) } ?: return@launch
                    if (cast.castsTappedEpisodes) {
                        cast.send(entry.anime, listOf(episode))
                    } else {
                        openEpisode(episode)
                    }
                }
                Unit
            }
        } else {
            null
        }

        val onToggleSelection: (LibraryAnime) -> Unit = { anime ->
            val wasSelected = state.selection.any { it.id == anime.id }
            screenModel.toggleSelection(anime)
            if (!wasSelected) {
                selectionAnchorState.anchor(anime.id)
            }
        }
        val onToggleRangeSelection: (LibraryAnime) -> Unit = { anime ->
            screenModel.toggleRangeSelection(anime)
            selectionAnchorState.anchor(anime.id)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        val pinnedSelection = state.selection.isNotEmpty() &&
            state.selection.fastAll { it.id.toString() in state.pinnedIds }
        val groupedSelection = state.selection.isNotEmpty() &&
            state.selection.fastAll { it.id in state.seriesIds }
        val hasGroupCoverSelection = screenModel.selectionHasSeriesCover()
        val onSetGroupCoverClicked: (() -> Unit)? = screenModel.selectedSingleSeriesName()?.let { name ->
            {
                pendingCoverSeries = name
                groupCoverPicker.launch("image/*")
            }
        }
        val onRemoveGroupCoverClicked: () -> Unit = {
            screenModel.selectedSingleSeriesName()?.let(screenModel::removeSeriesCover)
        }

        LaunchedEffect(state.selection) {
            val anchorId = selectionAnchorState.anchorId
            when {
                state.selection.isEmpty() -> selectionAnchorState.clear()
                anchorId == null || state.selection.none { it.id == anchorId } -> {
                    selectionAnchorState.anchor(state.selection.last().id)
                }
            }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                if (state.openFolder != null) {
                    AppBar(
                        title = state.openFolder,
                        navigateUp = screenModel::closeFolder,
                        actions = {
                            val folder = state.openFolder
                            val changeCover = stringResource(MR.strings.action_change_group_cover)
                            val removeCover = stringResource(MR.strings.action_remove_group_cover)
                            val rename = stringResource(MR.strings.action_rename_folder)
                            val disband = stringResource(MR.strings.action_disband_folder)
                            AppBarActions(
                                actions = buildList {
                                    add(
                                        AppBar.OverflowAction(changeCover) {
                                            pendingCoverSeries = folder
                                            groupCoverPicker.launch("image/*")
                                        },
                                    )
                                    if (screenModel.folderHasCover(folder)) {
                                        add(
                                            AppBar.OverflowAction(removeCover) {
                                                folder?.let(screenModel::removeSeriesCover)
                                            },
                                        )
                                    }
                                    add(
                                        AppBar.OverflowAction(rename) {
                                            folder?.let(screenModel::showRenameFolderDialog)
                                        },
                                    )
                                    add(
                                        AppBar.OverflowAction(disband) {
                                            folder?.let(screenModel::disbandFolder)
                                        },
                                    )
                                }.toImmutableList(),
                            )
                        },
                        actionModeCounter = state.selection.size,
                        onCancelActionMode = screenModel::clearSelection,
                        scrollBehavior = scrollBehavior,
                    )
                } else {
                    val title = state.getToolbarTitle(
                        defaultTitle = defaultTitle,
                        defaultCategoryTitle = stringResource(MR.strings.label_default),
                        page = screenModel.activeCategoryIndex,
                    )
                    val tabVisible = state.showCategoryTabs && state.categories.size > 1
                    LibraryToolbar(
                        hasActiveFilters = state.hasActiveFilters,
                        selectedCount = state.selection.size,
                        title = title,
                        onClickUnselectAll = screenModel::clearSelection,
                        onClickSelectAll = { screenModel.selectAll(screenModel.activeCategoryIndex) },
                        onClickInvertSelection = {
                            screenModel.invertSelection(
                                screenModel.activeCategoryIndex,
                            )
                        },
                        onClickFilter = screenModel::showSettingsDialog,
                        onClickRefresh = {
                            onClickRefresh(
                                state.categories[screenModel.activeCategoryIndex],
                            )
                        },
                        onClickGlobalUpdate = { onClickRefresh(null) },
                        onClickCheckEveryEntry = onClickCheckEveryEntry,
                        onClickSync = onClickSync,
                        onClickOpenRandomEntry = {
                            scope.launch {
                                val randomItem = screenModel.getRandomAnimelibItemForCurrentCategory()
                                if (randomItem != null) {
                                    navigator.push(AnimeScreen(randomItem.libraryAnime.anime.id))
                                } else {
                                    snackbarHostState.showSnackbar(
                                        context.stringResource(MR.strings.information_no_entries_found),
                                    )
                                }
                            }
                        },
                        searchQuery = state.searchQuery,
                        onSearchQueryChange = screenModel::search,
                        scrollBehavior = scrollBehavior.takeIf { !tabVisible }, // For scroll overlay when no tab
                        navigateUp = navigateUp,
                    )
                }
            },
            bottomBar = {
                LibraryBottomActionMenu(
                    modifier = Modifier.onGloballyPositioned { coordinates ->
                        bottomBarTop = coordinates.boundsInWindow().top.roundToInt()
                    },
                    visible = state.selectionMode,
                    onChangeCategoryClicked = screenModel::openChangeCategoryDialog,
                    onMarkAsViewedClicked = { screenModel.markSeenSelection(true) },
                    onMarkAsUnviewedClicked = { screenModel.markSeenSelection(false) },
                    onDownloadClicked = screenModel::runDownloadActionSelection
                        .takeIf { state.selection.fastAll { !it.anime.isLocal() } },
                    onDeleteClicked = screenModel::openDeleteAnimeDialog,
                    onPinClicked = screenModel::togglePinSelection,
                    onGroupIntoSeriesClicked = screenModel::openGroupIntoSeriesDialog,
                    onUngroupClicked = screenModel::ungroupSelection,
                    onSetGroupCoverClicked = onSetGroupCoverClicked,
                    onRemoveGroupCoverClicked = onRemoveGroupCoverClicked,
                    pinned = pinnedSelection,
                    grouped = groupedSelection,
                    hasGroupCover = hasGroupCoverSelection,
                    isManga = false,
                    onCastClicked = ::castSelection.takeIf { cast.canSendEpisodes },
                )
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { contentPadding ->
            when {
                state.isLoading -> LoadingScreen(Modifier.padding(contentPadding))
                state.openFolder != null -> {
                    val folderCategory = remember(state.openFolder) {
                        Category(id = -1L, name = state.openFolder.orEmpty(), order = 0L, flags = 0L, hidden = false)
                    }
                    AnimeLibraryContent(
                        categories = listOf(folderCategory),
                        searchQuery = null,
                        selection = state.selection,
                        selectionAnchor = selectionAnchorState,
                        contentPadding = contentPadding,
                        currentPage = { 0 },
                        hasActiveFilters = false,
                        showPageTabs = false,
                        onChangeCurrentPage = {},
                        onAnimeClicked = { navigator.push(AnimeScreen(it)) },
                        onOpenFolder = {},
                        onFolderLongClick = {},
                        onContinueWatchingClicked = onContinueWatching,
                        onToggleSelection = onToggleSelection,
                        onToggleRangeSelection = onToggleRangeSelection,
                        onRefresh = { false },
                        onGlobalSearchClicked = {},
                        getNumberOfAnimeForCategory = { null },
                        getDisplayMode = { screenModel.getDisplayMode() },
                        getColumnsForOrientation = {
                            screenModel.getColumnsPreferenceForCurrentOrientation(it)
                        },
                    ) { state.openFolderItems() }
                }
                state.searchQuery.isNullOrEmpty() && !state.hasActiveFilters && state.isLibraryEmpty -> {
                    val handler = LocalUriHandler.current
                    EmptyScreen(
                        stringRes = MR.strings.information_empty_library,
                        modifier = Modifier.padding(contentPadding),
                        actions = persistentListOf(
                            EmptyScreenAction(
                                stringRes = MR.strings.getting_started_guide,
                                icon = Icons.AutoMirrored.Outlined.HelpOutline,
                                onClick = { handler.openUri(GETTING_STARTED_URL) },
                            ),
                        ),
                    )
                }
                else -> {
                    AnimeLibraryContent(
                        categories = state.categories,
                        searchQuery = state.searchQuery,
                        selection = state.selection,
                        selectionAnchor = selectionAnchorState,
                        contentPadding = contentPadding,
                        currentPage = { screenModel.activeCategoryIndex },
                        hasActiveFilters = state.hasActiveFilters,
                        showPageTabs = state.showCategoryTabs ||
                            !state.searchQuery.isNullOrEmpty() ||
                            LocalUnifiedLibraryCategoryTabsVisible.current,
                        onChangeCurrentPage = { screenModel.activeCategoryIndex = it },
                        onAnimeClicked = { navigator.push(AnimeScreen(it)) },
                        onOpenFolder = screenModel::openFolder,
                        onFolderLongClick = screenModel::showFolderActionsDialog,
                        onContinueWatchingClicked = onContinueWatching,
                        onToggleSelection = onToggleSelection,
                        onToggleRangeSelection = onToggleRangeSelection,
                        onRefresh = onClickRefresh,
                        onGlobalSearchClicked = {
                            navigator.push(
                                GlobalAnimeSearchScreen(screenModel.state.value.searchQuery ?: ""),
                            )
                        },
                        getNumberOfAnimeForCategory = { state.getAnimeCountForCategory(it) },
                        getDisplayMode = { screenModel.getDisplayMode() },
                        getColumnsForOrientation = {
                            screenModel.getColumnsPreferenceForCurrentOrientation(
                                it,
                            )
                        },
                    ) { state.getAnimelibItemsByPage(it) }
                }
            }
        }

        LibrarySelectionActionsPopup(
            visible = state.selectionMode && state.dialog == null,
            anchorState = selectionAnchorState,
            bottomBarTop = bottomBarTop,
            pinned = pinnedSelection,
            grouped = groupedSelection,
            hasGroupCover = hasGroupCoverSelection,
            onPinClicked = screenModel::togglePinSelection,
            onUngroupClicked = screenModel::ungroupSelection,
            onGroupIntoSeriesClicked = screenModel::openGroupIntoSeriesDialog,
            onSetGroupCoverClicked = onSetGroupCoverClicked,
            onRemoveGroupCoverClicked = onRemoveGroupCoverClicked,
            onChangeCategoryClicked = screenModel::openChangeCategoryDialog,
        )

        val onDismissRequest = screenModel::closeDialog
        when (val dialog = state.dialog) {
            is AnimeLibraryScreenModel.Dialog.SettingsSheet -> run {
                val category = state.categories.getOrNull(screenModel.activeCategoryIndex)
                if (category == null) {
                    onDismissRequest()
                    return@run
                }
                AnimeLibrarySettingsDialog(
                    onDismissRequest = onDismissRequest,
                    screenModel = settingsScreenModel,
                    category = category,
                    genres = state.libraryGenres,
                )
            }
            is AnimeLibraryScreenModel.Dialog.ChangeCategory -> {
                ChangeCategoryDialog(
                    initialSelection = dialog.initialSelection,
                    onDismissRequest = onDismissRequest,
                    onEditCategories = {
                        screenModel.clearSelection()
                        navigator.push(CategoriesTab)
                    },
                    onConfirm = { include, exclude ->
                        screenModel.clearSelection()
                        screenModel.setAnimeCategories(dialog.anime, include, exclude)
                    },
                )
            }
            is AnimeLibraryScreenModel.Dialog.DeleteDownloads -> {
                DeleteRemovedDownloadsDialog(
                    onDismissRequest = onDismissRequest,
                    onConfirm = { deleteDownloads ->
                        screenModel.removeAnimes(
                            dialog.anime,
                            deleteFromLibrary = true,
                            deleteEpisodes = deleteDownloads,
                        )
                        screenModel.clearSelection()
                    },
                )
            }
            is AnimeLibraryScreenModel.Dialog.DeleteAnime -> {
                DeleteLibraryEntryDialog(
                    containsLocalEntry = dialog.anime.any(Anime::isLocal),
                    onDismissRequest = onDismissRequest,
                    onConfirm = { deleteAnime, deleteEpisode ->
                        screenModel.removeAnimes(dialog.anime, deleteAnime, deleteEpisode)
                        screenModel.clearSelection()
                    },
                    isManga = false,
                )
            }
            is AnimeLibraryScreenModel.Dialog.GroupIntoSeries -> {
                SeriesGroupDialog(
                    onDismissRequest = onDismissRequest,
                    onConfirm = { name -> screenModel.groupIntoSeries(name, dialog.entries) },
                    existingSeries = dialog.existingNames,
                )
            }
            is AnimeLibraryScreenModel.Dialog.FolderActions -> {
                FolderActionsDialog(
                    folderName = dialog.name,
                    hasCover = dialog.hasCover,
                    onDismissRequest = onDismissRequest,
                    onChangeCover = {
                        pendingCoverSeries = dialog.name
                        groupCoverPicker.launch("image/*")
                    },
                    onRemoveCover = { screenModel.removeSeriesCover(dialog.name) },
                    onRename = { screenModel.showRenameFolderDialog(dialog.name) },
                    onDisband = { screenModel.disbandFolder(dialog.name) },
                )
            }
            is AnimeLibraryScreenModel.Dialog.RenameFolder -> {
                RenameFolderDialog(
                    currentName = dialog.name,
                    onDismissRequest = onDismissRequest,
                    onConfirm = { newName -> screenModel.renameFolder(dialog.name, newName) },
                )
            }
            null -> {}
        }

        BackHandler(enabled = state.selectionMode || state.searchQuery != null || state.openFolder != null) {
            when {
                state.selectionMode -> screenModel.clearSelection()
                state.searchQuery != null -> screenModel.search(null)
                state.openFolder != null -> screenModel.closeFolder()
            }
        }

        // Close the drill-in view if the open folder was disbanded (e.g. ungrouped from inside it).
        LaunchedEffect(state.openFolder, state.folderMembers.keys) {
            if (state.openFolder != null && state.openFolder !in state.folderMembers) {
                screenModel.closeFolder()
            }
        }

        LaunchedEffect(state.selectionMode, state.dialog) {
            HomeScreen.showBottomNav(!state.selectionMode)
        }

        LaunchedEffect(state.isLoading) {
            if (!state.isLoading) {
                (context as? MainActivity)?.ready = true
            }
        }

        LaunchedEffect(Unit) {
            launch { queryEvent.receiveAsFlow().collect(screenModel::search) }
            launch { requestSettingsSheetEvent.receiveAsFlow().collectLatest { screenModel.showSettingsDialog() } }
        }
        AnimeCastDialogs(cast)
    }

    // For invoking search from other screen
    private val queryEvent = Channel<String>()
    suspend fun search(query: String) = queryEvent.send(query)

    // For opening settings sheet in LibraryController
    private val requestSettingsSheetEvent = Channel<Unit>()
    private suspend fun requestOpenSettingsSheet() = requestSettingsSheetEvent.send(Unit)
}
