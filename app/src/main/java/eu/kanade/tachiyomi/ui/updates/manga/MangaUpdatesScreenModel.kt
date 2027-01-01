package eu.kanade.tachiyomi.ui.updates.manga

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.core.preference.asState
import eu.kanade.core.util.addOrRemove
import eu.kanade.core.util.insertSeparators
import eu.kanade.domain.entries.manga.interactor.GetExcludedScanlators
import eu.kanade.domain.items.chapter.interactor.SetReadStatus
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.UpdatesDesign
import eu.kanade.presentation.entries.manga.components.ChapterDownloadAction
import eu.kanade.presentation.updates.manga.MangaUpdatesUiModel
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadCache
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.data.download.manga.model.MangaDownload
import eu.kanade.tachiyomi.data.library.manga.MangaLibraryUpdateJob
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
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.manga.interactor.GetMangaCategories
import tachiyomi.domain.category.novel.interactor.GetNovelCategories
import tachiyomi.domain.entries.manga.interactor.GetManga
import tachiyomi.domain.items.chapter.interactor.GetChapter
import tachiyomi.domain.items.chapter.interactor.UpdateChapter
import tachiyomi.domain.items.chapter.model.ChapterUpdate
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.source.manga.service.MangaSourceManager
import tachiyomi.domain.updates.manga.interactor.GetMangaUpdates
import tachiyomi.domain.updates.manga.model.MangaUpdatesWithRelations
import tachiyomi.domain.updates.model.UpdatesQuickFilter
import tachiyomi.domain.updates.model.toBooleanOrNull
import tachiyomi.domain.updates.service.UpdatesPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.util.Locale

class MangaUpdatesScreenModel(
    // When true this feed shows only novel updates; when false novels are excluded so they don't
    // bury manga updates. Novels are manga entries backed by a NovelSource.
    private val novelOnly: Boolean = false,
    private val sourceManager: MangaSourceManager = Injekt.get(),
    private val downloadManager: MangaDownloadManager = Injekt.get(),
    private val downloadCache: MangaDownloadCache = Injekt.get(),
    private val updateChapter: UpdateChapter = Injekt.get(),
    private val setReadStatus: SetReadStatus = Injekt.get(),
    private val getUpdates: GetMangaUpdates = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val getChapter: GetChapter = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val updatesPreferences: UpdatesPreferences = Injekt.get(),
    private val uiPreferences: UiPreferences = Injekt.get(),
    private val getMangaCategories: GetMangaCategories = Injekt.get(),
    private val getNovelCategories: GetNovelCategories = Injekt.get(),
    private val getExcludedScanlators: GetExcludedScanlators = Injekt.get(),
    val snackbarHostState: SnackbarHostState = SnackbarHostState(),
) : StateScreenModel<MangaUpdatesScreenModel.State>(State()) {

    private val _events: Channel<Event> = Channel(Int.MAX_VALUE)
    val events: Flow<Event> = _events.receiveAsFlow()

    val lastUpdated by libraryPreferences.lastUpdatedTimestamp().asState(screenModelScope)

    // First and last selected index in list
    private val selectedPositions: Array<Int> = arrayOf(-1, -1)
    private val selectedChapterIds = MutableStateFlow<Set<Long>>(emptySet())
    private val dialogFlow = MutableStateFlow<Dialog?>(null)
    private val downloadStates = MutableStateFlow<Map<Long, MangaDownload.State>>(emptyMap())
    private val downloadProgress = MutableStateFlow<Map<Long, Int>>(emptyMap())

    private val mangaPreferencesFlow = combine(
        updatesPreferences.mangaQuickFilter.changes(),
        updatesPreferences.filterBookmarked.changes(),
        updatesPreferences.filterExcludedScanlators.changes(),
        updatesPreferences.filterIncludedCategories.changes(),
        updatesPreferences.filterExcludedCategories.changes(),
    ) { quickFilter, bookmarked, excludedScanlators, included, excluded ->
        MangaFilters(
            quickFilter = quickFilter,
            bookmarked = bookmarked,
            excludedScanlators = excludedScanlators,
            includedCategories = included,
            excludedCategories = excluded,
        )
    }
        .distinctUntilChanged()

    private val filterFlow = combine(
        mangaPreferencesFlow,
        uiPreferences.updatesDesign().changes(),
    ) { filters, design ->
        filters.copy(designed = design != UpdatesDesign.SYSTEM_DEFAULT)
    }
        .distinctUntilChanged()

    private val rawItemsFlow = combine(
        getUpdates.subscribe(
            ZonedDateTime.now().minusMonths(3).toInstant(),
        ).distinctUntilChanged(),
        downloadCache.changes,
        downloadManager.queueState,
    ) { updates, _, _ ->
        // Split by the persisted is_novel flag carried on each row, so novels no longer leak
        // into the manga updates tab (or vice versa) during the cold-start source-loading race.
        updates.filter { it.isNovel == novelOnly }
    }
        .mapLatest { updates -> updates.map { it.toUpdateItem() } }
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
            val matching = items.filter { item -> item.matchesSimpleFilters(filters) }
            val needScanlators = filters.excludedScanlators
            val needCategories = filters.includedCategories.isNotEmpty() ||
                filters.excludedCategories.isNotEmpty()
            if (!needScanlators && !needCategories) {
                return@mapLatest matching
            }
            val mangaIds = matching.map { it.update.mangaId }.distinct()
            val excludedByManga = if (needScanlators) {
                mangaIds.associateWith { mangaId -> getExcludedScanlators.await(mangaId) }
            } else {
                emptyMap()
            }
            val categoriesByManga = if (needCategories) {
                mangaIds.associateWith { mangaId ->
                    val categories = if (novelOnly) {
                        getNovelCategories.await(mangaId)
                    } else {
                        getMangaCategories.await(mangaId)
                    }
                    categories.map { it.id }.toSet()
                }
            } else {
                emptyMap()
            }
            matching.filter { item ->
                val mangaId = item.update.mangaId
                val scanlator = item.update.scanlator
                val scanlatorOk = !needScanlators ||
                    scanlator == null ||
                    scanlator !in excludedByManga[mangaId].orEmpty()
                val categories = categoriesByManga[mangaId].orEmpty()
                val categoriesOk = !needCategories ||
                    when {
                        categories.any { it in filters.excludedCategories } -> false
                        filters.includedCategories.isNotEmpty() -> categories.any { it in filters.includedCategories }
                        else -> true
                    }
                scanlatorOk && categoriesOk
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
                selectedChapterIds,
                downloadsFlow,
                dialogFlow,
                filterFlow,
            ) { items, selectedIds, downloadData, dialog, filters ->
                val (downloads, progress) = downloadData
                State(
                    isLoading = false,
                    activeFilterCount = listOf(
                        filters.bookmarked != TriState.DISABLED,
                        filters.excludedScanlators,
                        filters.includedCategories.isNotEmpty() || filters.excludedCategories.isNotEmpty(),
                    ).count { it },
                    quickFilter = filters.quickFilter,
                    items = items.map { item ->
                        val chapterId = item.update.chapterId
                        val baseState = item.downloadStateProvider()
                        val downloadOverride = downloads[chapterId]
                        val effectiveState = when {
                            baseState == MangaDownload.State.NOT_DOWNLOADED &&
                                (downloadOverride == null || downloadOverride == MangaDownload.State.DOWNLOADED) ->
                                baseState
                            downloadOverride != null -> downloadOverride
                            else -> baseState
                        }
                        item.copy(
                            selected = chapterId in selectedIds,
                            downloadStateProvider = { effectiveState },
                            downloadProgressProvider = { progress[chapterId] ?: 0 },
                        )
                    }.toPersistentList(),
                    dialog = dialog,
                )
            }
                .collectLatest { newState -> mutableState.value = newState }
        }

        screenModelScope.launchIO {
            downloadManager.statusFlow()
                .catch { logcat(LogPriority.ERROR, it) }
                .collect(this@MangaUpdatesScreenModel::updateDownloadState)
        }

        screenModelScope.launchIO {
            downloadManager.progressFlow()
                .catch { logcat(LogPriority.ERROR, it) }
                .collect { download ->
                    val chapterId = download.chapter.id
                    downloadProgress.update { it + (chapterId to download.progress) }
                    downloadStates.update { it + (chapterId to download.status) }
                }
        }
    }

    private fun MangaUpdatesWithRelations.toUpdateItem(): MangaUpdatesItem {
        val activeDownload = downloadManager.getQueuedDownloadOrNull(chapterId)
        val downloaded = downloadManager.isChapterDownloaded(
            chapterName,
            scanlator,
            mangaTitle,
            sourceId,
        )
        val downloadState = when {
            activeDownload != null -> activeDownload.status
            downloaded -> MangaDownload.State.DOWNLOADED
            else -> MangaDownload.State.NOT_DOWNLOADED
        }
        return MangaUpdatesItem(
            update = this,
            downloadStateProvider = { downloadState },
            downloadProgressProvider = { downloadProgress.value[chapterId] ?: 0 },
            selected = false,
        )
    }

    private fun MangaUpdatesItem.matchesSimpleFilters(filters: MangaFilters): Boolean {
        val quickMatch = filters.quickFilter.matches(
            seen = update.read,
            started = update.lastPageRead > 0L,
            downloaded = downloadStateProvider() == MangaDownload.State.DOWNLOADED,
        )
        val bookmarkMatch = filters.bookmarked.toBooleanOrNull()?.let { it == update.bookmark } ?: true
        return quickMatch && bookmarkMatch
    }

    fun updateLibrary(): Boolean {
        val started = MangaLibraryUpdateJob.startNow(Injekt.get<Application>(), novel = novelOnly)
        screenModelScope.launch {
            _events.send(Event.LibraryUpdateTriggered(started))
        }
        return started
    }

    /**
     * Update status of chapters.
     *
     * @param download download object containing progress.
     */
    private fun updateDownloadState(download: MangaDownload) {
        val chapterId = download.chapter.id
        if (download.status == MangaDownload.State.NOT_DOWNLOADED) {
            downloadStates.update { it - chapterId }
        } else {
            downloadStates.update { it + (chapterId to download.status) }
        }
        if (download.status == MangaDownload.State.DOWNLOADING) {
            downloadProgress.update { it + (chapterId to download.progress) }
        } else {
            downloadProgress.update { it - chapterId }
        }
    }

    fun downloadChapters(items: List<MangaUpdatesItem>, action: ChapterDownloadAction) {
        if (items.isEmpty()) return
        screenModelScope.launch {
            when (action) {
                ChapterDownloadAction.START -> {
                    downloadChapters(items)
                    if (items.any { it.downloadStateProvider() == MangaDownload.State.ERROR }) {
                        downloadManager.startDownloads()
                    }
                }
                ChapterDownloadAction.START_NOW -> {
                    val chapterId = items.singleOrNull()?.update?.chapterId ?: return@launch
                    startDownloadingNow(chapterId)
                }
                ChapterDownloadAction.CANCEL -> {
                    val chapterId = items.singleOrNull()?.update?.chapterId ?: return@launch
                    cancelDownload(chapterId)
                }
                ChapterDownloadAction.DELETE -> {
                    deleteChapters(items)
                }
            }
            toggleAllSelection(false)
        }
    }

    private fun startDownloadingNow(chapterId: Long) {
        downloadManager.startDownloadNow(chapterId)
    }

    private fun cancelDownload(chapterId: Long) {
        val activeDownload = downloadManager.getQueuedDownloadOrNull(chapterId) ?: return
        downloadManager.cancelQueuedDownloads(listOf(activeDownload))
        updateDownloadState(activeDownload.apply { status = MangaDownload.State.NOT_DOWNLOADED })
    }

    /**
     * Mark the selected updates list as read/unread.
     * @param updates the list of selected updates.
     * @param read whether to mark chapters as read or unread.
     */
    fun markUpdatesRead(updates: List<MangaUpdatesItem>, read: Boolean) {
        screenModelScope.launchIO {
            setReadStatus.await(
                read = read,
                chapters = updates
                    .mapNotNull { getChapter.await(it.update.chapterId) }
                    .toTypedArray(),
            )
        }
        toggleAllSelection(false)
    }

    /**
     * Bookmarks the given list of chapters.
     * @param updates the list of chapters to bookmark.
     */
    fun bookmarkUpdates(updates: List<MangaUpdatesItem>, bookmark: Boolean) {
        screenModelScope.launchIO {
            updates
                .filterNot { it.update.bookmark == bookmark }
                .map { ChapterUpdate(id = it.update.chapterId, bookmark = bookmark) }
                .let { updateChapter.awaitAll(it) }
        }
        toggleAllSelection(false)
    }

    /**
     * Downloads the given list of chapters with the manager.
     * @param updatesItem the list of chapters to download.
     */
    private fun downloadChapters(updatesItem: List<MangaUpdatesItem>) {
        screenModelScope.launchNonCancellable {
            val groupedUpdates = updatesItem.groupBy { it.update.mangaId }.values
            for (updates in groupedUpdates) {
                val mangaId = updates.first().update.mangaId
                val manga = getManga.await(mangaId) ?: continue
                // Don't download if source isn't available
                sourceManager.get(manga.source) ?: continue
                val chapters = updates.mapNotNull { getChapter.await(it.update.chapterId) }
                downloadManager.downloadChapters(manga, chapters)
            }
        }
    }

    /**
     * Delete selected chapters
     *
     * @param updatesItem list of chapters
     */
    fun deleteChapters(updatesItem: List<MangaUpdatesItem>) {
        val deletedIds = updatesItem.map { it.update.chapterId }.toSet()
        downloadStates.update { it - deletedIds }
        downloadProgress.update { it - deletedIds }
        screenModelScope.launchNonCancellable {
            updatesItem
                .groupBy { it.update.mangaId }
                .entries
                .forEach { (mangaId, updates) ->
                    val manga = getManga.await(mangaId) ?: return@forEach
                    val source = sourceManager.get(manga.source) ?: return@forEach
                    val chapters = updates.mapNotNull { getChapter.await(it.update.chapterId) }
                    downloadManager.deleteChapters(chapters, manga, source)
                }
        }
        toggleAllSelection(false)
    }

    fun showConfirmDeleteChapters(updatesItem: List<MangaUpdatesItem>) {
        setDialog(Dialog.DeleteConfirmation(updatesItem))
    }

    fun toggleSelection(
        item: MangaUpdatesItem,
        selected: Boolean,
        userSelected: Boolean = false,
        fromLongPress: Boolean = false,
    ) {
        val items = state.value.items
        val selectedIndex = items.indexOfFirst { it.update.chapterId == item.update.chapterId }
        if (selectedIndex < 0) return

        val currentSelection = selectedChapterIds.value
        if ((item.update.chapterId in currentSelection) == selected) return

        val firstSelection = items.none { it.selected }
        val newSelection = currentSelection.toHashSet()
        newSelection.addOrRemove(item.update.chapterId, selected)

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

                range.forEach { newSelection.add(items[it].update.chapterId) }
            }
        } else if (!fromLongPress) {
            if (!selected) {
                if (selectedIndex == selectedPositions[0]) {
                    selectedPositions[0] = items.indexOfFirst { it.update.chapterId in newSelection }
                } else if (selectedIndex == selectedPositions[1]) {
                    selectedPositions[1] = items.indexOfLast { it.update.chapterId in newSelection }
                }
            } else {
                if (selectedIndex < selectedPositions[0]) {
                    selectedPositions[0] = selectedIndex
                } else if (selectedIndex > selectedPositions[1]) {
                    selectedPositions[1] = selectedIndex
                }
            }
        }

        selectedChapterIds.value = newSelection
    }

    /** Selects or deselects every update of a group at once, as one tap on its card. */
    fun toggleGroupSelection(group: List<MangaUpdatesItem>, selected: Boolean) {
        val groupIds = group.map { it.update.chapterId }
        selectedChapterIds.update { current -> if (selected) current + groupIds else current - groupIds.toSet() }

        val items = state.value.items
        val selectedIds = selectedChapterIds.value
        selectedPositions[0] = items.indexOfFirst { it.update.chapterId in selectedIds }
        selectedPositions[1] = items.indexOfLast { it.update.chapterId in selectedIds }
    }

    fun toggleAllSelection(selected: Boolean) {
        val ids = if (selected) state.value.items.map { it.update.chapterId }.toSet() else emptySet()
        selectedChapterIds.value = ids

        selectedPositions[0] = -1
        selectedPositions[1] = -1
    }

    fun invertSelection() {
        val current = selectedChapterIds.value
        val ids = state.value.items
            .map { it.update.chapterId }
            .filterNot { it in current }
            .toSet()
        selectedChapterIds.value = ids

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
        updatesPreferences.mangaQuickFilter.set(filter)
    }

    fun resetNewUpdatesCount() {
        // Each sub-tab clears only its own counter; opening novels must not clear manga updates.
        if (novelOnly) {
            libraryPreferences.newNovelUpdatesCount().set(0)
        } else {
            libraryPreferences.newMangaUpdatesCount().set(0)
        }
    }

    private data class MangaFilters(
        val quickFilter: UpdatesQuickFilter,
        val bookmarked: TriState,
        val excludedScanlators: Boolean,
        val includedCategories: List<Long>,
        val excludedCategories: List<Long>,
        val designed: Boolean = false,
    )

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val items: PersistentList<MangaUpdatesItem> = persistentListOf(),
        val dialog: Dialog? = null,
        val quickFilter: UpdatesQuickFilter = UpdatesQuickFilter.ALL,
        val activeFilterCount: Int = 0,
    ) {
        val selected = items.filter { it.selected }
        val selectionMode = selected.isNotEmpty()

        val firstDayOfWeek: DayOfWeek = firstDayOfWeekOf(Locale.getDefault())

        val uiModel: List<DateGroupEntry<MangaUpdatesItem>> by lazy {
            groupByDay(
                items = items,
                dateOf = { it.update.dateFetch.toLocalDate() },
                entryOf = { it.update.mangaId },
                firstDayOfWeek = firstDayOfWeek,
            )
        }

        /** The items in the order the grid draws them, which range selection follows. */
        val itemsInDisplayOrder: List<MangaUpdatesItem> by lazy { uiModel.itemsInDisplayOrder() }

        fun compactUiModel(): List<MangaUpdatesUiModel> {
            return items
                .map { MangaUpdatesUiModel.Item(it) }
                .insertSeparators { before, after ->
                    val beforeDate = before?.item?.update?.dateFetch?.toLocalDate()
                    val afterDate = after?.item?.update?.dateFetch?.toLocalDate()
                    when {
                        beforeDate != afterDate && afterDate != null -> MangaUpdatesUiModel.Header(afterDate)
                        // Return null to avoid adding a separator between two items.
                        else -> null
                    }
                }
        }
    }

    sealed interface Dialog {
        data class DeleteConfirmation(val toDelete: List<MangaUpdatesItem>) : Dialog
        data object FilterSheet : Dialog
    }

    sealed interface Event {
        data object InternalError : Event
        data class LibraryUpdateTriggered(val started: Boolean) : Event
    }
}

@Immutable
data class MangaUpdatesItem(
    val update: MangaUpdatesWithRelations,
    val downloadStateProvider: () -> MangaDownload.State,
    val downloadProgressProvider: () -> Int,
    val selected: Boolean = false,
)
