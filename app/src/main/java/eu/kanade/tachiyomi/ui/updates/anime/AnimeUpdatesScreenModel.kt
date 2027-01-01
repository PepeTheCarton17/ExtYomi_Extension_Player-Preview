package eu.kanade.tachiyomi.ui.updates.anime

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.core.preference.asState
import eu.kanade.core.util.addOrRemove
import eu.kanade.core.util.insertSeparators
import eu.kanade.domain.items.episode.interactor.SetSeenStatus
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.UpdatesDesign
import eu.kanade.presentation.entries.anime.components.EpisodeDownloadAction
import eu.kanade.presentation.entries.anime.components.cast.CastEpisode
import eu.kanade.presentation.updates.anime.AnimeUpdatesUiModel
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadCache
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.anime.model.AnimeDownload
import eu.kanade.tachiyomi.data.library.anime.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.domain.calendar.DateGroupEntry
import mihon.domain.calendar.firstDayOfWeekOf
import mihon.domain.calendar.groupByDay
import mihon.domain.calendar.itemsInDisplayOrder
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.items.episode.interactor.GetEpisode
import tachiyomi.domain.items.episode.interactor.UpdateEpisode
import tachiyomi.domain.items.episode.model.EpisodeUpdate
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.updates.anime.interactor.GetAnimeUpdates
import tachiyomi.domain.updates.anime.model.AnimeUpdatesWithRelations
import tachiyomi.domain.updates.model.UpdatesQuickFilter
import tachiyomi.domain.updates.model.matchesMarkFilters
import tachiyomi.domain.updates.service.UpdatesPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.util.Locale

class AnimeUpdatesScreenModel(
    private val sourceManager: AnimeSourceManager = Injekt.get(),
    private val downloadManager: AnimeDownloadManager = Injekt.get(),
    private val downloadCache: AnimeDownloadCache = Injekt.get(),
    private val updateEpisode: UpdateEpisode = Injekt.get(),
    private val setSeenStatus: SetSeenStatus = Injekt.get(),
    private val getUpdates: GetAnimeUpdates = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getEpisode: GetEpisode = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val updatesPreferences: UpdatesPreferences = Injekt.get(),
    private val uiPreferences: UiPreferences = Injekt.get(),
    val snackbarHostState: SnackbarHostState = SnackbarHostState(),
    downloadPreferences: DownloadPreferences = Injekt.get(),
) : StateScreenModel<AnimeUpdatesScreenModel.State>(State()) {

    private val _events: Channel<Event> = Channel(Int.MAX_VALUE)
    val events: Flow<Event> = _events.receiveAsFlow()

    val lastUpdated by libraryPreferences.lastUpdatedTimestamp().asState(screenModelScope)

    val useExternalDownloader = downloadPreferences.useExternalDownloader().get()

    // First and last selected index in list
    private val selectedPositions: Array<Int> = arrayOf(-1, -1)
    private val selectedEpisodeIds = MutableStateFlow<Set<Long>>(emptySet())
    private val dialogFlow = MutableStateFlow<Dialog?>(null)
    private val downloadStates = MutableStateFlow<Map<Long, AnimeDownload.State>>(emptyMap())
    private val downloadProgress = MutableStateFlow<Map<Long, Int>>(emptyMap())

    private val filterFlow = combine(
        updatesPreferences.animeQuickFilter.changes(),
        updatesPreferences.animeFilterBookmarked.changes(),
        updatesPreferences.animeFilterFillermarked.changes(),
        uiPreferences.updatesDesign().changes(),
    ) { quickFilter, bookmarkFilter, fillermarkFilter, design ->
        AnimeFilters(
            quickFilter = quickFilter,
            bookmarked = bookmarkFilter,
            fillermarked = fillermarkFilter,
            designed = design != UpdatesDesign.SYSTEM_DEFAULT,
        )
    }
        .distinctUntilChanged()

    private val rawItemsFlow = combine(
        getUpdates.subscribe(
            ZonedDateTime.now().minusMonths(3).toInstant(),
        ).distinctUntilChanged(),
        downloadCache.changes,
        downloadManager.queueState,
    ) { updates, _, _ -> updates }
        .mapLatest { updates ->
            val episodeUrls = updates
                .mapNotNull { update -> getEpisode.await(update.episodeId)?.let { it.id to it.url } }
                .toMap()
            updates.map { update -> update.toUpdateItem(episodeUrls[update.episodeId].orEmpty()) }
        }
        .catch {
            logcat(LogPriority.ERROR, it)
            _events.send(Event.InternalError)
        }
        .flowOn(Dispatchers.IO)

    private val filteredItemsFlow = combine(rawItemsFlow, filterFlow) { items, filters ->
        items to filters
    }
        .mapLatest { (items, filters) ->
            if (!filters.designed) {
                return@mapLatest items
            }
            items.filter { item ->
                filters.quickFilter.matches(
                    seen = item.update.seen,
                    started = item.update.lastSecondSeen > 0L,
                    downloaded = item.downloadStateProvider() == AnimeDownload.State.DOWNLOADED,
                ) &&
                    matchesMarkFilters(
                        bookmarked = item.update.bookmark,
                        fillermarked = item.update.fillermark,
                        bookmarkFilter = filters.bookmarked,
                        fillermarkFilter = filters.fillermarked,
                    )
            }
        }
        .flowOn(Dispatchers.IO)

    private val downloadsFlow = combine(downloadStates, downloadProgress) { states, progress ->
        states to progress
    }

    init {
        screenModelScope.launchIO {
            combine(
                filteredItemsFlow,
                selectedEpisodeIds,
                downloadsFlow,
                dialogFlow,
                filterFlow,
            ) { items, selectedIds, downloadData, dialog, filters ->
                val (downloads, progress) = downloadData
                State(
                    isLoading = false,
                    items = items.map { item ->
                        val episodeId = item.update.episodeId
                        val baseState = item.downloadStateProvider()
                        val downloadOverride = downloads[episodeId]
                        val effectiveState = when {
                            baseState == AnimeDownload.State.NOT_DOWNLOADED &&
                                (downloadOverride == null || downloadOverride == AnimeDownload.State.DOWNLOADED) ->
                                baseState
                            downloadOverride != null -> downloadOverride
                            else -> baseState
                        }
                        item.copy(
                            selected = episodeId in selectedIds,
                            downloadStateProvider = { effectiveState },
                            downloadProgressProvider = { progress[episodeId] ?: 0 },
                        )
                    }.toPersistentList(),
                    dialog = dialog,
                    quickFilter = filters.quickFilter,
                    bookmarkFilter = filters.bookmarked,
                    fillermarkFilter = filters.fillermarked,
                )
            }
                .collectLatest { newState -> mutableState.value = newState }
        }

        screenModelScope.launchIO {
            downloadManager.statusFlow()
                .catch { logcat(LogPriority.ERROR, it) }
                .collect(this@AnimeUpdatesScreenModel::updateDownloadState)
        }

        screenModelScope.launchIO {
            downloadManager.progressFlow()
                .catch { logcat(LogPriority.ERROR, it) }
                .collect { download ->
                    val episodeId = download.episode.id
                    downloadProgress.update { it + (episodeId to download.progress) }
                    downloadStates.update { it + (episodeId to download.status) }
                }
        }
    }

    private fun AnimeUpdatesWithRelations.toUpdateItem(episodeUrl: String): AnimeUpdatesItem {
        val activeDownload = downloadManager.getQueuedDownloadOrNull(episodeId)
        val downloaded = downloadManager.isEpisodeDownloaded(
            episodeName,
            scanlator,
            episodeUrl,
            animeTitle,
            sourceId,
        )
        val downloadState = when {
            activeDownload != null -> activeDownload.status
            downloaded -> AnimeDownload.State.DOWNLOADED
            else -> AnimeDownload.State.NOT_DOWNLOADED
        }
        return AnimeUpdatesItem(
            update = this,
            downloadStateProvider = { downloadState },
            downloadProgressProvider = { downloadProgress.value[episodeId] ?: 0 },
            selected = false,
        )
    }

    fun updateLibrary(): Boolean {
        val started = AnimeLibraryUpdateJob.startNow(Injekt.get<Application>())
        screenModelScope.launch {
            _events.send(Event.LibraryUpdateTriggered(started))
        }
        return started
    }

    /**
     * Update status of episodes.
     *
     * @param download download object containing progress.
     */
    private fun updateDownloadState(download: AnimeDownload) {
        val episodeId = download.episode.id
        if (download.status == AnimeDownload.State.NOT_DOWNLOADED) {
            downloadStates.update { it - episodeId }
        } else {
            downloadStates.update { it + (episodeId to download.status) }
        }
        if (download.status == AnimeDownload.State.DOWNLOADING) {
            downloadProgress.update { it + (episodeId to download.progress) }
        } else {
            downloadProgress.update { it - episodeId }
        }
    }

    fun downloadEpisodes(items: List<AnimeUpdatesItem>, action: EpisodeDownloadAction) {
        if (items.isEmpty()) return
        screenModelScope.launch {
            when (action) {
                EpisodeDownloadAction.START -> {
                    downloadEpisodes(items)
                    val failedIds = items
                        .filter { it.downloadStateProvider() == AnimeDownload.State.ERROR }
                        .map { it.update.episodeId }
                    if (failedIds.isNotEmpty()) {
                        downloadManager.retryEpisodeDownloads(failedIds)
                    }
                }
                EpisodeDownloadAction.START_NOW -> {
                    val episodeId = items.singleOrNull()?.update?.episodeId ?: return@launch
                    startDownloadingNow(episodeId)
                }
                EpisodeDownloadAction.CANCEL -> {
                    val episodeId = items.singleOrNull()?.update?.episodeId ?: return@launch
                    cancelDownload(episodeId)
                }
                EpisodeDownloadAction.DELETE -> {
                    deleteEpisodes(items)
                }
                EpisodeDownloadAction.SHOW_QUALITIES -> {
                    val update = items.singleOrNull()?.update ?: return@launch
                    showQualitiesDialog(update)
                }
            }
            toggleAllSelection(false)
        }
    }

    private fun startDownloadingNow(episodeId: Long) {
        downloadManager.startDownloadNow(episodeId)
    }

    private fun cancelDownload(episodeId: Long) {
        val activeDownload = downloadManager.getQueuedDownloadOrNull(episodeId) ?: return
        downloadManager.cancelQueuedDownloads(listOf(activeDownload))
        updateDownloadState(activeDownload.apply { status = AnimeDownload.State.NOT_DOWNLOADED })
    }

    /**
     * Mark the selected updates list as seen/unseen.
     * @param updates the list of selected updates.
     * @param seen whether to mark episodes as seen or unseen.
     */
    fun markUpdatesSeen(updates: List<AnimeUpdatesItem>, seen: Boolean) {
        screenModelScope.launchIO {
            setSeenStatus.await(
                seen = seen,
                episodes = updates
                    .mapNotNull { getEpisode.await(it.update.episodeId) }
                    .toTypedArray(),
            )
        }
        toggleAllSelection(false)
    }

    /**
     * Bookmarks the given list of episodes.
     * @param updates the list of episodes to bookmark.
     */
    fun bookmarkUpdates(updates: List<AnimeUpdatesItem>, bookmark: Boolean) {
        screenModelScope.launchIO {
            updates
                .filterNot { it.update.bookmark == bookmark }
                .map { EpisodeUpdate(id = it.update.episodeId, bookmark = bookmark) }
                .let { updateEpisode.awaitAll(it) }
        }
        toggleAllSelection(false)
    }

    /**
     * Fillermarks the given list of episodes.
     * @param updates the list of episodes to fillermark.
     */
    fun fillermarkUpdates(updates: List<AnimeUpdatesItem>, fillermark: Boolean) {
        screenModelScope.launchIO {
            updates
                .filterNot { it.update.fillermark == fillermark }
                .map { EpisodeUpdate(id = it.update.episodeId, fillermark = fillermark) }
                .let { updateEpisode.awaitAll(it) }
        }
        toggleAllSelection(false)
    }

    /**
     * Downloads the given list of episodes with the manager.
     * @param updatesItem the list of episodes to download.
     */
    private fun downloadEpisodes(updatesItem: List<AnimeUpdatesItem>, alt: Boolean = false) {
        screenModelScope.launchNonCancellable {
            val groupedUpdates = updatesItem.groupBy { it.update.animeId }.values
            for (updates in groupedUpdates) {
                val animeId = updates.first().update.animeId
                val anime = getAnime.await(animeId) ?: continue
                // Don't download if source isn't available
                sourceManager.get(anime.source) ?: continue
                val episodes = updates.mapNotNull { getEpisode.await(it.update.episodeId) }
                downloadManager.downloadEpisodes(anime, episodes, true, alt)
            }
        }
    }

    /**
     * Delete selected episodes
     *
     * @param updatesItem list of episodes
     */
    fun deleteEpisodes(updatesItem: List<AnimeUpdatesItem>) {
        val deletedIds = updatesItem.map { it.update.episodeId }.toSet()
        downloadStates.update { it - deletedIds }
        downloadProgress.update { it - deletedIds }
        screenModelScope.launchNonCancellable {
            updatesItem
                .groupBy { it.update.animeId }
                .entries
                .forEach { (animeId, updates) ->
                    val anime = getAnime.await(animeId) ?: return@forEach
                    val source = sourceManager.get(anime.source) ?: return@forEach
                    val episodes = updates.mapNotNull { getEpisode.await(it.update.episodeId) }
                    downloadManager.deleteEpisodes(episodes, anime, source)
                }
        }
        toggleAllSelection(false)
    }

    /** The episodes of [updatesItem] with their anime, oldest update first so a cast queue plays in release order. */
    suspend fun castEpisodes(updatesItem: List<AnimeUpdatesItem>): List<CastEpisode> = withIOContext {
        val animeById = updatesItem.map { it.update.animeId }.distinct()
            .mapNotNull { getAnime.await(it) }
            .associateBy { it.id }
        updatesItem.asReversed().mapNotNull { item ->
            val anime = animeById[item.update.animeId] ?: return@mapNotNull null
            getEpisode.await(item.update.episodeId)?.let { CastEpisode(anime, it) }
        }
    }

    fun showConfirmDeleteEpisodes(updatesItem: List<AnimeUpdatesItem>) {
        setDialog(Dialog.DeleteConfirmation(updatesItem))
    }

    private fun showQualitiesDialog(update: AnimeUpdatesWithRelations) {
        setDialog(
            Dialog.ShowQualities(
                update.episodeName,
                update.episodeId,
                update.animeId,
                update.sourceId,
            ),
        )
    }

    fun toggleSelection(
        item: AnimeUpdatesItem,
        selected: Boolean,
        userSelected: Boolean = false,
        fromLongPress: Boolean = false,
    ) {
        val items = state.value.items
        val selectedIndex = items.indexOfFirst { it.update.episodeId == item.update.episodeId }
        if (selectedIndex < 0) return

        val currentSelection = selectedEpisodeIds.value
        if ((item.update.episodeId in currentSelection) == selected) return

        val firstSelection = items.none { it.selected }
        val newSelection = currentSelection.toHashSet()
        newSelection.addOrRemove(item.update.episodeId, selected)

        if (selected && fromLongPress) {
            if (firstSelection) {
                selectedPositions[0] = selectedIndex
                selectedPositions[1] = selectedIndex
            } else {
                // Try to select the items in-between when possible
                val range: IntRange
                if (selectedIndex < selectedPositions[0]) {
                    range = selectedIndex + 1..<selectedPositions[0]
                    selectedPositions[0] = selectedIndex
                } else if (selectedIndex > selectedPositions[1]) {
                    range = (selectedPositions[1] + 1)..<selectedIndex
                    selectedPositions[1] = selectedIndex
                } else {
                    // Just select itself
                    range = IntRange.EMPTY
                }

                range.forEach { newSelection.add(items[it].update.episodeId) }
            }
        } else if (!fromLongPress) {
            if (!selected) {
                if (selectedIndex == selectedPositions[0]) {
                    selectedPositions[0] = items.indexOfFirst { it.update.episodeId in newSelection }
                } else if (selectedIndex == selectedPositions[1]) {
                    selectedPositions[1] = items.indexOfLast { it.update.episodeId in newSelection }
                }
            } else {
                if (selectedIndex < selectedPositions[0]) {
                    selectedPositions[0] = selectedIndex
                } else if (selectedIndex > selectedPositions[1]) {
                    selectedPositions[1] = selectedIndex
                }
            }
        }

        selectedEpisodeIds.value = newSelection
    }

    /** Selects or deselects every update of a group at once, as one tap on its card. */
    fun toggleGroupSelection(group: List<AnimeUpdatesItem>, selected: Boolean) {
        val groupIds = group.map { it.update.episodeId }
        selectedEpisodeIds.update { current -> if (selected) current + groupIds else current - groupIds.toSet() }

        val items = state.value.items
        val selectedIds = selectedEpisodeIds.value
        selectedPositions[0] = items.indexOfFirst { it.update.episodeId in selectedIds }
        selectedPositions[1] = items.indexOfLast { it.update.episodeId in selectedIds }
    }

    fun toggleAllSelection(selected: Boolean) {
        val ids = if (selected) state.value.items.map { it.update.episodeId }.toSet() else emptySet()
        selectedEpisodeIds.value = ids

        selectedPositions[0] = -1
        selectedPositions[1] = -1
    }

    fun invertSelection() {
        val current = selectedEpisodeIds.value
        val ids = state.value.items
            .map { it.update.episodeId }
            .filterNot { it in current }
            .toSet()
        selectedEpisodeIds.value = ids

        selectedPositions[0] = -1
        selectedPositions[1] = -1
    }

    fun setDialog(dialog: Dialog?) {
        dialogFlow.value = dialog
    }

    fun showFilterDialog() {
        setDialog(Dialog.FilterSheet)
    }

    fun setQuickFilter(filter: UpdatesQuickFilter) {
        updatesPreferences.animeQuickFilter.set(filter)
    }

    fun resetNewUpdatesCount() {
        libraryPreferences.newAnimeUpdatesCount().set(0)
    }

    private data class AnimeFilters(
        val quickFilter: UpdatesQuickFilter,
        val bookmarked: TriState,
        val fillermarked: TriState,
        val designed: Boolean,
    )

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val items: PersistentList<AnimeUpdatesItem> = persistentListOf(),
        val dialog: Dialog? = null,
        val quickFilter: UpdatesQuickFilter = UpdatesQuickFilter.ALL,
        val bookmarkFilter: TriState = TriState.DISABLED,
        val fillermarkFilter: TriState = TriState.DISABLED,
    ) {
        val selected = items.filter { it.selected }
        val selectionMode = selected.isNotEmpty()
        val activeFilterCount = listOf(bookmarkFilter, fillermarkFilter).count { it != TriState.DISABLED }

        val firstDayOfWeek: DayOfWeek = firstDayOfWeekOf(Locale.getDefault())

        val uiModel: List<DateGroupEntry<AnimeUpdatesItem>> by lazy {
            groupByDay(
                items = items,
                dateOf = { it.update.dateFetch.toLocalDate() },
                entryOf = { it.update.animeId },
                firstDayOfWeek = firstDayOfWeek,
            )
        }

        /** The items in the order the grid draws them, which range selection follows. */
        val itemsInDisplayOrder: List<AnimeUpdatesItem> by lazy { uiModel.itemsInDisplayOrder() }

        fun compactUiModel(): List<AnimeUpdatesUiModel> {
            return items
                .map { AnimeUpdatesUiModel.Item(it) }
                .insertSeparators { before, after ->
                    val beforeDate = before?.item?.update?.dateFetch?.toLocalDate()
                    val afterDate = after?.item?.update?.dateFetch?.toLocalDate()
                    when {
                        beforeDate != afterDate && afterDate != null -> AnimeUpdatesUiModel.Header(afterDate)
                        // Return null to avoid adding a separator between two items.
                        else -> null
                    }
                }
        }
    }

    sealed interface Dialog {
        data class DeleteConfirmation(val toDelete: List<AnimeUpdatesItem>) : Dialog
        data object FilterSheet : Dialog
        data class ShowQualities(
            val episodeTitle: String,
            val episodeId: Long,
            val animeId: Long,
            val sourceId: Long,
        ) : Dialog
    }

    sealed interface Event {
        data object InternalError : Event
        data class LibraryUpdateTriggered(val started: Boolean) : Event
    }
}

@Immutable
data class AnimeUpdatesItem(
    val update: AnimeUpdatesWithRelations,
    val downloadStateProvider: () -> AnimeDownload.State,
    val downloadProgressProvider: () -> Int,
    val selected: Boolean = false,
)
