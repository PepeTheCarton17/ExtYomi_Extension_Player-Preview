package eu.kanade.tachiyomi.ui.history.manga

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.core.util.insertSeparators
import eu.kanade.domain.entries.manga.interactor.UpdateManga
import eu.kanade.domain.history.HistoryContent
import eu.kanade.domain.history.HistoryEntry
import eu.kanade.domain.history.toHistoryEntry
import eu.kanade.domain.items.chapter.interactor.SetReadStatus
import eu.kanade.domain.track.manga.interactor.AddMangaTracks
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.presentation.history.manga.MangaHistoryUiModel
import eu.kanade.tachiyomi.ui.history.HistoryRemovalCoordinator
import eu.kanade.tachiyomi.ui.history.PendingHistoryRemoval
import eu.kanade.tachiyomi.ui.history.RemovedHistoryEntry
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.preference.CheckboxState
import tachiyomi.core.common.preference.mapAsCheckboxState
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.manga.interactor.GetMangaCategories
import tachiyomi.domain.category.manga.interactor.SetMangaCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.entries.manga.interactor.GetDuplicateLibraryManga
import tachiyomi.domain.entries.manga.interactor.GetManga
import tachiyomi.domain.entries.manga.model.Manga
import tachiyomi.domain.history.manga.interactor.GetMangaHistory
import tachiyomi.domain.history.manga.interactor.GetNextChapters
import tachiyomi.domain.history.manga.interactor.RemoveMangaHistory
import tachiyomi.domain.history.manga.interactor.UpsertMangaHistory
import tachiyomi.domain.history.manga.model.MangaHistoryEntry
import tachiyomi.domain.history.manga.model.MangaHistoryUpdate
import tachiyomi.domain.history.manga.model.MangaHistoryWithRelations
import tachiyomi.domain.items.chapter.interactor.GetChapter
import tachiyomi.domain.items.chapter.model.Chapter
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.source.manga.service.MangaSourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date

class MangaHistoryScreenModel(
    // When true this feed shows only novel history; when false novels are excluded so they don't
    // clutter the manga history. Novels are manga entries backed by a NovelSource.
    private val novelOnly: Boolean = false,
    private val addTracks: AddMangaTracks = Injekt.get(),
    private val getCategories: GetMangaCategories = Injekt.get(),
    private val getDuplicateLibraryManga: GetDuplicateLibraryManga = Injekt.get(),
    private val getHistory: GetMangaHistory = Injekt.get(),
    private val getChapter: GetChapter = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val getNextChapters: GetNextChapters = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val removeHistory: RemoveMangaHistory = Injekt.get(),
    private val upsertHistory: UpsertMangaHistory = Injekt.get(),
    private val setMangaCategories: SetMangaCategories = Injekt.get(),
    private val setReadStatus: SetReadStatus = Injekt.get(),
    private val updateManga: UpdateManga = Injekt.get(),
    val snackbarHostState: SnackbarHostState = SnackbarHostState(),
    private val sourceManager: MangaSourceManager = Injekt.get(),
) : StateScreenModel<MangaHistoryScreenModel.State>(State()) {

    private val standaloneSourceId = StandaloneScope.sourceIdFor(StandaloneScope.KIND_MANGA)

    private val _events: Channel<Event> = Channel(Channel.UNLIMITED)
    val events: Flow<Event> = _events.receiveAsFlow()

    private val _query: MutableStateFlow<String?> = MutableStateFlow(null)
    val query: StateFlow<String?> = _query.asStateFlow()

    val pendingRemoval = PendingHistoryRemoval()

    private var latestEntries: List<HistoryEntry> = emptyList()

    private val removalCoordinator = HistoryRemovalCoordinator(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        pendingRemoval = pendingRemoval,
        deleteEntries = { historyIds -> removeHistory.awaitEntries(historyIds) },
        restoreEntry = { entry ->
            upsertHistory.await(
                MangaHistoryUpdate(
                    chapterId = entry.itemId,
                    readAt = Date(entry.viewedAt),
                    sessionReadDuration = 0L,
                ),
            )
        },
        onError = { error -> logcat(LogPriority.ERROR, error) },
    )

    init {
        screenModelScope.launch {
            _query.collectLatest { query ->
                getHistory.subscribe(query ?: "").distinctUntilChanged()
                    .catch { error ->
                        logcat(LogPriority.ERROR, error)
                        _events.send(Event.InternalError)
                    }
                    .map { it.toHistoryUiModels() }
                    .flowOn(Dispatchers.IO)
                    .collect { newList -> mutableState.update { it.copy(list = newList) } }
            }
        }

        screenModelScope.launch {
            // Source names come from the extension managers, which load asynchronously on startup.
            sourceManager.isInitialized.first { it }
            _query.collectLatest { query ->
                getHistory.subscribeEntries(query ?: "")
                    .distinctUntilChanged()
                    .map { it.toHistoryEntries() }
                    .catch { error ->
                        logcat(LogPriority.ERROR, error)
                        _events.send(Event.InternalError)
                    }
                    .flowOn(Dispatchers.IO)
                    .combine(pendingRemoval.hiddenIds) { entries, hiddenIds ->
                        latestEntries = entries
                        entries.toHistoryContent(hiddenIds, query)
                    }
                    .collect { content ->
                        mutableState.update { it.copy(historyContent = content) }
                    }
            }
        }
    }

    fun search(query: String?) {
        screenModelScope.launchIO {
            _query.emit(query)
        }
    }

    private fun List<MangaHistoryWithRelations>.toHistoryUiModels(): List<MangaHistoryUiModel> {
        // Split by the persisted is_novel flag carried on each row (no runtime source classification),
        // so novels don't leak into the manga history during the cold-start source-loading race.
        return filter { it.isNovel == novelOnly }
            .filter { standaloneSourceId < 0 || it.coverData.sourceId == standaloneSourceId }
            .map { MangaHistoryUiModel.Item(it) }
            .insertSeparators { before, after ->
                val beforeDate = before?.item?.readAt?.time?.toLocalDate()
                val afterDate = after?.item?.readAt?.time?.toLocalDate()
                when {
                    beforeDate != afterDate && afterDate != null -> MangaHistoryUiModel.Header(afterDate)
                    // Return null to avoid adding a separator between two items.
                    else -> null
                }
            }
    }

    private fun List<MangaHistoryEntry>.toHistoryEntries(): List<HistoryEntry> {
        // Split by the persisted is_novel flag carried on each row (no runtime source classification),
        // so novels don't leak into the manga history during the cold-start source-loading race.
        return filter { it.isNovel == novelOnly }
            .filter { standaloneSourceId < 0 || it.coverData.sourceId == standaloneSourceId }
            .map { it.toHistoryEntry(sourceManager.getOrStub(it.coverData.sourceId).name) }
    }

    private fun List<HistoryEntry>.toHistoryContent(
        hiddenIds: Set<Long>,
        searchQuery: String?,
    ): HistoryContent {
        val content = HistoryContent.from(filterNot { it.historyId in hiddenIds })
        // Searching narrows the list down, so a carousel of unrelated titles would only get in the way.
        return if (searchQuery.isNullOrBlank()) content else content.copy(continueEntries = emptyList())
    }

    suspend fun getNextChapter(): Chapter? {
        return withIOContext { getNextChapters.await(onlyUnread = false).firstOrNull() }
    }

    fun getNextChapterForManga(mangaId: Long, chapterId: Long) {
        screenModelScope.launchIO {
            sendNextChapterEvent(getNextChapters.await(mangaId, chapterId, onlyUnread = false))
        }
    }

    private suspend fun sendNextChapterEvent(chapters: List<Chapter>) {
        val chapter = chapters.firstOrNull()
        _events.send(Event.OpenChapter(chapter))
    }

    fun removeFromHistory(history: MangaHistoryWithRelations) {
        screenModelScope.launchIO {
            removeHistory.await(history)
        }
    }

    fun removeAllFromHistory(mangaId: Long) {
        screenModelScope.launchIO {
            removeHistory.await(mangaId)
        }
    }

    /** Marks the chapters as read like the updates screen does. */
    fun markChaptersRead(mangaId: Long, chapterIds: List<Long>) {
        if (chapterIds.isEmpty()) return
        screenModelScope.launchIO {
            try {
                val chapters = chapterIds.mapNotNull { getChapter.await(it) }
                if (chapters.isEmpty()) return@launchIO
                val result = setReadStatus.await(read = true, chapters = chapters.toTypedArray())
                if (result is SetReadStatus.Result.InternalError) {
                    logcat(LogPriority.ERROR, result.error)
                    _events.send(Event.InternalError)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                _events.send(Event.InternalError)
            }
        }
    }

    /**
     * Hides the rows right away and persists their removal immediately; [restoreHistory] puts them
     * back if Undo is tapped, otherwise [commitRemoval] releases the hidden ids when the snackbar closes.
     */
    fun removeFromHistory(historyIds: List<Long>) {
        if (historyIds.isEmpty()) return
        val entries = latestEntries
            .filter { it.historyId in historyIds }
            .map { RemovedHistoryEntry(it.historyId, it.itemId, it.viewedAt) }
        removalCoordinator.delete(historyIds, entries)
        _events.trySend(Event.EntriesRemoved(historyIds))
    }

    fun removeTitleFromHistory(mangaId: Long) {
        val historyIds = latestEntries.filter { it.titleId == mangaId }.map { it.historyId }
        removeFromHistory(historyIds)
    }

    fun restoreHistory(historyIds: List<Long>) {
        removalCoordinator.restore(historyIds)
    }

    fun commitRemoval(historyIds: List<Long>) {
        removalCoordinator.commit(historyIds)
    }

    fun removeAllHistory() {
        screenModelScope.launchIO {
            val result = removeHistory.awaitAll()
            if (!result) return@launchIO
            _events.send(Event.HistoryCleared)
        }
    }

    fun updateSearchQuery(query: String?) {
        mutableState.update { it.copy(searchQuery = query) }
    }

    fun setDialog(dialog: Dialog?) {
        mutableState.update { it.copy(dialog = dialog) }
    }

    /**
     * Get user categories.
     *
     * @return List of categories, not including the default category
     */
    suspend fun getCategories(): List<Category> {
        return getCategories.await().filterNot { it.isSystemCategory }
    }

    private fun moveMangaToCategory(mangaId: Long, categories: Category?) {
        val categoryIds = listOfNotNull(categories).map { it.id }
        moveMangaToCategory(mangaId, categoryIds)
    }

    private fun moveMangaToCategory(mangaId: Long, categoryIds: List<Long>) {
        screenModelScope.launchIO {
            setMangaCategories.await(mangaId, categoryIds)
        }
    }

    fun moveMangaToCategoriesAndAddToLibrary(manga: Manga, categories: List<Long>) {
        moveMangaToCategory(manga.id, categories)

        if (manga.favorite) return

        screenModelScope.launchIO {
            updateManga.awaitUpdateFavorite(manga.id, true)
        }
    }

    private suspend fun getMangaCategoryIds(manga: Manga): List<Long> {
        return getCategories.await(manga.id)
            .map { it.id }
    }

    fun addFavorite(mangaId: Long) {
        screenModelScope.launchIO {
            val manga = getManga.await(mangaId) ?: return@launchIO

            val duplicate = getDuplicateLibraryManga.await(manga)
                .firstOrNull { it.isNovel == manga.isNovel }
            if (duplicate != null) {
                mutableState.update { it.copy(dialog = Dialog.DuplicateManga(manga, duplicate)) }
                return@launchIO
            }

            addFavorite(manga)
        }
    }

    fun addFavorite(manga: Manga) {
        screenModelScope.launchIO {
            // Move to default category if applicable
            val categories = getCategories()
            val defaultCategoryId = libraryPreferences.defaultMangaCategory().get().toLong()
            val defaultCategory = categories.find { it.id == defaultCategoryId }

            when {
                // Default category set
                defaultCategory != null -> {
                    val result = updateManga.awaitUpdateFavorite(manga.id, true)
                    if (!result) return@launchIO
                    moveMangaToCategory(manga.id, defaultCategory)
                }

                // Automatic 'Default' or no categories
                defaultCategoryId == 0L || categories.isEmpty() -> {
                    val result = updateManga.awaitUpdateFavorite(manga.id, true)
                    if (!result) return@launchIO
                    moveMangaToCategory(manga.id, null)
                }

                // Choose a category
                else -> showChangeCategoryDialog(manga)
            }

            // Sync with tracking services if applicable
            addTracks.bindEnhancedTrackers(manga, sourceManager.getOrStub(manga.source))
        }
    }

    fun showMigrateDialog(currentManga: Manga, duplicate: Manga) {
        mutableState.update { currentState ->
            currentState.copy(dialog = Dialog.Migrate(newManga = currentManga, oldManga = duplicate))
        }
    }

    fun showChangeCategoryDialog(manga: Manga) {
        screenModelScope.launch {
            val categories = getCategories()
            val selection = getMangaCategoryIds(manga)
            mutableState.update { currentState ->
                currentState.copy(
                    dialog = Dialog.ChangeCategory(
                        manga = manga,
                        initialSelection = categories.mapAsCheckboxState { it.id in selection }.toImmutableList(),
                    ),
                )
            }
        }
    }

    @Immutable
    data class State(
        val searchQuery: String? = null,
        val list: List<MangaHistoryUiModel>? = null,
        val dialog: Dialog? = null,
        val historyContent: HistoryContent? = null,
    )

    sealed interface Dialog {
        data object DeleteAll : Dialog
        data class Delete(val history: MangaHistoryWithRelations) : Dialog
        data class DuplicateManga(val manga: Manga, val duplicate: Manga) : Dialog
        data class ChangeCategory(
            val manga: Manga,
            val initialSelection: ImmutableList<CheckboxState<Category>>,
        ) : Dialog
        data class Migrate(val newManga: Manga, val oldManga: Manga) : Dialog
    }

    sealed interface Event {
        data class EntriesRemoved(val historyIds: List<Long>) : Event
        data class OpenChapter(val chapter: Chapter?) : Event
        data object InternalError : Event
        data object HistoryCleared : Event
    }
}
