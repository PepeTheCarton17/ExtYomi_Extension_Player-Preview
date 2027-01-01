package eu.kanade.tachiyomi.ui.history.anime

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.core.util.insertSeparators
import eu.kanade.domain.entries.anime.interactor.UpdateAnime
import eu.kanade.domain.history.HistoryContent
import eu.kanade.domain.history.HistoryEntry
import eu.kanade.domain.history.toHistoryEntry
import eu.kanade.domain.items.episode.interactor.SetSeenStatus
import eu.kanade.domain.track.anime.interactor.AddAnimeTracks
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.presentation.entries.anime.components.cast.CastEpisode
import eu.kanade.presentation.history.anime.AnimeHistoryUiModel
import eu.kanade.tachiyomi.ui.history.HistoryRemovalCoordinator
import eu.kanade.tachiyomi.ui.history.PendingHistoryRemoval
import eu.kanade.tachiyomi.ui.history.RemovedHistoryEntry
import eu.kanade.tachiyomi.ui.player.cache.VideoCacheProxy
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
import tachiyomi.domain.category.anime.interactor.GetAnimeCategories
import tachiyomi.domain.category.anime.interactor.SetAnimeCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.entries.anime.interactor.GetDuplicateLibraryAnime
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.history.anime.interactor.GetAnimeHistory
import tachiyomi.domain.history.anime.interactor.GetNextEpisodes
import tachiyomi.domain.history.anime.interactor.RemoveAnimeHistory
import tachiyomi.domain.history.anime.interactor.UpsertAnimeHistory
import tachiyomi.domain.history.anime.model.AnimeHistoryEntry
import tachiyomi.domain.history.anime.model.AnimeHistoryUpdate
import tachiyomi.domain.history.anime.model.AnimeHistoryWithRelations
import tachiyomi.domain.items.episode.interactor.GetEpisode
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date

class AnimeHistoryScreenModel(
    private val context: Application = Injekt.get(),
    private val addTracks: AddAnimeTracks = Injekt.get(),
    private val getCategories: GetAnimeCategories = Injekt.get(),
    private val getDuplicateLibraryAnime: GetDuplicateLibraryAnime = Injekt.get(),
    private val getHistory: GetAnimeHistory = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getEpisode: GetEpisode = Injekt.get(),
    private val getNextEpisodes: GetNextEpisodes = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val removeHistory: RemoveAnimeHistory = Injekt.get(),
    private val upsertHistory: UpsertAnimeHistory = Injekt.get(),
    private val setAnimeCategories: SetAnimeCategories = Injekt.get(),
    private val setSeenStatus: SetSeenStatus = Injekt.get(),
    private val updateAnime: UpdateAnime = Injekt.get(),
    val snackbarHostState: SnackbarHostState = SnackbarHostState(),
    private val sourceManager: AnimeSourceManager = Injekt.get(),
) : StateScreenModel<AnimeHistoryScreenModel.State>(State()) {

    private val standaloneSourceId = StandaloneScope.sourceIdFor(StandaloneScope.KIND_ANIME)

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
                AnimeHistoryUpdate(
                    episodeId = entry.itemId,
                    seenAt = Date(entry.viewedAt),
                ),
            )
        },
        onError = { error -> logcat(LogPriority.ERROR, error) },
    )

    init {
        screenModelScope.launch {
            _query.collectLatest { query ->
                getHistory.subscribe(query ?: "")
                    .distinctUntilChanged()
                    .catch { error ->
                        logcat(LogPriority.ERROR, error)
                        _events.send(Event.InternalError)
                    }
                    .map { it.toAnimeHistoryUiModels() }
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

    private fun List<AnimeHistoryWithRelations>.toAnimeHistoryUiModels(): List<AnimeHistoryUiModel> {
        return filter { standaloneSourceId < 0 || it.coverData.sourceId == standaloneSourceId }
            .map { AnimeHistoryUiModel.Item(it) }
            .insertSeparators { before, after ->
                val beforeDate = before?.item?.seenAt?.time?.toLocalDate()
                val afterDate = after?.item?.seenAt?.time?.toLocalDate()
                when {
                    beforeDate != afterDate && afterDate != null -> AnimeHistoryUiModel.Header(afterDate)
                    // Return null to avoid adding a separator between two items.
                    else -> null
                }
            }
    }

    private fun List<AnimeHistoryEntry>.toHistoryEntries(): List<HistoryEntry> {
        return filter { standaloneSourceId < 0 || it.coverData.sourceId == standaloneSourceId }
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

    suspend fun getNextEpisode(): Episode? {
        return withIOContext { getNextEpisodes.await(onlyUnseen = false).firstOrNull() }
    }

    fun getNextEpisodeForAnime(animeId: Long, episodeId: Long, toCast: Boolean = false) {
        screenModelScope.launchIO {
            val episode = getNextEpisodes.await(animeId, episodeId, onlyUnseen = false).firstOrNull()
            _events.send(if (toCast && episode != null) Event.CastEpisode(episode) else Event.OpenEpisode(episode))
        }
    }

    suspend fun getAnime(animeId: Long): Anime? = withIOContext { getAnime.await(animeId) }

    suspend fun getEpisode(episodeId: Long): Episode? = withIOContext { getEpisode.await(episodeId) }

    /** The episodes of [entries] with their anime, in the same order. */
    suspend fun castEpisodes(entries: List<HistoryEntry>): List<CastEpisode> = withIOContext {
        val animeById = entries.map { it.titleId }.distinct()
            .mapNotNull { getAnime.await(it) }
            .associateBy { it.id }
        entries.mapNotNull { entry ->
            val anime = animeById[entry.titleId] ?: return@mapNotNull null
            getEpisode.await(entry.itemId)?.let { CastEpisode(anime, it) }
        }
    }

    fun removeFromHistory(history: AnimeHistoryWithRelations) {
        screenModelScope.launchIO {
            removeHistory.await(history)
        }
    }

    fun removeAllFromHistory(animeId: Long) {
        screenModelScope.launchIO {
            removeHistory.await(animeId)
        }
    }

    /** Marks the episodes as seen like the updates screen does. */
    fun markEpisodesSeen(animeId: Long, episodeIds: List<Long>) {
        if (episodeIds.isEmpty()) return
        screenModelScope.launchIO {
            try {
                val episodes = episodeIds.mapNotNull { getEpisode.await(it) }
                if (episodes.isEmpty()) return@launchIO
                val result = setSeenStatus.await(seen = true, episodes = episodes.toTypedArray())
                if (result is SetSeenStatus.Result.InternalError) {
                    logcat(LogPriority.ERROR, result.error)
                    _events.send(Event.InternalError)
                    return@launchIO
                }
                val sourceId = getAnime.await(animeId)?.source ?: return@launchIO
                VideoCacheProxy.clearFinishedEpisodes(context, sourceId, episodes.map { it.url })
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

    fun removeTitleFromHistory(animeId: Long) {
        val historyIds = latestEntries.filter { it.titleId == animeId }.map { it.historyId }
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

    private fun moveAnimeToCategory(animeId: Long, categories: Category?) {
        val categoryIds = listOfNotNull(categories).map { it.id }
        moveAnimeToCategory(animeId, categoryIds)
    }

    private fun moveAnimeToCategory(animeId: Long, categoryIds: List<Long>) {
        screenModelScope.launchIO {
            setAnimeCategories.await(animeId, categoryIds)
        }
    }

    fun moveAnimeToCategoriesAndAddToLibrary(anime: Anime, categories: List<Long>) {
        moveAnimeToCategory(anime.id, categories)
        if (anime.favorite) return

        screenModelScope.launchIO {
            updateAnime.awaitUpdateFavorite(anime.id, true)
        }
    }

    private suspend fun getAnimeCategoryIds(anime: Anime): List<Long> {
        return getCategories.await(anime.id)
            .map { it.id }
    }

    fun addFavorite(animeId: Long) {
        screenModelScope.launchIO {
            val anime = getAnime.await(animeId) ?: return@launchIO

            val duplicate = getDuplicateLibraryAnime.await(anime).getOrNull(0)
            if (duplicate != null) {
                mutableState.update { it.copy(dialog = Dialog.DuplicateAnime(anime, duplicate)) }
                return@launchIO
            }

            addFavorite(anime)
        }
    }

    fun addFavorite(anime: Anime) {
        screenModelScope.launchIO {
            // Move to default category if applicable
            val categories = getCategories()
            val defaultCategoryId = libraryPreferences.defaultAnimeCategory().get().toLong()
            val defaultCategory = categories.find { it.id == defaultCategoryId }

            when {
                // Default category set
                defaultCategory != null -> {
                    val result = updateAnime.awaitUpdateFavorite(anime.id, true)
                    if (!result) return@launchIO
                    moveAnimeToCategory(anime.id, defaultCategory)
                }

                // Automatic 'Default' or no categories
                defaultCategoryId == 0L || categories.isEmpty() -> {
                    val result = updateAnime.awaitUpdateFavorite(anime.id, true)
                    if (!result) return@launchIO
                    moveAnimeToCategory(anime.id, null)
                }

                // Choose a category
                else -> showChangeCategoryDialog(anime)
            }

            // Sync with tracking services if applicable
            addTracks.bindEnhancedTrackers(anime, sourceManager.getOrStub(anime.source))
        }
    }

    fun showMigrateDialog(currentAnime: Anime, duplicate: Anime) {
        mutableState.update { currentState ->
            currentState.copy(dialog = Dialog.Migrate(newAnime = currentAnime, oldAnime = duplicate))
        }
    }

    fun showChangeCategoryDialog(anime: Anime) {
        screenModelScope.launch {
            val categories = getCategories()
            val selection = getAnimeCategoryIds(anime)
            mutableState.update { currentState ->
                currentState.copy(
                    dialog = Dialog.ChangeCategory(
                        anime = anime,
                        initialSelection = categories.mapAsCheckboxState { it.id in selection }.toImmutableList(),
                    ),
                )
            }
        }
    }

    @Immutable
    data class State(
        val searchQuery: String? = null,
        val list: List<AnimeHistoryUiModel>? = null,
        val dialog: Dialog? = null,
        val historyContent: HistoryContent? = null,
    )

    sealed interface Dialog {
        data object DeleteAll : Dialog
        data class Delete(val history: AnimeHistoryWithRelations) : Dialog
        data class DuplicateAnime(val anime: Anime, val duplicate: Anime) : Dialog
        data class ChangeCategory(
            val anime: Anime,
            val initialSelection: ImmutableList<CheckboxState<Category>>,
        ) : Dialog
        data class Migrate(val newAnime: Anime, val oldAnime: Anime) : Dialog
    }

    sealed interface Event {
        data class EntriesRemoved(val historyIds: List<Long>) : Event
        data class OpenEpisode(val episode: Episode?) : Event
        data class CastEpisode(val episode: Episode) : Event
        data object InternalError : Event
        data object HistoryCleared : Event
    }
}
