package eu.kanade.tachiyomi.ui.home

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.entries.anime.model.toDomainAnime
import eu.kanade.domain.entries.anime.model.toSAnime
import eu.kanade.domain.entries.manga.model.toDomainManga
import eu.kanade.domain.items.episode.interactor.SyncEpisodesWithSource
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.ContentFormat
import eu.kanade.domain.ui.model.HomeFeedSort
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.home.HomeFeedDataSource
import eu.kanade.tachiyomi.data.home.HomeFeedFormatMetadata
import eu.kanade.tachiyomi.data.home.HomeFeedMedia
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.manga.DownloadedSourceIds
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterCache
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.resolveUri
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.reader.loader.NovelSourceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.entries.anime.interactor.GetLibraryAnime
import tachiyomi.domain.entries.anime.interactor.NetworkToLocalAnime
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.manga.interactor.GetLibraryManga
import tachiyomi.domain.entries.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.history.anime.interactor.GetAnimeHistory
import tachiyomi.domain.history.manga.interactor.GetMangaHistory
import tachiyomi.domain.items.episode.interactor.GetEpisode
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.source.manga.service.MangaSourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Feed for the Animetail-style Home.
 *
 * In a generated standalone the cards are entries of the single bundled extension: the public
 * feed is only a source of suggestions, and a suggestion is shown only when its normalised title
 * matches an entry of the extension exactly. In the generator (no standalone scope) the classic
 * global feed is kept unchanged.
 */
class StandaloneFeedScreenModel : StateScreenModel<StandaloneFeedScreenModel.State>(State()) {

    private val dataSource = HomeFeedDataSource()
    private val uiPreferences: UiPreferences = Injekt.get()
    private val sourcePreferences: SourcePreferences = Injekt.get()
    private val playerPreferences: PlayerPreferences = Injekt.get()
    private val getAnimeHistory: GetAnimeHistory = Injekt.get()
    private val getMangaHistory: GetMangaHistory = Injekt.get()
    private val getEpisodesByAnimeId: GetEpisodesByAnimeId = Injekt.get()
    private val getEpisode: GetEpisode = Injekt.get()
    private val getAnime: GetAnime = Injekt.get()
    private val getLibraryAnime: GetLibraryAnime = Injekt.get()
    private val getLibraryManga: GetLibraryManga = Injekt.get()
    private val syncEpisodesWithSource: SyncEpisodesWithSource = Injekt.get()
    private val animeSourceManager: AnimeSourceManager = Injekt.get()
    private val mangaSourceManager: MangaSourceManager = Injekt.get()
    private val networkToLocalAnime: NetworkToLocalAnime = Injekt.get()
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get()

    private val isStandalone = StandaloneScope.isActive
    private val applicationContext: Application = Injekt.get()

    private val cacheFile get() = java.io.File(
        Injekt.get<android.app.Application>().cacheDir,
        // v6: first-page snapshots from the staged scroll flow.
        "new_home_feed_cache_v6.json",
    )

    // In the generator (no standalone config) the feed is global: show both anime and manga.
    private val isAnimeScope = !isStandalone || StandaloneScope.appliesTo(StandaloneScope.KIND_ANIME)
    private val isNovelScope = StandaloneScope.appliesTo(StandaloneScope.KIND_NOVEL)
    private val isMangaContent = !isStandalone ||
        StandaloneScope.appliesTo(StandaloneScope.KIND_MANGA) ||
        isNovelScope
    private val sourceId = StandaloneScope.sourceId

    // Query and filters selected in the standalone Home. A search can auto-select a source filter
    // by name, so remember which one was automatic in order to clear it on the next query.
    private var currentAnimeFilters: AnimeFilterList? = null
    private var currentMangaFilters: FilterList? = null
    private var autoSelectedAnimeCategory: String? = null
    private var autoSelectedMangaCategory: String? = null
    private var pendingSearchQuery = ""
    private var currentTrendingName: String? = null

    /** True when the standalone source has no popular page and the catalogue search is used instead. */
    private var standalonePopularFallback = false

    /** True when the standalone popular row is filled from AniList instead of the source page. */
    private var standalonePopularUsesSuggestions = false

    /** Genre used by the host's "recommended" request; reused when that row loads more pages. */
    private var currentHostGenre: String? = null

    /** Category (normalized) to the active source ids that advertise it, for the genre grid. */
    private var categorySupport: Map<String, Set<Long>> = emptyMap()

    private var refreshJob: Job? = null
    private var refreshGeneration = 0
    private var heroPreviewJob: Job? = null
    private var pendingRowsJob: Job? = null
    private var pendingRowsAutoJob: Job? = null
    private var recentJob: Job? = null
    private var filtersJob: Job? = null

    private data class PendingRowTask(
        val key: String,
        val formatPriority: Boolean = false,
        val retried: Boolean = false,
        val execute: suspend () -> FeedRow?,
    )

    /** Secondary rows (extension/category) not shown yet; consumed by the scroll flow. */
    private val pendingRowQueue = java.util.concurrent.ConcurrentLinkedQueue<PendingRowTask>()

    /** Discovered category/format rows are prioritized over remaining extension strips. */
    private val pendingCategoryQueue = java.util.concurrent.ConcurrentLinkedQueue<PendingRowTask>()

    /** Initial saved/default categories load immediately, without waiting for filter discovery. */
    private val pendingInitialCategoryQueue = java.util.concurrent.ConcurrentLinkedQueue<PendingRowTask>()

    /** Movie/series filter strips discovered from each extension. */
    private val pendingFormatTaskQueue = java.util.concurrent.ConcurrentLinkedQueue<PendingRowTask>()

    /** Source strips whose own extension is a movie/series source (usually movie-only apps). */
    private val pendingFormatSourceQueue = java.util.concurrent.ConcurrentLinkedQueue<PendingRowTask>()

    /** Automatic background batches after discovery so categories/format rows do not wait for scroll. */
    private val autoLoadBatches = AtomicInteger(0)

    private val plannedCategoryKeys = ConcurrentHashMap.newKeySet<String>()
    private val sessionRowKeys = ConcurrentHashMap.newKeySet<String>()
    private val inFlightRowKeys = ConcurrentHashMap.newKeySet<String>()

    /** Source-level formats (hook/name) and per-source format filter options discovered on Home. */
    private val sourceBaseFormats = ConcurrentHashMap<Pair<String, Long>, Set<ContentFormat>>()
    private val sourceFilterFormatOptions = ConcurrentHashMap<Pair<String, Long>, Map<ContentFormat, String>>()

    @Volatile
    private var lastHostSourceKeys: Set<Pair<String, Long>> = emptySet()

    /** Planned display order per row key so parallel loading still interleaves kinds. */
    private val rowOrder = ConcurrentHashMap<String, Int>()
    private val rowOrderCounter = AtomicInteger(0)

    private val pendingRowsLoading = AtomicBoolean(false)
    private val pendingRowsGuard = Any()
    private val sectionPaginationLock = Any()

    /** AniList suggestions run in parallel with the rows so the hero does not wait for them. */
    private var suggestionsJob: Job? = null

    /** Number of automatic retries for a hero card after a hoster/source stalls. */
    private val heroRetryAttempts = mutableMapOf<String, Int>()

    /** Preferred episode number per hero card, so fallback sources open the same episode. */
    private val heroEpisodeNumbers = mutableMapOf<String, Double>()

    /** Cooldown for refreshing an airing anime's episode list from its source. */
    private val episodeRefreshAt = mutableMapOf<Long, Long>()

    /** Current Home filters, exposed so the in-place catalogue grid shows the same listing. */
    val activeAnimeFilters: AnimeFilterList? get() = currentAnimeFilters
    val activeMangaFilters: FilterList? get() = currentMangaFilters
    val activeSearchQuery: String get() = pendingSearchQuery
    val activeTrendingName: String? get() = currentTrendingName

    init {
        mutableState.update {
            it.copy(
                itemsPerSection = uiPreferences.newHomeItemsPerSection().get().coerceIn(
                    MIN_ITEMS_PER_SECTION,
                    MAX_ITEMS_PER_SECTION,
                ),
                sortMode = uiPreferences.homeFeedSort().get(),
                continueVisibleCount = uiPreferences.newHomeItemsPerSection().get().coerceIn(
                    MIN_ITEMS_PER_SECTION,
                    MAX_ITEMS_PER_SECTION,
                ),
                heroPreviewEnabled = uiPreferences.homeHeroPreviewEnabled().get(),
                heroPreviewOnMobileData = uiPreferences.homeHeroPreviewMobileData().get(),
                heroPreviewRotationSeconds = uiPreferences.homeHeroPreviewRotationSeconds().get()
                    .coerceIn(MIN_HERO_ROTATION_SECONDS, MAX_HERO_ROTATION_SECONDS),
                heroPreviewSound = uiPreferences.homeHeroPreviewSound().get(),
                autoScrollHero = uiPreferences.homeHeroAutoScroll().get(),
            )
        }
        screenModelScope.launchIO {
            combine(getLibraryAnime.subscribe(), getLibraryManga.subscribe()) { anime, manga ->
                buildSet {
                    anime.forEach { add("anime:${it.id}") }
                    manga.forEach { add("manga:${it.id}") }
                }
            }.collect { keys ->
                mutableState.update { state ->
                    if (state.libraryKeys == keys) state else state.copy(libraryKeys = keys)
                }
            }
        }
        refresh()
        observeFeedSourcePreferences()
        // When untrusted extensions finish repairing their repository keys, the extension managers
        // reload and the catalogue source set changes. Refresh Home once any in-flight refresh
        // settles if it did not capture the new source set, so anime, manga and novels appear.
        screenModelScope.launchIO {
            var knownKeys = hostSourceKeys()
            combine(
                animeSourceManager.catalogueSources,
                mangaSourceManager.catalogueSources,
            ) { _, _ -> hostSourceKeys() }
                .distinctUntilChanged()
                .collect { keys ->
                    if (keys == knownKeys) return@collect
                    knownKeys = keys
                    delay(1_000)
                    val settledKeys = hostSourceKeys()
                    knownKeys = settledKeys
                    mutableState.first { !it.isLoading && !it.isRefreshing }
                    if (settledKeys != lastHostSourceKeys) {
                        logcat(LogPriority.ERROR) {
                            "HomeDiag: host sources changed (${settledKeys.size}); refreshing"
                        }
                        refresh()
                    }
                }
        }
        // On a cold start the first refresh can time out before the extension managers finish
        // loading. Once they are ready, retry once if the feed is still empty instead of leaving
        // the "no sources" screen until the user refreshes manually.
        screenModelScope.launchIO {
            withTimeoutOrNull(SOURCE_INIT_TIMEOUT) {
                coroutineScope {
                    launch { animeSourceManager.isInitialized.first { it } }
                    launch { mangaSourceManager.isInitialized.first { it } }
                }
            }
            val settled = mutableState.first { !it.isLoading && !it.isRefreshing }
            val empty = settled.trending.isEmpty() &&
                settled.recommended.isEmpty() &&
                settled.popular.isEmpty() &&
                settled.recent.isEmpty() &&
                settled.continueList.isEmpty() &&
                settled.feedRows.isEmpty()
            if (empty) {
                logcat(LogPriority.ERROR) {
                    "HomeDiag: source managers are ready but the feed is empty; retrying once"
                }
                refresh()
            }
        }
    }

    fun refresh() {
        val generation = ++refreshGeneration
        refreshJob?.cancel()
        suggestionsJob?.cancel()
        recentJob?.cancel()
        filtersJob?.cancel()
        pendingRowsJob?.cancel()
        pendingRowsAutoJob?.cancel()
        pendingRowQueue.clear()
        pendingCategoryQueue.clear()
        pendingInitialCategoryQueue.clear()
        pendingFormatTaskQueue.clear()
        pendingFormatSourceQueue.clear()
        autoLoadBatches.set(0)
        plannedCategoryKeys.clear()
        sessionRowKeys.clear()
        inFlightRowKeys.clear()
        sourceBaseFormats.clear()
        sourceFilterFormatOptions.clear()
        categorySupport = emptyMap()
        rowOrder.clear()
        rowOrderCounter.set(0)
        synchronized(pendingRowsGuard) {
            pendingRowsLoading.set(false)
        }
        stopHeroPreview()
        heroRetryAttempts.clear()
        heroEpisodeNumbers.clear()
        episodeRefreshAt.clear()
        refreshJob = screenModelScope.launchIO {
            val startedAt = System.currentTimeMillis()
            var completed = false
            logcat(LogPriority.ERROR) { "HomeDiag: refresh start (standalone=$isStandalone, generation=$generation)" }
            try {
                // Never gate the screen on network work: history is local and can be shown at once.
                mutableState.update {
                    it.copy(
                        isRefreshing = true,
                        isLoading = false,
                        filteredEntries = null,
                        hasPendingRows = false,
                        isLoadingMoreRows = false,
                    )
                }
                val continueList = loadContinue()
                mutableState.update { state ->
                    state.copy(
                        isLoading = false,
                        continueList = continueList.sortedByDescending { it.seenAt },
                        continueVisibleCount = state.itemsPerSection,
                    )
                }
                yield()

                // Show yesterday's feed immediately (Wi-Fi/unmetered only) while the network refresh
                // runs, so reopening Home no longer waits for every source.
                val cached = runCatching { readCache() }.getOrNull()
                logcat(LogPriority.ERROR) { "HomeDiag: cache hit=${cached != null}" }
                if (cached != null) {
                    mutableState.update { state ->
                        cached.copy(
                            isLoading = false,
                            isRefreshing = true,
                            continueList = state.continueList,
                            continueVisibleCount = state.continueVisibleCount,
                            itemsPerSection = state.itemsPerSection,
                            sortMode = state.sortMode,
                        )
                    }
                    yield()
                }

                val finished = if (isStandalone) {
                    refreshFromSource(continueList)
                } else {
                    refreshHost(continueList)
                }
                completed = finished
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Failed to refresh Home" }
            } finally {
                if (generation == refreshGeneration) {
                    mutableState.update { it.copy(isRefreshing = false, isLoading = false) }
                    if (completed) writeCache(mutableState.value)
                    val state = mutableState.value
                    logcat(LogPriority.ERROR) {
                        "HomeDiag: end in ${System.currentTimeMillis() - startedAt}ms " +
                            "(completed=$completed, rows=${state.feedRows.size}, " +
                            "categories=${state.categorySections.size}, trending=${state.trending.size}, " +
                            "recommended=${state.recommended.size}, popular=${state.popular.size}, " +
                            "recent=${state.recent.size})"
                    }
                }
            }
        }
    }

    /** Applies the Home's filter sheet directly to the bundled extension and shows only its hits. */
    fun applyAnimeFilters(filters: AnimeFilterList) {
        currentAnimeFilters = filters
        autoSelectedAnimeCategory = null
        screenModelScope.launchIO {
            mutableState.update { it.copy(isRefreshing = true, filteredEntries = emptyList()) }
            val (items, hasNext) = searchAnimePage(filters, pendingSearchQuery)
            mutableState.update {
                it.copy(
                    isRefreshing = false,
                    filteredEntries = items,
                    sectionPages = it.sectionPages + (SECTION_FILTERED to FeedPagination(1, hasNext)),
                )
            }
        }
    }

    fun applyMangaFilters(filters: FilterList) {
        currentMangaFilters = filters
        autoSelectedMangaCategory = null
        screenModelScope.launchIO {
            mutableState.update { it.copy(isRefreshing = true, filteredEntries = emptyList()) }
            val (items, hasNext) = searchMangaPage(filters, pendingSearchQuery)
            mutableState.update {
                it.copy(
                    isRefreshing = false,
                    filteredEntries = items,
                    sectionPages = it.sectionPages + (SECTION_FILTERED to FeedPagination(1, hasNext)),
                )
            }
        }
    }

    /**
     * Searches inside the standalone Home instead of navigating to another catalogue. When the
     * query names one of the source's filters (a genre, for example), that filter is selected and
     * the search uses it, mirroring the catalogue's genre search; otherwise the text is passed to
     * the source together with the filters already chosen in the Home's filter sheet.
     */
    fun search(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            clearFilters()
            return
        }
        pendingSearchQuery = trimmed
        if (StandaloneScope.appliesTo(StandaloneScope.KIND_ANIME)) {
            searchAnime(trimmed)
        } else {
            searchManga(trimmed)
        }
    }

    private fun searchAnime(query: String) {
        val source = animeSourceManager.get(sourceId) as? AnimeCatalogueSource ?: return
        val filters = currentAnimeFilters ?: source.safeFilterList()
        currentAnimeFilters = filters
        autoSelectedAnimeCategory?.let { clearAnimeCategory(filters, it) }
        autoSelectedAnimeCategory = null
        val matched = applyAnimeCategory(filters, query)
        if (matched) autoSelectedAnimeCategory = query
        // The catalogue does the same for a genre: it searches with the filter, not as plain text.
        val effectiveQuery = if (matched) "" else query
        pendingSearchQuery = effectiveQuery
        screenModelScope.launchIO {
            mutableState.update {
                it.copy(
                    isRefreshing = true,
                    filteredEntries = emptyList(),
                    searchQuery = query,
                    activeFilterName = if (matched) query else null,
                    sectionPages = it.sectionPages + (SECTION_FILTERED to FeedPagination()),
                )
            }
            val (items, hasNext) = searchAnimePage(filters, effectiveQuery)
            mutableState.update {
                it.copy(
                    isRefreshing = false,
                    filteredEntries = items,
                    sectionPages = it.sectionPages + (SECTION_FILTERED to FeedPagination(1, hasNext)),
                )
            }
        }
    }

    private fun searchManga(query: String) {
        val source = mangaSourceManager.get(sourceId) as? CatalogueSource ?: return
        val filters = currentMangaFilters ?: source.safeFilterList()
        currentMangaFilters = filters
        autoSelectedMangaCategory?.let { clearMangaCategory(filters, it) }
        autoSelectedMangaCategory = null
        val matched = applyMangaCategory(filters, query)
        if (matched) autoSelectedMangaCategory = query
        val effectiveQuery = if (matched) "" else query
        pendingSearchQuery = effectiveQuery
        screenModelScope.launchIO {
            mutableState.update {
                it.copy(
                    isRefreshing = true,
                    filteredEntries = emptyList(),
                    searchQuery = query,
                    activeFilterName = if (matched) query else null,
                    sectionPages = it.sectionPages + (SECTION_FILTERED to FeedPagination()),
                )
            }
            val (items, hasNext) = searchMangaPage(filters, effectiveQuery)
            mutableState.update {
                it.copy(
                    isRefreshing = false,
                    filteredEntries = items,
                    sectionPages = it.sectionPages + (SECTION_FILTERED to FeedPagination(1, hasNext)),
                )
            }
        }
    }

    private fun canUseNetworkCache(): Boolean {
        val cm = Injekt.get<android.app.Application>()
            .getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val hasInternet = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val isWifi = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
        val isEthernet = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
        val isUnmetered = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        // User asked: only when opened with internet/wifi (not mobile data).
        return hasInternet && (isWifi || isEthernet || isUnmetered)
    }

    private fun readCache(): State? {
        return runCatching {
            if (!cacheFile.exists()) return null
            val ageMs = System.currentTimeMillis() - cacheFile.lastModified()
            if (ageMs > 24L * 60L * 60L * 1000L) return null
            if (!canUseNetworkCache()) return null
            val json = cacheFile.readText()
            val obj = org.json.JSONObject(json)
            fun arr(key: String) = obj.optJSONArray(key) ?: org.json.JSONArray()
            fun item(o: org.json.JSONObject) = FeedItem(
                id = o.optLong("id"),
                localId = o.optLong("localId").takeIf { it > 0L },
                title = o.optString("title"),
                nativeTitle = o.optString("nativeTitle").ifBlank { null },
                bannerUrl = o.optString("bannerUrl").ifBlank { null },
                sourceBannerUrl = o.optString("sourceBannerUrl").ifBlank { null },
                coverUrl = o.optString("coverUrl"),
                sourceCoverUrl = o.optString("sourceCoverUrl").ifBlank { null },
                isAnime = o.optBoolean("isAnime"),
                rating = o.optString("rating"),
                ratingValue = o.optDouble("ratingValue").takeIf { !it.isNaN() },
                synopsis = o.optString("synopsis"),
                format = o.optString("format"),
                genres = o.optJSONArray("genres")?.let { a -> List(a.length()) { i -> a.optString(i) } } ?: emptyList(),
                available = o.optBoolean("available", false),
                sourceId = o.optLong("sourceId").takeIf { it != 0L },
                sourceKind = o.optString("sourceKind").ifBlank { null },
                sourceLang = o.optString("sourceLang").ifBlank { null },
                episodeCount = o.optInt("episodeCount").takeIf { it > 0 },
                airingAt = o.optLong("airingAt").takeIf { it > 0L },
                contentFormats = o.optJSONArray("contentFormats")?.let { a ->
                    List(a.length()) { i ->
                        runCatching { ContentFormat.valueOf(a.optString(i)) }.getOrNull()
                    }.filterNotNull().toSet()
                } ?: emptySet(),
            )
            fun list(
                key: String,
            ): List<FeedItem> = arr(key).let { a -> List(a.length()) { i -> item(a.getJSONObject(i)) } }
            val disabledAnime = uiPreferences.homeFeedDisabledSources(KIND_ANIME).get()
            val disabledManga = uiPreferences.homeFeedDisabledSources(KIND_MANGA).get()
            val disabledNovel = uiPreferences.homeFeedDisabledSources(KIND_NOVEL).get()
            fun isSourceAllowed(kind: String, sourceId: Long): Boolean {
                if (sourceId <= 0L) return true
                if (DownloadedSourceIds.isDownloadedMangaSource(sourceId) ||
                    DownloadedSourceIds.isDownloadedAnimeSource(sourceId)
                ) {
                    return false
                }
                val disabled = when (kind) {
                    KIND_ANIME -> disabledAnime
                    KIND_MANGA -> disabledManga
                    KIND_NOVEL -> disabledNovel
                    else -> emptySet()
                }
                if (sourceId.toString() in disabled) return false
                return when (kind) {
                    KIND_ANIME ->
                        !animeSourceManager.isInitialized.value ||
                            animeSourceManager.get(sourceId) != null
                    KIND_MANGA, KIND_NOVEL ->
                        !mangaSourceManager.isInitialized.value ||
                            mangaSourceManager.get(sourceId) != null
                    else -> true
                }
            }
            fun filterItems(kind: String?, items: List<FeedItem>): List<FeedItem> {
                return items.filter { item ->
                    val sid = item.sourceId ?: return@filter true
                    val k = item.sourceKind ?: kind ?: return@filter true
                    isSourceAllowed(k, sid)
                }
            }
            val rows = arr("feedRows").let { a ->
                List(a.length()) { i ->
                    val o = a.getJSONObject(i)
                    FeedRow(
                        key = o.optString("key"),
                        kind = o.optString("kind").ifBlank { o.optString("sourceKind") },
                        category = o.optString("category").ifBlank { null },
                        format = o.optString("format").ifBlank { null }
                            ?.let { runCatching { ContentFormat.valueOf(it) }.getOrNull() },
                        sourceId = o.optLong("sourceId").takeIf { it > 0L },
                        sourceName = o.optString("sourceName").ifBlank { null },
                        sourceLang = o.optString("sourceLang").ifBlank { null },
                        items =
                        o.optJSONArray("items")?.let { ia -> List(ia.length()) { j -> item(ia.getJSONObject(j)) } }
                            ?: emptyList(),
                        hasNextPage = o.optBoolean("hasNextPage", false),
                        latest = o.optBoolean("latest", false),
                    )
                }.filter { row -> isSourceAllowed(row.kind, row.sourceId ?: 0L) }
                    .map { row -> row.copy(items = filterItems(row.kind, row.items)) }
                    .filter { it.items.isNotEmpty() }
            }
            val categorySections = arr("categorySections").let { a ->
                List(a.length()) { i ->
                    val o = a.getJSONObject(i)
                    FeedCategory(
                        name = o.optString("name"),
                        items = o.optJSONArray("items")?.let { ia ->
                            List(ia.length()) { j -> item(ia.getJSONObject(j)) }
                        } ?: emptyList(),
                        hasNextPage = o.optBoolean("hasNextPage", false),
                    )
                }
            }.filter { it.items.isNotEmpty() }
            val sectionPages = obj.optJSONObject("sectionPages")?.let { pages ->
                pages.keys().asSequence().associateWith { key ->
                    val page = pages.optJSONObject(key)
                    FeedPagination(
                        page = page?.optInt("page", 1) ?: 1,
                        hasNextPage = page?.optBoolean("hasNextPage", false) ?: false,
                    )
                }
            } ?: emptyMap()
            mutableState.value.copy(
                isLoading = false,
                isRefreshing = false,
                recent = filterItems(null, list("recent")),
                trending = filterItems(null, list("trending")),
                recommended = filterItems(null, list("recommended")),
                popular = filterItems(null, list("popular")),
                allEntries = filterItems(null, list("allEntries")),
                categorySections = categorySections
                    .map { category -> category.copy(items = filterItems(null, category.items)) }
                    .filter { it.items.isNotEmpty() },
                sectionPages = sectionPages,
                feedRows = rows,
                continueList = mutableState.value.continueList,
            )
        }.getOrNull()
    }

    private fun writeCache(state: State) {
        runCatching {
            if (!canUseNetworkCache()) return
            fun item(o: FeedItem) = org.json.JSONObject().apply {
                put("id", o.id)
                put("localId", o.localId ?: 0L)
                put("title", o.title)
                put("nativeTitle", o.nativeTitle ?: "")
                put("bannerUrl", o.bannerUrl ?: "")
                put("sourceBannerUrl", o.sourceBannerUrl ?: "")
                put("coverUrl", o.coverUrl)
                put("sourceCoverUrl", o.sourceCoverUrl ?: "")
                put("isAnime", o.isAnime)
                put("rating", o.rating)
                o.ratingValue?.let { put("ratingValue", it) }
                put("synopsis", o.synopsis)
                put("format", o.format)
                put("genres", org.json.JSONArray(o.genres))
                put("available", o.available)
                put("sourceId", o.sourceId ?: 0L)
                put("sourceKind", o.sourceKind ?: "")
                put(
                    "sourceLang",
                    o.sourceLang ?: "",
                )
                put("episodeCount", o.episodeCount ?: 0)
                put("airingAt", o.airingAt ?: 0L)
                put("contentFormats", org.json.JSONArray(o.contentFormats.map { it.name }))
            }
            fun arr(list: List<FeedItem>) = org.json.JSONArray().also { a -> list.take(20).forEach { a.put(item(it)) } }
            val obj = org.json.JSONObject().apply {
                put("recent", arr(state.recent))
                put("trending", arr(state.trending))
                put("recommended", arr(state.recommended))
                put("popular", arr(state.popular))
                put("allEntries", arr(state.allEntries))
                put(
                    "categorySections",
                    org.json.JSONArray().also { a ->
                        state.categorySections.take(20).forEach { category ->
                            a.put(
                                org.json.JSONObject().apply {
                                    put("name", category.name)
                                    put("hasNextPage", category.hasNextPage)
                                    put("items", arr(category.items))
                                },
                            )
                        }
                    },
                )
                put(
                    "sectionPages",
                    org.json.JSONObject().also { pages ->
                        state.sectionPages.entries.take(60).forEach { (key, page) ->
                            pages.put(
                                key,
                                org.json.JSONObject().apply {
                                    put("page", page.page)
                                    put("hasNextPage", page.hasNextPage)
                                },
                            )
                        }
                    },
                )
                put(
                    "feedRows",
                    org.json.JSONArray().also { a ->
                        state.feedRows.take(36).forEach { row ->
                            a.put(
                                org.json.JSONObject().apply {
                                    put("key", row.key)
                                    put("kind", row.kind)
                                    put("category", row.category ?: "")
                                    put("format", row.format?.name ?: "")
                                    put("sourceId", row.sourceId ?: 0L)
                                    put("sourceName", row.sourceName ?: "")
                                    put("sourceLang", row.sourceLang ?: "")
                                    put("hasNextPage", row.hasNextPage)
                                    put("latest", row.latest)
                                    put("items", arr(row.items))
                                },
                            )
                        }
                    },
                )
            }
            cacheFile.writeText(obj.toString())
        }
    }

    fun clearFilters() {
        currentAnimeFilters = null
        currentMangaFilters = null
        autoSelectedAnimeCategory = null
        autoSelectedMangaCategory = null
        pendingSearchQuery = ""
        mutableState.update { state ->
            state.copy(
                filteredEntries = null,
                searchQuery = "",
                activeFilterName = null,
                sectionPages = state.sectionPages - SECTION_FILTERED,
            )
        }
    }

    fun toggleFeatured() = mutableState.update { it.copy(showFeatured = !it.showFeatured) }

    fun toggleContinue() = mutableState.update { it.copy(showContinue = !it.showContinue) }

    fun toggleRecommended() = mutableState.update { it.copy(showRecommended = !it.showRecommended) }

    fun togglePopular() = mutableState.update { it.copy(showPopular = !it.showPopular) }

    fun toggleAutoScrollHero() {
        val enabled = !mutableState.value.autoScrollHero
        uiPreferences.homeHeroAutoScroll().set(enabled)
        mutableState.update { it.copy(autoScrollHero = enabled) }
    }

    fun toggleHeroPreview() {
        val enabled = !mutableState.value.heroPreviewEnabled
        uiPreferences.homeHeroPreviewEnabled().set(enabled)
        mutableState.update { it.copy(heroPreviewEnabled = enabled) }
    }

    fun toggleHeroPreviewMobileData() {
        val allowed = !mutableState.value.heroPreviewOnMobileData
        uiPreferences.homeHeroPreviewMobileData().set(allowed)
        mutableState.update { it.copy(heroPreviewOnMobileData = allowed) }
    }

    fun setHeroPreviewRotationSeconds(seconds: Int) {
        val coerced = seconds.coerceIn(MIN_HERO_ROTATION_SECONDS, MAX_HERO_ROTATION_SECONDS)
        uiPreferences.homeHeroPreviewRotationSeconds().set(coerced)
        mutableState.update { it.copy(heroPreviewRotationSeconds = coerced) }
    }

    fun toggleHeroPreviewSound() {
        val sound = !mutableState.value.heroPreviewSound
        uiPreferences.homeHeroPreviewSound().set(sound)
        mutableState.update { it.copy(heroPreviewSound = sound) }
    }

    fun toggleOnlyAvailable() = mutableState.update { it.copy(onlyAvailable = !it.onlyAvailable) }

    fun setItemsPerSection(count: Int) {
        val coerced = count.coerceIn(MIN_ITEMS_PER_SECTION, MAX_ITEMS_PER_SECTION)
        uiPreferences.newHomeItemsPerSection().set(coerced)
        mutableState.update {
            it.copy(itemsPerSection = coerced, continueVisibleCount = coerced)
        }
    }

    private suspend fun safeFeed(
        anime: Boolean,
        sort: String,
        genre: String? = null,
        page: Int = 1,
    ): List<HomeFeedMedia> = withIOContext {
        runCatching {
            withTimeout(ANILIST_TIMEOUT) { dataSource.getMedia(anime, sort, genre, page) }
        }.onFailure { error ->
            logcat(LogPriority.WARN, error) { "AniList feed request failed ($anime, $sort)" }
        }.getOrDefault(emptyList())
    }

    private fun toGlobalFeedItem(media: HomeFeedMedia) = FeedItem(
        id = media.id,
        title = media.title,
        nativeTitle = media.nativeTitle,
        bannerUrl = media.bannerUrl,
        coverUrl = media.coverUrl,
        isAnime = media.isAnime,
        rating = media.rating,
        ratingValue = media.ratingValue,
        synopsis = media.synopsis,
        format = media.format,
        genres = media.genres,
        contentFormats = HomeFeedFormatMetadata.detect(null, media.genres, media.format),
        episodeCount = media.episodeCount,
        airingAt = media.airingAt,
    )

    /**
     * Host: "Recent" uses each enabled extension's latest listing, the same source as the normal
     * catalogue's Latest page. History and library updates are deliberately not used here.
     */
    private suspend fun loadGlobalRecent(sources: List<HostSource>): List<FeedItem> = withIOContext {
        coroutineScope {
            val animeRecent = async {
                sources.filter { it.kind == KIND_ANIME }.take(MAX_RECENT_SOURCES)
                    .map { ref ->
                        async {
                            val source = animeSourceFor(ref.id) ?: return@async emptyList()
                            val page = runCatching {
                                withTimeout(SEARCH_TIMEOUT) { source.getLatestUpdates(1) }
                            }.getOrNull() ?: return@async emptyList()
                            page.animes.take(RECENT_PER_SOURCE).map { anime ->
                                FeedItem(
                                    id = source.id * 31L + anime.url.hashCode().toLong(),
                                    title = anime.title,
                                    sourceBannerUrl = anime.background_url,
                                    coverUrl = anime.thumbnail_url,
                                    isAnime = true,
                                    rating = "",
                                    synopsis = anime.description.orEmpty(),
                                    format = "",
                                    genres = anime.getGenres().orEmpty(),
                                    available = true,
                                    sourceId = source.id,
                                    sourceKind = ref.kind,
                                    sourceLang = ref.lang,
                                    contentFormats = feedFormatsFor(ref, anime.getGenres().orEmpty()),
                                )
                            }
                        }
                    }.awaitAll().flatten()
            }
            val mangaRecent = async {
                sources.filter { it.kind != KIND_ANIME }.take(MAX_RECENT_SOURCES)
                    .map { ref ->
                        async {
                            val source = mangaSourceFor(ref.id) ?: return@async emptyList()
                            val page = runCatching {
                                withTimeout(SEARCH_TIMEOUT) { source.getLatestUpdates(1) }
                            }.getOrNull() ?: return@async emptyList()
                            page.mangas.take(RECENT_PER_SOURCE).map { manga ->
                                FeedItem(
                                    id = source.id * 31L + manga.url.hashCode().toLong(),
                                    title = manga.title,
                                    coverUrl = manga.thumbnail_url,
                                    isAnime = false,
                                    rating = "",
                                    synopsis = manga.description.orEmpty(),
                                    format = "",
                                    genres = manga.getGenres().orEmpty(),
                                    available = true,
                                    sourceId = source.id,
                                    sourceKind = ref.kind,
                                    sourceLang = ref.lang,
                                    contentFormats = feedFormatsFor(ref, manga.getGenres().orEmpty()),
                                )
                            }
                        }
                    }.awaitAll().flatten()
            }
            (animeRecent.await() + mangaRecent.await())
                .distinctBy { normalized(it.title) to it.isAnime }
        }
    }

    private suspend fun loadContinue(): List<ContinueItem> = withIOContext {
        // In the host the row is one mixed, recency-ordered timeline; keep enough entries there for
        // "load more". A standalone still shows only its single source and keeps the old small cap.
        val limit = if (isStandalone) 8 else MAX_HOST_CONTINUE_ENTRIES
        buildList {
            if (isAnimeScope) {
                getAnimeHistory.subscribe("")
                    .first()
                    .filter { !isStandalone || it.coverData.sourceId == sourceId }
                    .take(limit)
                    .forEach { history ->
                        add(
                            ContinueItem(
                                id = history.animeId,
                                episodeId = history.episodeId,
                                chapterId = null,
                                title = history.title,
                                subtitle = "Ep. ${history.episodeNumber}",
                                coverUrl = history.coverData.url,
                                isAnime = true,
                                isNovel = false,
                                seenAt = history.seenAt?.time ?: 0L,
                            ),
                        )
                    }
            }
            if (isMangaContent) {
                getMangaHistory.subscribe("")
                    .first()
                    .filter {
                        !isStandalone || (it.coverData.sourceId == sourceId && it.isNovel == isNovelScope)
                    }
                    .take(limit)
                    .forEach { history ->
                        add(
                            ContinueItem(
                                id = history.mangaId,
                                episodeId = null,
                                chapterId = history.chapterId,
                                title = history.title,
                                subtitle = "Cap. ${history.chapterNumber}",
                                coverUrl = history.coverData.url,
                                isAnime = false,
                                isNovel = history.isNovel,
                                seenAt = history.readAt?.time ?: 0L,
                            ),
                        )
                    }
            }
        }
    }

    // ---------------------------------------------------------------------------
    // Host (ExtYomi): AniList only suggests; the enabled extensions decide what exists.
    // ---------------------------------------------------------------------------

    private data class HostSource(
        val id: Long,
        val name: String,
        val kind: String,
        val lang: String = "",
    )

    private suspend fun refreshHost(continueList: List<ContinueItem>): Boolean {
        val generation = refreshGeneration
        // Source managers load extensions asynchronously. Refresh only once they are ready, and
        // give slow phones a couple of extra chances before assuming the user has no sources.
        val initStartedAt = System.currentTimeMillis()
        withTimeoutOrNull(SOURCE_INIT_TIMEOUT) {
            coroutineScope {
                launch { animeSourceManager.isInitialized.first { it } }
                launch { mangaSourceManager.isInitialized.first { it } }
            }
        }
        var sources = hostSources()
        var sourceAttempt = 0
        while (sources.isEmpty() && sourceAttempt < SOURCE_EMPTY_RETRIES) {
            sourceAttempt++
            logcat(LogPriority.ERROR) {
                "HomeDiag: no sources yet, retry $sourceAttempt/$SOURCE_EMPTY_RETRIES"
            }
            delay(SOURCE_EMPTY_RETRY_DELAY)
            sources = hostSources()
        }
        logcat(LogPriority.ERROR) {
            "HomeDiag: sources=${sources.size} (anime=${sources.count { it.kind == KIND_ANIME }}, " +
                "manga=${sources.count { it.kind == KIND_MANGA }}, " +
                "novel=${sources.count { it.kind == KIND_NOVEL }}) " +
                "after ${System.currentTimeMillis() - initStartedAt}ms"
        }
        lastHostSourceKeys = sources.map { it.formatKey() }.toSet()
        mutableState.update { it.copy(availableKinds = sources.map { source -> source.kind }.toSet()) }
        if (sources.isEmpty()) {
            logcat(LogPriority.ERROR) { "HomeDiag: no enabled sources; nothing to refresh" }
            return false
        }

        // Suggestions and Recent are independent of filters and strips: start them now and never
        // await them here. AniList can be slow or blocked and must not keep the feed empty.
        suggestionsJob?.cancel()
        suggestionsJob = screenModelScope.launchIO { loadHostSuggestions(generation) }
        recentJob?.cancel()
        recentJob = screenModelScope.launchIO {
            val recent = runCatching { loadGlobalRecent(sources) }.getOrDefault(emptyList())
            if (generation != refreshGeneration) return@launchIO
            mutableState.update { state ->
                if (recent.isEmpty() && state.recent.isNotEmpty()) state else state.copy(recent = recent)
            }
            logcat(LogPriority.ERROR) { "HomeDiag: recent loaded=${recent.size}" }
            if (hasCacheableContent(mutableState.value)) writeCache(mutableState.value)
        }

        val enabledPreference = uiPreferences.homeFeedEnabledCategories()
        val enabledPreferenceSet = enabledPreference.isSet()
        val savedEnabled = enabledPreference.get()
        val savedOrder = uiPreferences.homeFeedCategoryOrder().get()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val baseCategories = orderedHostCategories(
            savedOrder + DEFAULT_HOST_CATEGORIES + savedEnabled,
        )
        val initialActiveCategories = if (enabledPreferenceSet) {
            orderedEnabledHostCategories(savedOrder, savedEnabled)
        } else {
            orderedHostCategories(DEFAULT_HOST_CATEGORIES)
        }
        mutableState.update { state ->
            state.copy(
                availableCategories = baseCategories,
                activeCategories = initialActiveCategories,
                sectionPages = state.sectionPages + mapOf(
                    SECTION_TRENDING to FeedPagination(1, false),
                    SECTION_RECOMMENDED to FeedPagination(1, false),
                    SECTION_POPULAR to FeedPagination(1, false),
                ),
            )
        }
        yield()

        val usedItems = ConcurrentHashMap.newKeySet<String>()
        // Cheap source-level format hints (hook + source name) let movie/series extension rows
        // load early and tag their items without waiting for filter discovery.
        sources.forEach { ref ->
            sourceBaseFormats[ref.formatKey()] = HomeFeedFormatMetadata.detect(
                source = hostSourceObject(ref),
                genres = emptyList(),
                apiFormat = "",
            ) + HomeFeedFormatMetadata.detectName(ref.name)
        }

        // Fast first paint: one popular strip per kind from the top priority source. This never
        // waits for filter discovery, so anime, manga and novel content arrive together.
        val fastRows = loadFastHostRows(sources)
        if (generation != refreshGeneration) return false
        fastRows.forEach { row ->
            registerRowOrder(row.key, rowOrderCounter.getAndIncrement())
            row.items.forEach { usedItems += it.rowKey }
        }
        appendHostRows(fastRows)
        if (fastRows.isNotEmpty()) finishFirstPaint()
        yield()

        // Source strips are planned without touching the network: popular + latest per extension,
        // interleaved across kinds. Remaining strips wait for the scroll/background flow.
        val sourcePlan = buildSourceRowPlan(sources, fastRows, usedItems)
        val initialTasks = sourcePlan.take(INITIAL_ROW_BATCH)
        val pendingTasks = sourcePlan.drop(INITIAL_ROW_BATCH)
        sourcePlan.forEachIndexed { index, task ->
            registerRowOrder(
                task.key,
                if (index < INITIAL_ROW_BATCH) 100 + index else 3000 + index,
            )
        }
        pendingRowQueue.clear()
        pendingFormatSourceQueue.clear()
        pendingTasks.filter { it.formatPriority }.forEach { pendingFormatSourceQueue.add(it) }
        pendingTasks.filterNot { it.formatPriority }.forEach { pendingRowQueue.add(it) }
        logcat(LogPriority.ERROR) {
            "HomeDiag: source rows plan=${sourcePlan.size}, initial=${initialTasks.size}, " +
                "pending=${pendingTasks.size}, formatSources=${pendingFormatSourceQueue.size}"
        }

        // Saved/default active categories load immediately instead of waiting for the filter scan.
        val initialCategoryTasks = buildInitialHostCategoryTasks(sources, initialActiveCategories, usedItems)
        pendingInitialCategoryQueue.clear()
        pendingInitialCategoryQueue.addAll(initialCategoryTasks)
        initialCategoryTasks.forEachIndexed { index, task ->
            registerRowOrder(task.key, 200 + index)
        }
        mutableState.update { it.copy(hasPendingRows = hasPendingRows()) }
        autoLoadBatches.set(INITIAL_AUTO_LOAD_BATCHES)
        if (hasPendingRows()) loadMorePendingRows()

        // Filter discovery is slow on extensions whose getFilterList hits the network. Start it
        // right away off the critical path; discovered categories/format strips queue behind the
        // initial categories and begin loading on their own.
        filtersJob?.cancel()
        filtersJob = screenModelScope.launchIO {
            discoverHostCategoriesAndQueueRows(
                sources = sources,
                generation = generation,
                enabledPreferenceSet = enabledPreferenceSet,
                savedEnabled = savedEnabled,
                savedOrder = savedOrder,
                usedItems = usedItems,
            )
        }

        val initialLoaded = AtomicInteger()
        coroutineScope {
            val initialSemaphore = Semaphore(INITIAL_ROW_CONCURRENCY)
            initialTasks.forEach { task ->
                launch {
                    val row = initialSemaphore.withPermit {
                        runCatching {
                            withTimeoutOrNull(INITIAL_ROW_TIMEOUT) { task.execute() }
                        }.onFailure { error ->
                            logcat(LogPriority.ERROR, error) { "HomeDiag: skipped an initial Home row" }
                        }.getOrNull()
                    }
                    if (row != null && generation == refreshGeneration) {
                        appendHostRows(listOf(row))
                        initialLoaded.incrementAndGet()
                        finishFirstPaint()
                    }
                }
            }
        }
        if (generation != refreshGeneration) return false
        resetFeedToInitialRows(sources)
        mutableState.update { it.copy(hasPendingRows = hasPendingRows()) }
        logcat(LogPriority.ERROR) {
            "HomeDiag: initial rows loaded=${initialLoaded.get()}/${initialTasks.size}, " +
                "pending=${pendingQueueSize()}"
        }
        if (hasCacheableContent(mutableState.value)) {
            writeCache(mutableState.value)
            logcat(LogPriority.ERROR) { "HomeDiag: cache written after initial rows" }
        }
        yield()
        return true
    }

    private suspend fun loadHostSuggestions(generation: Int) {
        val startedAt = System.currentTimeMillis()
        // Fetch all six lists concurrently. Previously they were awaited one by one (up to 6x the
        // AniList timeout) before the hero/sections could be populated.
        val feeds = coroutineScope {
            listOf(
                async { safeFeed(true, "TRENDING_DESC") },
                async { safeFeed(false, "TRENDING_DESC") },
                async { safeFeed(true, "SCORE_DESC") },
                async { safeFeed(false, "SCORE_DESC") },
                async { safeFeed(true, "POPULARITY_DESC") },
                async { safeFeed(false, "POPULARITY_DESC") },
            ).awaitAll()
        }
        if (generation != refreshGeneration) return
        val trendingMedia = feeds[0] + feeds[1]
        val recommendedMedia = feeds[2] + feeds[3]
        val popularMedia = feeds[4] + feeds[5]
        // Show AniList cards directly. Exact source resolution happens lazily on click; validating
        // every title against every extension here took minutes and left the feed empty.
        val trending = trendingMedia.map(::toGlobalFeedItem)
            .distinctBy { normalized(it.title) to it.isAnime }
        val recommended = recommendedMedia.map(::toGlobalFeedItem)
            .distinctBy { normalized(it.title) to it.isAnime }
        val popular = popularMedia.map(::toGlobalFeedItem)
            .distinctBy { normalized(it.title) to it.isAnime }
        logcat(LogPriority.ERROR) {
            "HomeDiag: suggestions loaded trending=${trending.size}, recommended=${recommended.size}, " +
                "popular=${popular.size} in ${System.currentTimeMillis() - startedAt}ms"
        }
        // A failed or blocked AniList request must not wipe the feed already on screen. Keep the
        // previous rows and derive a hero from the loaded strips when there is nothing else.
        mutableState.update { state ->
            val finalTrending = trending.ifEmpty { recommended }.ifEmpty { popular }
                .ifEmpty { state.trending }
                .ifEmpty { state.feedRows.flatMap { it.items }.distinctBy { heroKey(it) }.take(6) }
            state.copy(
                trending = finalTrending,
                recommended = recommended.ifEmpty { state.recommended },
                popular = popular.ifEmpty { state.popular },
                sectionPages = state.sectionPages + mapOf(
                    SECTION_TRENDING to FeedPagination(1, trendingMedia.isNotEmpty()),
                    SECTION_RECOMMENDED to FeedPagination(1, recommendedMedia.isNotEmpty()),
                    SECTION_POPULAR to FeedPagination(1, popularMedia.isNotEmpty()),
                ),
            )
        }
        if (hasCacheableContent(mutableState.value)) {
            writeCache(mutableState.value)
            logcat(LogPriority.ERROR) { "HomeDiag: cache written after suggestions" }
        }
    }

    private fun appendHostRows(rows: List<FeedRow>) {
        if (rows.isEmpty()) return
        rows.forEach { sessionRowKeys += it.key }
        mutableState.update { state ->
            val existingKeys = state.feedRows.map { it.key }.toSet()
            // Replace cached rows in place so a fresh page updates what is already on screen
            // instead of duplicating it or waiting for the whole feed.
            val replaced = state.feedRows.map { row ->
                rows.firstOrNull { it.key == row.key } ?: row
            }
            val added = rows.filterNot { it.key in existingKeys }
            val merged = (replaced + added).sortedBy { rowOrder[it.key] ?: Int.MAX_VALUE }
            // Keep the hero alive from the first loaded row; suggestions replace this when AniList
            // responds, and a later refresh is not needed just to show "Destacados".
            val heroFallback = if (state.trending.isEmpty()) {
                merged.firstOrNull()?.items?.take(6).orEmpty()
            } else {
                state.trending
            }
            state.copy(
                feedRows = merged,
                trending = heroFallback,
                sectionPages = state.sectionPages +
                    rows.associate { it.key to FeedPagination(1, it.items.isNotEmpty() || it.hasNextPage) },
            )
        }
    }

    /**
     * First content is already on screen: stop the pull-to-refresh spinner while the remaining
     * rows keep loading. The refresh job and the cache write are unaffected.
     */
    private fun finishFirstPaint() {
        mutableState.update { state ->
            if (state.isRefreshing) state.copy(isRefreshing = false) else state
        }
    }

    /** Persist once real strips/sections are available; never cache an empty source-less screen. */
    private fun hasCacheableContent(state: State): Boolean =
        state.categorySections.isNotEmpty() ||
            state.feedRows.any { it.items.isNotEmpty() } ||
            state.trending.isNotEmpty() ||
            state.recommended.isNotEmpty() ||
            state.popular.isNotEmpty() ||
            state.recent.isNotEmpty()

    /**
     * Once the initial strips are ready, drop stale cached rows. Rows loaded during this refresh
     * (categories, formats, initial/source strips) stay, including rows that arrived while the
     * initial source tasks were still running.
     */
    private fun resetFeedToInitialRows(sources: List<HostSource>) {
        val allowed = sources.map { it.kind to it.id }.toSet()
        mutableState.update { state ->
            val reset = state.feedRows.filter { row ->
                val cachedSourceRow =
                    (row.key.startsWith("source:") || row.key.startsWith("latest:")) &&
                        row.sourceId != null &&
                        (row.kind to row.sourceId) in allowed
                row.key in sessionRowKeys || cachedSourceRow
            }
            if (reset == state.feedRows) return@update state
            logcat(LogPriority.ERROR) {
                "HomeDiag: feed reset to ${reset.size} fresh/cached rows"
            }
            state.copy(feedRows = reset)
        }
    }

    /**
     * Called by the vertical feed footer. It advances the first section that still has a page,
     * so the user only has to keep scrolling instead of pressing "load more" on each row.
     */
    fun loadNextPage() {
        if (!isStandalone) {
            // Scroll flow: pending category/extension rows come before paginating a row that is
            // already on screen. Each call consumes one small batch.
            if (hasPendingRows()) {
                loadMorePendingRows()
                return
            }
            val state = mutableState.value
            val continuePending = state.continueList.size > state.continueVisibleCount
            if (continuePending) {
                loadMoreContinue()
                return
            }
            val keys = listOf(
                SECTION_TRENDING,
                SECTION_RECOMMENDED,
                SECTION_POPULAR,
            ) + state.feedRows.map { it.key }
            val key = keys.firstOrNull { sectionKey ->
                val page = state.sectionPages[sectionKey] ?: return@firstOrNull false
                page.hasNextPage && !page.isLoadingMore
            } ?: return
            loadMoreGlobalSection(key)
            return
        }
        loadMoreContinue()
    }

    /** Loads the next small batch of queued Home rows (categories, formats, extensions). */
    private fun loadMorePendingRows() {
        synchronized(pendingRowsGuard) {
            if (!hasPendingRows() || !pendingRowsLoading.compareAndSet(false, true)) return
            mutableState.update { it.copy(isLoadingMoreRows = true, hasPendingRows = true) }
        }
        val generation = refreshGeneration
        pendingRowsJob = screenModelScope.launchIO {
            var loaded = 0
            try {
                val batch = buildList {
                    repeat(PENDING_ROWS_PER_BATCH) {
                        pollPendingTask()?.let(::add)
                    }
                }
                if (batch.isEmpty()) return@launchIO
                coroutineScope {
                    batch.forEach { pending ->
                        launch {
                            inFlightRowKeys += pending.key
                            try {
                                var failed = false
                                val row = try {
                                    withTimeout(PENDING_ROW_TIMEOUT) { pending.execute() }
                                } catch (e: TimeoutCancellationException) {
                                    failed = true
                                    logcat(LogPriority.WARN, e) {
                                        "HomeDiag: timed out a pending Home row ${pending.key}"
                                    }
                                    null
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    failed = true
                                    logcat(LogPriority.ERROR, e) {
                                        "HomeDiag: skipped a pending Home row ${pending.key}"
                                    }
                                    null
                                }
                                if (failed && !pending.retried && generation == refreshGeneration) {
                                    // Keep a transient failure queued once so scrolling can recover it
                                    // without a manual Refresh, in its original priority lane.
                                    val retry = pending.copy(retried = true)
                                    when {
                                        pending.key.startsWith("format:") ->
                                            pendingFormatTaskQueue.add(retry)
                                        pending.formatPriority ->
                                            pendingFormatSourceQueue.add(retry)
                                        pending.key.startsWith("genre:") ->
                                            pendingCategoryQueue.add(retry)
                                        else ->
                                            pendingRowQueue.add(retry)
                                    }
                                    mutableState.update { it.copy(hasPendingRows = true) }
                                }
                                if (row != null && generation == refreshGeneration) {
                                    appendHostRows(listOf(row))
                                    loaded++
                                }
                            } finally {
                                inFlightRowKeys -= pending.key
                            }
                        }
                    }
                }
                if (generation == refreshGeneration) {
                    logcat(LogPriority.ERROR) {
                        "HomeDiag: pending batch loaded=$loaded, remaining=${pendingQueueSize()}"
                    }
                    if (!hasPendingRows() && hasCacheableContent(mutableState.value)) {
                        writeCache(mutableState.value)
                        logcat(LogPriority.ERROR) { "HomeDiag: cache written after the queue emptied" }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "HomeDiag: pending rows batch failed" }
            } finally {
                if (generation == refreshGeneration) {
                    synchronized(pendingRowsGuard) {
                        val remaining = hasPendingRows()
                        pendingRowsLoading.set(false)
                        mutableState.update {
                            it.copy(
                                hasPendingRows = remaining,
                                isLoadingMoreRows = false,
                            )
                        }
                    }
                    // Another batch may already have been started by discovery in this tiny gap.
                    val shouldContinue = synchronized(pendingRowsGuard) {
                        !pendingRowsLoading.get() && hasPendingRows()
                    }
                    if (shouldContinue) {
                        // Empty/timed-out batches must not strand the scroll sentinel. Categories and
                        // movie/series rows drain eagerly; remaining rows get a small background budget.
                        val eagerRemaining = hasEagerPendingRows()
                        val autoBudget = autoLoadBatches.get()
                        val autoContinue = !eagerRemaining && autoBudget > 0
                        if (autoContinue) autoLoadBatches.decrementAndGet()
                        if (loaded == 0 || eagerRemaining || autoContinue) {
                            pendingRowsAutoJob = screenModelScope.launchIO {
                                delay(if (loaded == 0) 200L else 40L)
                                if (generation == refreshGeneration) loadMorePendingRows()
                            }
                        }
                    }
                }
            }
        }
    }

    /** Installed, enabled sources in the user's own priority order, independent of migration/player. */
    private fun hostSources(): List<HostSource> {
        if (isStandalone) return emptyList()
        // The Home follows the same language filter as Browse/Extensions: a disabled language is
        // not a Home source, even if its extension is installed.
        val enabledLanguages = sourcePreferences.enabledLanguages().get()
        val anime = animeSourceManager.getCatalogueSources()
            .filter { it.lang in enabledLanguages }
            .filterNot { DownloadedSourceIds.isDownloadedAnimeSource(it.id) }
            .map { HostSource(it.id, it.name, KIND_ANIME, it.lang) }
        val mangaSources = mangaSourceManager.getCatalogueSources()
            .filter { it.lang in enabledLanguages }
            .filterNot { DownloadedSourceIds.isDownloadedMangaSource(it.id) }
        val manga = mangaSources.filterNot { NovelSourceCompat.isNovelSource(it) }
            .map { HostSource(it.id, it.name, KIND_MANGA, it.lang) }
        val novel = mangaSources.filter { NovelSourceCompat.isNovelSource(it) }
            .map { HostSource(it.id, it.name, KIND_NOVEL, it.lang) }

        return HOST_KINDS.flatMap { kind ->
            val refs = when (kind) {
                KIND_ANIME -> anime
                KIND_MANGA -> manga
                else -> novel
            }
            val order = uiPreferences.homeFeedSourceOrder(kind).get()
                .split(',')
                .mapNotNull { it.trim().toLongOrNull() }
            val disabled = uiPreferences.homeFeedDisabledSources(kind).get()
            refs.filterNot { it.id.toString() in disabled }
                .sortedBy { ref ->
                    val index = order.indexOf(ref.id)
                    if (index < 0) order.size + refs.indexOf(ref) else index
                }
        }.also { sources ->
            logcat(LogPriority.ERROR) {
                "HomeDiag: host sources=${sources.size} (langs=${sourcePreferences.enabledLanguages().get()}) " +
                    sources.take(16).joinToString { "${it.kind}:${it.name}" }
            }
        }
    }

    private fun animeSourceFor(id: Long) = animeSourceManager.get(id) as? AnimeCatalogueSource

    private fun mangaSourceFor(id: Long) = mangaSourceManager.get(id) as? CatalogueSource

    private fun HostSource.formatKey(): Pair<String, Long> = kind to id

    private fun hostSourceKeys(): Set<Pair<String, Long>> =
        hostSources().map { it.formatKey() }.toSet()

    private fun hostSourceObject(ref: HostSource): Any? = if (ref.kind == KIND_ANIME) {
        animeSourceFor(ref.id)
    } else {
        mangaSourceFor(ref.id)
    }

    private fun baseFormatsFor(ref: HostSource): Set<ContentFormat> =
        sourceBaseFormats[ref.formatKey()] ?: (
            HomeFeedFormatMetadata.detect(hostSourceObject(ref), emptyList(), "") +
                HomeFeedFormatMetadata.detectName(ref.name)
            ).also { sourceBaseFormats[ref.formatKey()] = it }

    private fun feedFormatsFor(
        ref: HostSource,
        genres: List<String>,
        forcedFormat: ContentFormat? = null,
    ): Set<ContentFormat> = if (forcedFormat != null) {
        // A forced format filter decides the strip; base-name hints must not leak items into the
        // other format tab (e.g. a movie-named source with a Series filter).
        setOf(forcedFormat) + HomeFeedFormatMetadata.detect(null, genres, "").filterNot {
            it == ContentFormat.MOVIE || it == ContentFormat.SERIES
        }
    } else {
        baseFormatsFor(ref) + HomeFeedFormatMetadata.detect(null, genres, "")
    }

    /**
     * Builds the first category strips straight from the active categories saved in feed settings.
     * They do not wait for filter discovery, so Home always shows categories even when an extension
     * filter endpoint is slow or fails.
     */
    private fun buildInitialHostCategoryTasks(
        sources: List<HostSource>,
        categories: List<String>,
        usedItems: MutableSet<String>,
    ): List<PendingRowTask> {
        val tasks = mutableListOf<PendingRowTask>()
        val usableCategories = categories.filter { formatForCategory(it) == null }
        val categoryLimit = minOf(usableCategories.size, INITIAL_CATEGORY_ROWS_PER_KIND)
        for (index in 0 until categoryLimit) {
            val category = usableCategories[index]
            val canonical = canonicalCategory(category)
            for (kind in HOST_KINDS) {
                val candidates = sources.filter { it.kind == kind }
                if (candidates.isEmpty()) continue
                val key = "genre:$kind:$canonical"
                if (key in sessionRowKeys || isRowQueuedOrLoading(key) || !plannedCategoryKeys.add(key)) {
                    continue
                }
                val start = index % candidates.size
                tasks += PendingRowTask(key) {
                    val limit = mutableState.value.itemsPerSection
                    val attempts = minOf(candidates.size, INITIAL_CATEGORY_SOURCE_ATTEMPTS)
                    var built: FeedRow? = null
                    for (offset in 0 until attempts) {
                        val ref = candidates[(start + offset) % candidates.size]
                        val page = try {
                            withTimeoutOrNull(INITIAL_CATEGORY_ATTEMPT_TIMEOUT) {
                                fetchCategoryPage(ref, category, 1)
                            }
                        } catch (e: TimeoutCancellationException) {
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            null
                        }
                        if (page == null) continue
                        val items = claimRowItems(page.first, usedItems, limit)
                        if (items.isNotEmpty()) {
                            built = FeedRow(
                                key = key,
                                kind = kind,
                                category = category,
                                sourceId = ref.id,
                                sourceLang = ref.lang,
                                items = items,
                                hasNextPage = page.second || items.size >= limit,
                            )
                            break
                        }
                    }
                    built
                }
            }
        }
        return tasks
    }

    private fun filterInfoFor(ref: HostSource): SourceFilterInfo = if (ref.kind == KIND_ANIME) {
        animeSourceFor(ref.id)?.let(::animeFilterInfo) ?: SourceFilterInfo(emptyList(), emptyMap())
    } else {
        mangaSourceFor(ref.id)?.let(::mangaFilterInfo) ?: SourceFilterInfo(emptyList(), emptyMap())
    }

    /**
     * Every AniList card is checked by title against the enabled sources of its own kind. An empty
     * source list means "no filter configured yet", so suggestions are shown as before instead of
     * leaving an empty Home.
     */
    private suspend fun validateSuggestions(
        media: List<HomeFeedMedia>,
        sources: List<HostSource>,
    ): List<FeedItem> {
        val unique = media.distinctBy { normalized(it.title) to it.isAnime }
            .take(MAX_SUGGESTIONS_TO_VALIDATE)
        if (unique.isEmpty()) return emptyList()
        if (sources.isEmpty()) return unique.map(::toGlobalFeedItem)

        val semaphore = Semaphore(4)
        return coroutineScope {
            unique.map { suggestion ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            withTimeout(VALIDATION_TIMEOUT) {
                                var resolved: ResolvedFeedEntry? = null
                                for (ref in sources) {
                                    if ((ref.kind == KIND_ANIME) != suggestion.isAnime) continue
                                    // A broken source only removes itself from this check.
                                    resolved = findLocalEntry(ref, suggestion.title, suggestion.isAnime)
                                    if (resolved != null) break
                                }
                                toGlobalFeedItem(suggestion).copy(
                                    available = resolved != null,
                                    localId = resolved?.id,
                                    sourceId = resolved?.sourceId,
                                    sourceKind = resolved?.kind,
                                    sourceCoverUrl = resolved?.coverUrl,
                                    sourceBannerUrl = resolved?.bannerUrl,
                                    contentFormats = HomeFeedFormatMetadata.detect(
                                        source = null,
                                        genres = suggestion.genres,
                                        apiFormat = suggestion.format,
                                    ),
                                    episodeCount = suggestion.episodeCount,
                                    airingAt = suggestion.airingAt,
                                )
                            }
                        }.onFailure { error ->
                            logcat(LogPriority.WARN, error) {
                                "Skipped suggestion ${suggestion.title} after a source error"
                            }
                        }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull().filter { it.available != false }
        }
    }

    /** A suggestion resolved to a real entry of an enabled source. */
    data class ResolvedFeedEntry(
        val id: Long,
        val isAnime: Boolean,
        val sourceId: Long? = null,
        val kind: String? = null,
        /** Cover returned by the extension (usually TMDB-hosted), used on phones first. */
        val coverUrl: String? = null,
        /** Wide backdrop returned by the extension (usually the TMDB banner). */
        val bannerUrl: String? = null,
    )

    /** A resolved, playable preview for one hero card (already ordered by server priority). */
    @Immutable
    data class HeroPreview(
        val key: String,
        val animeId: Long,
        val episodeId: Long,
        val episodeNumber: Double,
        val episodeLabel: String,
        val animeTitle: String = "",
        val videoUrl: String,
        val httpHeaders: String?,
        val mpvArgs: List<Pair<String, String>>,
        /** External audio tracks some hosters ship separately from the video. */
        val audioTracks: List<Track> = emptyList(),
        val startSeconds: Long,
        /** Same hoster list the player will use, so long-press opens it without loading again. */
        val hosters: List<Hoster> = emptyList(),
        val hosterIndex: Int = -1,
        val videoIndex: Int = -1,
    )

    /**
     * Finds the entry behind a title in [ref] and stores it locally so its details screen can open.
     * Used both for AniList suggestions and for cards restored from the cache without a local id.
     */
    private suspend fun findLocalEntry(
        ref: HostSource,
        title: String,
        anime: Boolean,
    ): ResolvedFeedEntry? = withIOContext {
        val target = normalized(title)
        runCatching {
            withTimeout(SOURCE_SEARCH_TIMEOUT) {
                if (anime) {
                    val source = animeSourceFor(ref.id) ?: return@withTimeout null
                    val match = source.getSearchAnime(1, title, source.safeFilterList()).animes
                        .firstOrNull { normalized(it.title) == target } ?: return@withTimeout null
                    val local = networkToLocalAnime.await(match.toDomainAnime(ref.id))
                    ResolvedFeedEntry(
                        local.id,
                        true,
                        ref.id,
                        ref.kind,
                        match.thumbnail_url?.ifBlank { null },
                        match.background_url?.ifBlank { null },
                    )
                } else {
                    val source = mangaSourceFor(ref.id) ?: return@withTimeout null
                    val match = source.getSearchManga(1, title, source.safeFilterList()).mangas
                        .firstOrNull { normalized(it.title) == target } ?: return@withTimeout null
                    val local = networkToLocalManga.await(match.toDomainManga(ref.id))
                    ResolvedFeedEntry(
                        local.id,
                        false,
                        ref.id,
                        ref.kind,
                        match.thumbnail_url?.ifBlank { null },
                    )
                }
            }
        }.onFailure { error ->
            logcat(LogPriority.WARN, error) { "Source ${ref.name} failed while resolving $title" }
        }.getOrNull()
    }

    /** Resolves a card/suggestion to a real entry, following the Home source priority order. */
    suspend fun resolveFeedEntry(item: FeedItem): ResolvedFeedEntry? {
        val isAnimeEntry = item.isAnime || item.sourceKind == KIND_ANIME
        item.localId?.let { id ->
            // A cached id is only trustworthy while it still points at the same title. Older
            // builds could store a wrong entry after a loose title match; re-resolve in that case.
            val valid = if (isAnimeEntry) {
                val anime = getAnime.await(id)
                anime != null && normalized(anime.title) == normalized(item.title)
            } else {
                true
            }
            if (valid) {
                return ResolvedFeedEntry(id, isAnimeEntry, item.sourceId, item.sourceKind)
            }
            logcat(LogPriority.WARN) {
                "Home card ${item.title} pointed to another entry ($id); resolving again"
            }
        }
        val kind = item.sourceKind ?: if (item.isAnime) KIND_ANIME else KIND_MANGA
        val ordered = hostSources().filter { it.kind == kind }
            .let { list ->
                item.sourceId?.let { id -> list.sortedBy { if (it.id == id) 0 else 1 } } ?: list
            }
        for (ref in ordered) {
            findLocalEntry(ref, item.title, kind == KIND_ANIME)?.let { return it }
        }
        return null
    }

    private data class HeroPlaybackTarget(
        val animeId: Long,
        val episodeId: Long,
        val startSeconds: Long,
        val sourceId: Long? = null,
    )

    private suspend fun sortedEpisodes(animeId: Long): List<Episode> =
        getEpisodesByAnimeId.await(animeId).sortedWith(
            compareBy<Episode> { if (it.episodeNumber >= 0) it.episodeNumber else Double.MAX_VALUE }
                .thenBy { it.sourceOrder },
        )

    private fun nextEpisode(episodes: List<Episode>, current: Episode): Episode? =
        episodes.getOrNull(episodes.indexOf(current) + 1)

    /**
     * Resume the episode the user was watching, advance to the next one when it is finished and
     * refresh an ongoing anime so a newly aired episode can be picked.
     */
    private suspend fun resolveEpisodeTarget(anime: Anime): HeroPlaybackTarget? {
        var episodes = sortedEpisodes(anime.id)
        val history = runCatching { getAnimeHistory.await(anime.id) }
            .getOrDefault(emptyList())
            .maxByOrNull { it.seenAt?.time ?: 0L }
        val ongoing = anime.status.toInt() == SAnime.ONGOING || anime.nextEpisodeToAir > 0

        fun lastEpisode() = history?.episodeId?.let { id -> episodes.firstOrNull { it.id == id } }
        val interrupted = lastEpisode()?.takeIf { !it.seen }
        if (interrupted != null) {
            return HeroPlaybackTarget(
                animeId = anime.id,
                episodeId = interrupted.id,
                startSeconds = (interrupted.lastSecondSeen / 1_000L).coerceAtLeast(0),
                sourceId = anime.source,
            )
        }

        val last = lastEpisode()
        val now = System.currentTimeMillis()
        val shouldRefresh = episodes.isEmpty() ||
            (
                ongoing &&
                    now - (episodeRefreshAt[anime.id] ?: 0L) > EPISODE_REFRESH_COOLDOWN_MS &&
                    (last == null || last.seen || nextEpisode(episodes, last) == null)
                )
        if (shouldRefresh) {
            episodeRefreshAt[anime.id] = now
            val source = animeSourceManager.get(anime.source)
            if (source is AnimeHttpSource) {
                runCatching {
                    withTimeout(PREVIEW_EPISODE_TIMEOUT) {
                        syncEpisodesWithSource.await(
                            source.getEpisodeList(anime.toSAnime()),
                            anime,
                            source,
                            manualFetch = true,
                        )
                    }
                }.onFailure {
                    logcat(LogPriority.WARN, it) { "Could not refresh episodes for ${anime.title}" }
                }
                episodes = sortedEpisodes(anime.id)
            }
        }
        if (episodes.isEmpty()) return null

        val choice = chooseHeroEpisode(episodes, history?.episodeId, ongoing) ?: return null
        return HeroPlaybackTarget(
            animeId = anime.id,
            episodeId = choice.episodeId,
            startSeconds = choice.startSeconds,
            sourceId = anime.source,
        )
    }

    /**
     * Resolve the best active source for the card before trying hosters. The cached entry is only
     * trusted while its source is still enabled; otherwise the same title is looked up in the
     * active sources, with the most recently watched library variant first.
     */
    private suspend fun resolvePrimaryHeroTarget(item: FeedItem): HeroPlaybackTarget? {
        if (!item.isAnime && item.sourceKind != KIND_ANIME) return null
        val active = hostSources().filter { it.kind == KIND_ANIME }
        if (active.isEmpty()) return null
        val primary = resolveFeedEntry(item)?.takeIf { it.isAnime }
        val primaryAnime = primary?.let { getAnime.await(it.id) }
        val candidates = mutableListOf<Long>()
        if (primaryAnime != null && active.any { it.id == primaryAnime.source }) {
            candidates += primaryAnime.id
        }
        runCatching { getLibraryAnime.await() }.getOrDefault(emptyList())
            .filter {
                it.hasStarted &&
                    normalized(it.anime.title) == normalized(item.title) &&
                    active.any { ref -> ref.id == it.anime.source }
            }
            .sortedByDescending { it.lastSeen }
            .forEach { if (it.id !in candidates) candidates += it.id }
        if (candidates.isEmpty()) return null

        val mostRecentHistory = candidates.mapNotNull { id ->
            runCatching { getAnimeHistory.await(id).maxByOrNull { it.seenAt?.time ?: 0L } }
                .getOrNull()
                ?.let { id to (it.seenAt?.time ?: 0L) }
        }.maxByOrNull { it.second }?.first
        val chosen = mostRecentHistory ?: candidates.first()
        val anime = getAnime.await(chosen) ?: return null
        return resolveEpisodeTarget(anime)
    }

    suspend fun resolvePlayableEpisode(item: FeedItem): Pair<Long, Long>? = withIOContext {
        resolvePrimaryHeroTarget(item)?.let { return@withIOContext it.animeId to it.episodeId }
        // Last resort for a source that has no usable history: find the same exact title in the
        // remaining active anime extensions.
        for (ref in hostSources().filter { it.kind == KIND_ANIME }.take(MAX_HERO_SOURCES)) {
            val entry = runCatching {
                withTimeout(SOURCE_SEARCH_TIMEOUT) { findLocalEntry(ref, item.title, true) }
            }.getOrNull() ?: continue
            val anime = getAnime.await(entry.id) ?: continue
            val target = resolveEpisodeTarget(anime) ?: continue
            return@withIOContext target.animeId to target.episodeId
        }
        null
    }

    /** Stable identity of a card, used to match the resolved preview with the pager page. */
    fun heroPreviewKey(item: FeedItem): String = heroKey(item)

    /** Active source ids that advertise [category], used to avoid offering unrelated extensions. */
    fun supportedSourceIds(category: String): Set<Long> = categorySupport[canonicalCategory(category)].orEmpty()

    /**
     * Searches the Home catalogue, not the global search screen: the active feed sources are queried
     * in parallel and the cards keep the same identity/quality as the feed rows.
     */
    suspend fun searchCatalogue(query: String, kind: String): List<FeedItem> = withIOContext {
        val q = query.trim()
        if (q.isBlank()) return@withIOContext emptyList()
        if (isStandalone) {
            return@withIOContext if (kind == KIND_ANIME) {
                searchAnimePage(AnimeFilterList(), q).first
            } else {
                searchMangaPage(FilterList(), q).first
            }
        }
        val refs = hostSources().filter { it.kind == kind }.take(MAX_SEARCH_SOURCES)
        if (refs.isEmpty()) return@withIOContext emptyList()
        val semaphore = Semaphore(4)
        val results = coroutineScope {
            refs.map { ref ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            withTimeout(SEARCH_TIMEOUT) { searchHostSource(ref, q) }
                        }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll().flatten()
        }
        results.distinctBy { "${it.sourceId ?: 0L}:${it.id}:${it.title}" }.take(MAX_SEARCH_RESULTS)
    }

    /** Content for a genre tile, using the same extension filters as the feed category rows. */
    suspend fun loadGenreFeed(genre: String): List<FeedItem> = withIOContext {
        if (isStandalone) {
            return@withIOContext if (isAnimeScope) {
                searchAnimeWith(genre).first
            } else {
                searchMangaWith(genre).first
            }
        }
        val supported = supportedSourceIds(genre)
        val refs = hostSources()
            .filter { supported.isEmpty() || it.id in supported }
            .take(MAX_GENRE_SOURCES)
        if (refs.isEmpty()) return@withIOContext emptyList()
        val semaphore = Semaphore(4)
        val results = coroutineScope {
            refs.map { ref ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            withTimeout(PAGE_TIMEOUT) { fetchCategoryPage(ref, genre, 1).first }
                        }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll().flatten()
        }
        results.distinctBy { "${it.sourceId ?: 0L}:${it.id}:${it.title}" }.take(MAX_GENRE_RESULTS)
    }

    private suspend fun searchHostSource(ref: HostSource, query: String): List<FeedItem> = withIOContext {
        if (ref.kind == KIND_ANIME) {
            val source = animeSourceFor(ref.id) ?: return@withIOContext emptyList()
            val result = source.getSearchAnime(1, query, source.safeFilterList())
            result.animes.mapNotNull { anime ->
                runCatching {
                    val local = networkToLocalAnime.await(anime.toDomainAnime(ref.id))
                    anime.toSourceFeedItem(local.id, ref.id, KIND_ANIME, ref.lang).copy(
                        contentFormats = feedFormatsFor(ref, anime.getGenres().orEmpty()),
                    )
                }.getOrNull()
            }
        } else {
            val source = mangaSourceFor(ref.id) ?: return@withIOContext emptyList()
            val result = source.getSearchManga(1, query, source.safeFilterList())
            result.mangas.mapNotNull { manga ->
                runCatching {
                    val local = networkToLocalManga.await(manga.toDomainManga(ref.id))
                    manga.toSourceFeedItem(local.id, ref.id, ref.kind, ref.lang).copy(
                        contentFormats = feedFormatsFor(ref, manga.getGenres().orEmpty()),
                    )
                }.getOrNull()
            }
        }
    }

    /**
     * Starts resolving the muted preview of [item]'s episode. The caller decides whether previews
     * are allowed right now (setting, mobile data, player in foreground or PiP).
     */
    fun prepareHeroPreview(item: FeedItem, allowed: Boolean) {
        val key = heroPreviewKey(item)
        logcat(LogPriority.ERROR) {
            "HomeDiag hero: request '${item.title}' allowed=$allowed key=$key " +
                "(anime=${item.isAnime}, sourceKind=${item.sourceKind})"
        }
        val current = mutableState.value
        if (!allowed) {
            if (current.heroPreviewKey != null) stopHeroPreview()
            return
        }
        if (!item.isAnime && item.sourceKind != KIND_ANIME) {
            stopHeroPreview()
            return
        }
        if (current.heroPreviewKey == key &&
            (current.heroPreview != null || current.heroPreviewLoading)
        ) {
            logcat(LogPriority.DEBUG) { "Hero preview: '$key' already requested" }
            return
        }
        logcat(LogPriority.INFO) { "Hero preview: request '${item.title}' ($key)" }
        heroPreviewJob?.cancel()
        mutableState.update {
            it.copy(heroPreviewKey = key, heroPreview = null, heroPreviewLoading = true)
        }
        heroPreviewJob = screenModelScope.launchIO {
            val preview = runCatching { buildHeroPreview(item, key) }
                .onFailure {
                    logcat(LogPriority.ERROR, it) {
                        "HomeDiag hero: build failed for '${item.title}' (key=$key)"
                    }
                }
                .getOrNull()
            if (preview == null) {
                logcat(LogPriority.ERROR) {
                    "HomeDiag hero: no playable video for '${item.title}'"
                }
            }
            mutableState.update { state ->
                if (state.heroPreviewKey != key) {
                    state
                } else {
                    state.copy(heroPreview = preview, heroPreviewLoading = false)
                }
            }
        }
    }

    /** Stops the preview job and forgets the resolved video; the hero falls back to its cover. */
    fun stopHeroPreview() {
        heroPreviewJob?.cancel()
        mutableState.update {
            it.copy(heroPreview = null, heroPreviewKey = null, heroPreviewLoading = false)
        }
    }

    /** Called when the inline player stalls; retries with the next source/hoster candidate. */
    fun retryHeroPreview(item: FeedItem, allowed: Boolean) {
        val key = heroPreviewKey(item)
        val attempt = heroRetryAttempts[key] ?: 0
        if (attempt >= MAX_HERO_RETRIES) {
            logcat(LogPriority.WARN) { "Hero preview: retries exhausted for ${item.title}" }
            stopHeroPreview()
            return
        }
        heroRetryAttempts[key] = attempt + 1
        val failed = mutableState.value.heroPreview?.takeIf { it.key == key }
        stopHeroPreview()
        screenModelScope.launchIO {
            if (failed != null) {
                val anime = getAnime.await(failed.animeId)
                val episode = getEpisode.await(failed.episodeId)
                if (anime != null && episode != null) {
                    HosterCache.shared().invalidateEpisode(anime.source, episode.url)
                }
            }
            prepareHeroPreview(item, allowed)
        }
    }

    private suspend fun buildHeroPreview(item: FeedItem, key: String): HeroPreview? {
        val attempt = (heroRetryAttempts[key] ?: 0).coerceAtMost(MAX_HERO_RETRIES)
        val primary = if (attempt == 0) resolvePrimaryHeroTarget(item) else null
        primary?.let { target ->
            runCatching { getEpisode.await(target.episodeId) }.getOrNull()?.let { episode ->
                heroEpisodeNumbers[key] = episode.episodeNumber
            }
        }
        val preferredEpisodeNumber = heroEpisodeNumbers[key]
        logcat(LogPriority.ERROR) {
            "HomeDiag hero: build '${item.title}' attempt=$attempt primary=$primary " +
                "episodeNumber=$preferredEpisodeNumber"
        }
        if (primary != null) {
            val anime = getAnime.await(primary.animeId)
            if (anime != null) {
                previewForTarget(item, primary, anime, key, attempt)?.let { return it }
            }
        }

        if (!playerPreferences.autoSourceFallback().get()) {
            logcat(LogPriority.ERROR) {
                "HomeDiag hero: source fallback disabled in player settings"
            }
            return null
        }

        val active = hostSources()
            .filter { it.kind == KIND_ANIME && it.id != primary?.sourceId }
            .take(MAX_HERO_SOURCES)
        logcat(LogPriority.ERROR) {
            "HomeDiag hero: fallback sources=${active.joinToString { it.name }}"
        }
        if (active.isEmpty()) return null
        val start = if (attempt == 0) 0 else (attempt + 1) % active.size
        for (offset in active.indices) {
            val ref = active[(start + offset) % active.size]
            val entry = runCatching {
                withTimeout(SOURCE_SEARCH_TIMEOUT) { findLocalEntry(ref, item.title, true) }
            }.getOrNull() ?: continue
            if (entry.id == primary?.animeId) continue
            val anime = getAnime.await(entry.id) ?: continue
            // Keep the episode the user was on: an alternate source must not jump to episode 1.
            val sameEpisode = preferredEpisodeNumber?.let { number ->
                sortedEpisodes(anime.id).firstOrNull { it.episodeNumber == number }
            }
            val target = if (sameEpisode != null) {
                HeroPlaybackTarget(
                    animeId = anime.id,
                    episodeId = sameEpisode.id,
                    startSeconds = if (sameEpisode.seen) {
                        0
                    } else {
                        (sameEpisode.lastSecondSeen / 1_000L).coerceAtLeast(0)
                    },
                    sourceId = anime.source,
                )
            } else {
                resolveEpisodeTarget(anime)
            } ?: continue
            logcat(LogPriority.ERROR) {
                "HomeDiag hero: fallback '${anime.title}' -> episode=${target.episodeId} " +
                    "(number=$preferredEpisodeNumber)"
            }
            previewForTarget(item, target, anime, key, attempt)?.let { return it }
        }
        return null
    }

    private suspend fun previewForTarget(
        item: FeedItem,
        target: HeroPlaybackTarget,
        anime: Anime,
        key: String,
        attempt: Int,
    ): HeroPreview? {
        val episode = getEpisode.await(target.episodeId) ?: return null
        val source = animeSourceManager.get(anime.source) ?: return null
        logcat(LogPriority.ERROR) {
            "HomeDiag hero: '${item.title}' -> '${anime.title}' ep=${episode.episodeNumber} " +
                "(source=${source.name}, attempt=$attempt, resume=${target.startSeconds}s)"
        }
        val allHosters = runCatching { EpisodeLoader.getHosters(episode, anime, source) }
            .onFailure {
                logcat(LogPriority.ERROR, it) {
                    "HomeDiag hero: could not list hosters for '${anime.title}'"
                }
            }
            .getOrNull()
            ?: return null
        logcat(LogPriority.ERROR) {
            "HomeDiag hero: hosters=${allHosters.size} (${allHosters.joinToString {
                "${it.hosterName}${if (it.lazy) ":lazy" else ""}"
            }})"
        }
        val ordered = allHosters.withIndex().sortedBy { it.value.lazy }
        if (ordered.isEmpty()) return null
        val shifted = if (attempt == 0) {
            ordered
        } else {
            val index = attempt % ordered.size
            ordered.drop(index) + ordered.take(index)
        }
        val candidates = shifted.take(MAX_PREVIEW_HOSTERS)
        return coroutineScope {
            val winner = CompletableDeferred<HeroPreview?>()
            val remaining = AtomicInteger(candidates.size)
            val jobs = candidates.mapIndexed { order, candidate ->
                launch {
                    if (order > 0) delay(HOSTER_STAGGER_MS * order)
                    val preview = try {
                        previewFromHoster(
                            key = key,
                            animeId = target.animeId,
                            episodeId = target.episodeId,
                            episode = episode,
                            animeTitle = anime.title,
                            startSeconds = target.startSeconds,
                            source = source,
                            hosterIndex = candidate.index,
                            hoster = candidate.value,
                            allHosters = allHosters,
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        null
                    }
                    if (preview != null) {
                        winner.complete(preview)
                    } else if (remaining.decrementAndGet() == 0) {
                        winner.complete(null)
                    }
                }
            }
            val result = winner.await()
            jobs.forEach { it.cancel() }
            if (result == null) {
                logcat(LogPriority.ERROR) {
                    "HomeDiag hero: no playable hoster for '${episode.name}' " +
                        "(${candidates.size} candidates, ${candidates.count { it.value.lazy }} lazy)"
                }
            }
            result
        }
    }

    private suspend fun previewFromHoster(
        key: String,
        animeId: Long,
        episodeId: Long,
        episode: Episode,
        animeTitle: String,
        startSeconds: Long,
        source: AnimeSource,
        hosterIndex: Int,
        hoster: Hoster,
        allHosters: List<Hoster>,
    ): HeroPreview? {
        // A single dead/slow hoster must not leave the hero on a black surface forever: cap
        // each attempt and let the other racers try their candidate.
        // Non-lazy hosters must read the player's cache on the first attempt: forcing a reload
        // replaces the cached video list and loses the quality remembered for this episode. Lazy
        // hosters still have to be extracted, and retries force a fresh list on purpose.
        val forceReload = (heroRetryAttempts[key] ?: 0) > 0 || hoster.lazy
        val state = withTimeoutOrNull(PREVIEW_HOSTER_TIMEOUT) {
            EpisodeLoader.loadHosterVideos(source, hoster, force = forceReload, episodeUrl = episode.url)
        } ?: return null
        val videos = (state as? HosterState.Ready)?.videoList.orEmpty()
            .filter { it.videoUrl.isNotBlank() && it.videoUrl != "null" }
            .take(MAX_PREVIEW_VIDEOS)
        for ((videoIndex, candidate) in videos.withIndex()) {
            // Extensions may hand back a placeholder that only resolves on demand; the player
            // does the same before handing the URL to mpv.
            val video = runCatching { HosterLoader.getResolvedVideo(source, candidate) }
                .getOrNull() ?: candidate
            val url = playablePreviewUrl(video.videoUrl) ?: continue
            val readyVideos = (state as? HosterState.Ready)?.videoList.orEmpty()
                .mapIndexed { index, item2 -> if (index == videoIndex) video else item2 }
            // The player receives the same list, with this server already extracted and the
            // chosen video resolved, so long-press starts instantly instead of loading again.
            val playerHosters = allHosters.mapIndexed { index, item2 ->
                if (index == hosterIndex) {
                    item2.copy(lazy = false, videoList = readyVideos)
                } else {
                    item2
                }
            }
            return HeroPreview(
                key = key,
                animeId = animeId,
                episodeId = episodeId,
                episodeNumber = episode.episodeNumber,
                episodeLabel = episode.name.ifBlank {
                    "Ep. ${episode.episodeNumber.toInt().coerceAtLeast(1)}"
                },
                animeTitle = animeTitle,
                videoUrl = url,
                httpHeaders = previewHeaders(video, source),
                mpvArgs = video.mpvArgs,
                audioTracks = video.audioTracks,
                startSeconds = startSeconds,
                hosters = playerHosters,
                hosterIndex = hosterIndex,
                videoIndex = videoIndex,
            )
        }
        return null
    }

    /**
     * Absolute URL mpv can open. Torrent/magnet links are left out of the hero preview: they need
     * the TorrServer service and its own player path.
     */
    private fun playablePreviewUrl(raw: String): String? {
        if (raw.isBlank() || raw == "null") return null
        if (raw.startsWith("magnet:", ignoreCase = true)) return null
        if (raw.substringBefore('?').endsWith(".torrent", ignoreCase = true)) return null
        return runCatching { raw.toUri().resolveUri(applicationContext) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    /** Same header handling as the player, so protected streams play in the hero as well. */
    private fun previewHeaders(video: Video, source: AnimeSource): String? {
        val sourceHeaders = (source as? AnimeHttpSource)?.headers
        val headers = video.headers ?: sourceHeaders ?: return null
        return headers.toMultimap()
            .mapValues { it.value.firstOrNull() ?: "" }
            .map { (name, value) -> "$name: ${value.replace(",", "\\,")}" }
            .joinToString(",")
            .takeIf { it.isNotBlank() }
    }

    /**
     * Builds the rows after Recomendados/Populares: alternating anime, manga and novel categories,
     * each served by the first available source in its own priority order, then one row per
     * enabled extension, then movie/series rows.
     */
    private suspend fun loadFastHostRows(sources: List<HostSource>): List<FeedRow> = coroutineScope {
        HOST_KINDS.mapNotNull { kind -> sources.firstOrNull { it.kind == kind } }
            .map { ref ->
                async {
                    val result = try {
                        withTimeoutOrNull(FAST_ROW_TIMEOUT) { fetchPopularPage(ref, 1) }
                    } catch (e: TimeoutCancellationException) {
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        logcat(LogPriority.WARN, e) { "HomeDiag: fast row failed for ${ref.name}" }
                        null
                    }
                    if (result == null) return@async null
                    val items = result.first.take(mutableState.value.itemsPerSection)
                    if (items.isEmpty()) {
                        null
                    } else {
                        FeedRow(
                            key = "source:${ref.kind}:${ref.id}",
                            kind = ref.kind,
                            sourceId = ref.id,
                            sourceName = ref.name,
                            sourceLang = ref.lang,
                            items = items,
                            hasNextPage = result.second || items.size >= mutableState.value.itemsPerSection,
                        )
                    }
                }
            }.awaitAll().filterNotNull()
    }

    private fun registerRowOrder(key: String, order: Int) {
        rowOrder.putIfAbsent(key, order)
    }

    private fun hasPendingRows(): Boolean =
        pendingInitialCategoryQueue.isNotEmpty() ||
            pendingFormatTaskQueue.isNotEmpty() ||
            pendingFormatSourceQueue.isNotEmpty() ||
            pendingCategoryQueue.isNotEmpty() ||
            pendingRowQueue.isNotEmpty()

    private fun hasEagerPendingRows(): Boolean =
        pendingInitialCategoryQueue.isNotEmpty() ||
            pendingFormatTaskQueue.isNotEmpty() ||
            pendingFormatSourceQueue.isNotEmpty()

    private fun isRowQueuedOrLoading(key: String): Boolean =
        key in inFlightRowKeys ||
            pendingInitialCategoryQueue.any { it.key == key } ||
            pendingFormatTaskQueue.any { it.key == key } ||
            pendingFormatSourceQueue.any { it.key == key } ||
            pendingCategoryQueue.any { it.key == key } ||
            pendingRowQueue.any { it.key == key }

    private fun pendingQueueSize(): Int =
        pendingInitialCategoryQueue.size +
            pendingFormatTaskQueue.size +
            pendingFormatSourceQueue.size +
            pendingCategoryQueue.size +
            pendingRowQueue.size

    private fun pollPendingTask(): PendingRowTask? =
        pendingInitialCategoryQueue.poll()
            ?: pendingFormatTaskQueue.poll()
            ?: pendingFormatSourceQueue.poll()
            ?: pendingCategoryQueue.poll()
            ?: pendingRowQueue.poll()

    private fun claimRowItems(
        candidates: List<FeedItem>,
        used: MutableSet<String>,
        limit: Int,
    ): List<FeedItem> = synchronized(used) {
        val picked = candidates.filterNot { it.rowKey in used }.take(limit)
        picked.forEach { used += it.rowKey }
        picked
    }

    /**
     * Plans one popular strip and (for the top priority sources) one latest strip per extension,
     * round-robin over anime, manga and novels so the first screen mixes all three kinds.
     */
    private fun buildSourceRowPlan(
        sources: List<HostSource>,
        preloaded: List<FeedRow>,
        usedItems: MutableSet<String>,
    ): List<PendingRowTask> {
        val preloadedKeys = preloaded.map { it.key }.toSet()
        val byKind = HOST_KINDS.associateWith { kind ->
            sources.filter { it.kind == kind }.take(MAX_SOURCE_ROWS_PER_KIND)
        }
        val maxCount = byKind.values.maxOfOrNull { it.size } ?: 0
        val tasks = mutableListOf<PendingRowTask>()
        fun sourceTask(ref: HostSource, latest: Boolean): PendingRowTask {
            val key = if (latest) "latest:${ref.kind}:${ref.id}" else "source:${ref.kind}:${ref.id}"
            val formatSource = baseFormatsFor(ref).any {
                it == ContentFormat.MOVIE || it == ContentFormat.SERIES
            }
            return PendingRowTask(key, formatPriority = formatSource) {
                val result = if (latest) {
                    fetchLatestSourcePage(ref, 1)
                } else {
                    fetchPopularPage(ref, 1)
                }
                val items = claimRowItems(result.first, usedItems, mutableState.value.itemsPerSection)
                if (items.isEmpty()) {
                    null
                } else {
                    FeedRow(
                        key = key,
                        kind = ref.kind,
                        sourceId = ref.id,
                        sourceName = ref.name,
                        sourceLang = ref.lang,
                        items = items,
                        hasNextPage = result.second || items.size >= mutableState.value.itemsPerSection,
                        latest = latest,
                    )
                }
            }
        }
        for (index in 0 until maxCount) {
            // Popular strips for the next source of every kind first, so the initial batch can
            // show a second anime/manga/novel extension instead of only latest rows.
            for (kind in HOST_KINDS) {
                val ref = byKind[kind]?.getOrNull(index) ?: continue
                val popularKey = "source:${ref.kind}:${ref.id}"
                if (popularKey !in preloadedKeys) tasks += sourceTask(ref, latest = false)
            }
            if (index < MAX_LATEST_SOURCE_ROWS_PER_KIND) {
                for (kind in HOST_KINDS) {
                    val ref = byKind[kind]?.getOrNull(index) ?: continue
                    tasks += sourceTask(ref, latest = true)
                }
            }
        }
        return tasks
    }

    /**
     * Discovers the source filters in the background and queues category and movie/series strips.
     * Movie/series sources are inspected first; format rows start loading as soon as each filter
     * response arrives, and categories keep their configured active set even if a filter fails.
     */
    private suspend fun discoverHostCategoriesAndQueueRows(
        sources: List<HostSource>,
        generation: Int,
        enabledPreferenceSet: Boolean,
        savedEnabled: Set<String>,
        savedOrder: List<String>,
        usedItems: MutableSet<String>,
    ) {
        val startedAt = System.currentTimeMillis()
        val filterSources = HOST_KINDS.flatMap { kind ->
            sources.filter { it.kind == kind }
        }.partition { ref ->
            baseFormatsFor(ref).any { it == ContentFormat.MOVIE || it == ContentFormat.SERIES }
        }.let { (priority, rest) -> priority + rest }
        val semaphore = Semaphore(FILTER_CONCURRENCY)
        val support = LinkedHashMap<String, MutableList<HostSource>>()
        val queuedFormatKeys = mutableSetOf<String>()
        var queuedFormatTasks = 0

        fun enqueueFormatTasks(ref: HostSource, info: SourceFilterInfo) {
            if (generation != refreshGeneration) return
            val options = info.formatOptions
            if (options.isEmpty()) return
            sourceFilterFormatOptions[ref.formatKey()] = options
            val baseFormats = baseFormatsFor(ref)
            for (format in listOf(ContentFormat.MOVIE, ContentFormat.SERIES)) {
                val rawCategory = options[format] ?: continue
                // Only an exclusively single-format source can skip its explicit filter row;
                // mixed/ambiguous hints still need the filter-backed row.
                if (baseFormats == setOf(format)) continue
                val key = "format:${ref.kind}:${ref.id}:${format.name}"
                if (key in sessionRowKeys ||
                    isRowQueuedOrLoading(key) ||
                    !queuedFormatKeys.add(key)
                ) {
                    continue
                }
                val task = PendingRowTask(key) {
                    val limit = mutableState.value.itemsPerSection
                    val result = fetchCategoryPage(ref, rawCategory, 1, format)
                    val fresh = claimRowItems(result.first, usedItems, limit)
                    // If every card already lives in another row, still keep a compact format
                    // strip instead of dropping Películas/Series.
                    val items = fresh.ifEmpty { result.first.take(limit) }
                    if (items.isEmpty()) {
                        null
                    } else {
                        FeedRow(
                            key = key,
                            kind = ref.kind,
                            category = rawCategory,
                            format = format,
                            sourceId = ref.id,
                            sourceName = ref.name,
                            sourceLang = ref.lang,
                            items = items,
                            hasNextPage = result.second || items.size >= limit,
                        )
                    }
                }
                registerRowOrder(key, 500 + queuedFormatTasks)
                queuedFormatTasks++
                pendingFormatTaskQueue.add(task)
                mutableState.update { it.copy(hasPendingRows = true) }
                if (generation == refreshGeneration) loadMorePendingRows()
            }
        }

        coroutineScope {
            val results = Channel<Pair<SourceFilterInfo, HostSource>>(Channel.UNLIMITED)
            filterSources.forEach { ref ->
                launch {
                    val info = semaphore.withPermit {
                        runCatching {
                            withTimeout(FILTER_TIMEOUT) {
                                withIOContext { filterInfoFor(ref) }
                            }
                        }.onFailure { error ->
                            logcat(LogPriority.WARN, error) {
                                "Failed to read filters for source ${ref.name}"
                            }
                        }.getOrDefault(SourceFilterInfo(emptyList(), emptyMap()))
                    }
                    results.send(info to ref)
                }
            }
            repeat(filterSources.size) {
                val (info, ref) = results.receive()
                if (generation != refreshGeneration) return@coroutineScope
                info.categories.forEach { raw ->
                    if (!isTrendingName(raw) && !isRecentName(raw) && !isPseudoFilterName(raw)) {
                        support.getOrPut(raw) { mutableListOf() }.add(ref)
                    }
                }
                enqueueFormatTasks(ref, info)
            }
            results.close()
        }
        if (generation != refreshGeneration) return

        val supportByCanonical = support.entries
            .groupBy({ canonicalCategory(it.key) }, { it.value })
            .mapValues { (_, refs) -> refs.flatten().distinctBy { it.id } }
        categorySupport = supportByCanonical.mapValues { (_, refs) -> refs.map { it.id }.toSet() }

        val discoveredNames = support.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, MutableList<HostSource>>> { it.value.size }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.key },
            )
            .map { it.key }
        val allCategories = orderedHostCategories(
            savedOrder + DEFAULT_HOST_CATEGORIES + discoveredNames + savedEnabled,
        )
        val supportedCanonicals = supportByCanonical.keys
        val hasSupport = support.isNotEmpty()
        val matchedDefaults = DEFAULT_HOST_CATEGORIES.mapNotNull { label ->
            val canonical = canonicalCategory(label)
            if (canonical !in supportedCanonicals) return@mapNotNull null
            support.keys.firstOrNull { canonicalCategory(it) == canonical } ?: label
        }
        val activeCategories = when {
            enabledPreferenceSet -> orderedEnabledHostCategories(savedOrder, savedEnabled)
            matchedDefaults.isNotEmpty() -> matchedDefaults
            hasSupport -> discoveredNames.take(MAX_ACTIVE_HOST_CATEGORIES)
            else -> DEFAULT_HOST_CATEGORIES
        }.distinctBy(::canonicalCategory).let { categories ->
            if (enabledPreferenceSet) categories else categories.take(MAX_ACTIVE_HOST_CATEGORIES)
        }
        mutableState.update { state ->
            state.copy(availableCategories = allCategories, activeCategories = activeCategories)
        }
        logcat(LogPriority.ERROR) {
            "HomeDiag: categories discovered=${support.size}, supported=${supportByCanonical.size}, " +
                "preferenceSet=$enabledPreferenceSet, active=${activeCategories.size} " +
                "(sample=${activeCategories.take(10).joinToString()}) in " +
                "${System.currentTimeMillis() - startedAt}ms"
        }

        fun candidatesFor(kind: String, canonical: String): List<HostSource> {
            val supported = supportByCanonical[canonical].orEmpty().filter { it.kind == kind }
            return supported.ifEmpty { sources.filter { it.kind == kind } }
        }
        val categoryTasks = mutableListOf<PendingRowTask>()
        val queuedKeys = mutableSetOf<String>()
        val categoriesByKind = HOST_KINDS.associateWith { kind ->
            activeCategories.filter { category ->
                // Movie/series names are served by the dedicated format rows below.
                formatForCategory(category) == null &&
                    sources.any { it.kind == kind } &&
                    (
                        !hasSupport ||
                            supportByCanonical[canonicalCategory(category)].orEmpty().any { it.kind == kind }
                        )
            }.take(MAX_CATEGORY_ROWS_PER_KIND)
        }
        val maxCategoryRows = categoriesByKind.values.maxOfOrNull { it.size } ?: 0
        for (index in 0 until maxCategoryRows) {
            for (kind in HOST_KINDS) {
                val category = categoriesByKind[kind].orEmpty().getOrNull(index) ?: continue
                val canonical = canonicalCategory(category)
                val key = "genre:$kind:$canonical"
                if (key in sessionRowKeys ||
                    isRowQueuedOrLoading(key) ||
                    !queuedKeys.add(key)
                ) {
                    continue
                }
                val candidates = candidatesFor(kind, canonical)
                if (candidates.isEmpty()) continue
                val ref = candidates[index % candidates.size]
                categoryTasks += PendingRowTask(key) {
                    val result = fetchCategoryPage(ref, category, 1)
                    val limit = mutableState.value.itemsPerSection
                    val items = claimRowItems(result.first, usedItems, limit)
                    if (items.isEmpty()) {
                        null
                    } else {
                        FeedRow(
                            key = key,
                            kind = kind,
                            category = category,
                            sourceId = ref.id,
                            sourceLang = ref.lang,
                            items = items,
                            hasNextPage = result.second || items.size >= limit,
                        )
                    }
                }
            }
        }

        categoryTasks.forEachIndexed { index, task ->
            registerRowOrder(task.key, 700 + index)
            pendingCategoryQueue.add(task)
        }
        if (categoryTasks.isNotEmpty()) {
            autoLoadBatches.addAndGet(DISCOVERY_AUTO_LOAD_BATCHES)
        }
        mutableState.update { it.copy(hasPendingRows = hasPendingRows()) }
        logcat(LogPriority.ERROR) {
            "HomeDiag: queued category rows=${categoryTasks.size}, " +
                "format=$queuedFormatTasks, " +
                "keys=${categoryTasks.take(20).joinToString { it.key }}"
        }
        if (hasPendingRows()) {
            loadMorePendingRows()
        }
    }

    private suspend fun fetchLatestSourcePage(
        ref: HostSource,
        page: Int,
    ): Pair<List<FeedItem>, Boolean> = withIOContext {
        withTimeout(PAGE_TIMEOUT) {
            if (ref.kind == KIND_ANIME) {
                val source = animeSourceFor(ref.id)
                    ?: return@withTimeout emptyList<FeedItem>() to false
                val result = source.getLatestUpdates(page)
                result.animes.mapNotNull { anime ->
                    runCatching {
                        val local = networkToLocalAnime.await(anime.toDomainAnime(ref.id))
                        anime.toSourceFeedItem(local.id, ref.id, KIND_ANIME, ref.lang).copy(
                            contentFormats = feedFormatsFor(ref, anime.getGenres().orEmpty()),
                        )
                    }.getOrNull()
                } to result.hasNextPage
            } else {
                val source = mangaSourceFor(ref.id)
                    ?: return@withTimeout emptyList<FeedItem>() to false
                val result = source.getLatestUpdates(page)
                result.mangas.mapNotNull { manga ->
                    runCatching {
                        val local = networkToLocalManga.await(manga.toDomainManga(ref.id))
                        manga.toSourceFeedItem(local.id, ref.id, ref.kind, ref.lang).copy(
                            contentFormats = feedFormatsFor(ref, manga.getGenres().orEmpty()),
                        )
                    }.getOrNull()
                } to result.hasNextPage
            }
        }
    }

    /**
     * Builds the row plan without touching the network. Each task fetches exactly one row and is
     * executed later, so the first rows can be shown while the rest are still being generated.
     */
    private fun buildHostRowTasks(
        sources: List<HostSource>,
        support: Map<String, List<HostSource>>,
        activeCategories: List<String>,
        preloaded: List<FeedRow> = emptyList(),
    ): List<suspend () -> FeedRow?> {
        if (sources.isEmpty()) return emptyList()

        val used = ConcurrentHashMap.newKeySet<String>().apply {
            preloaded.forEach { row -> row.items.forEach { add(it.rowKey) } }
        }
        val preloadedSourceKeys = preloaded.map { it.key }.toSet()
        val cursors = HOST_KINDS.associateWith { 0 }.toMutableMap()
        val tasks = mutableListOf<suspend () -> FeedRow?>()

        fun sourceRowTask(ref: HostSource): suspend () -> FeedRow? = {
            val result = fetchPopularPage(ref, 1)
            val items = result.first.filterNot { it.rowKey in used }
                .take(mutableState.value.itemsPerSection)
            if (items.isEmpty()) {
                null
            } else {
                items.forEach { used += it.rowKey }
                FeedRow(
                    key = "source:${ref.kind}:${ref.id}",
                    kind = ref.kind,
                    sourceId = ref.id,
                    sourceName = ref.name,
                    sourceLang = ref.lang,
                    items = items,
                    hasNextPage = result.second || items.size >= mutableState.value.itemsPerSection,
                )
            }
        }

        val supportByNormalized = support.entries
            .groupBy({ normalized(it.key) }, { it.value })
            .mapValues { (_, groups) -> groups.flatten().distinctBy { it.id } }

        fun supportFor(category: String): List<HostSource> =
            supportByNormalized[normalized(category)].orEmpty()

        // Every active category gets a row per supported kind. The old round-robin assigned a
        // category to only one kind, so manga/novel categories disappeared when the shared list
        // started with anime genres. If filter discovery failed completely, use the active
        // categories anyway and let each source accept or reject the filter name.
        val hasDiscoveredSupport = support.isNotEmpty()
        if (!hasDiscoveredSupport && activeCategories.isNotEmpty()) {
            logcat(LogPriority.ERROR) {
                "HomeDiag: no filters discovered; trying ${activeCategories.size} active categories on all sources"
            }
        }
        val categoriesByKind = HOST_KINDS.associateWith { kind ->
            activeCategories.filter { category ->
                sources.any { it.kind == kind } &&
                    (!hasDiscoveredSupport || supportFor(category).any { it.kind == kind })
            }.take(MAX_CATEGORY_ROWS_PER_KIND)
        }
        val maxCategoryRows = categoriesByKind.values.maxOfOrNull { it.size } ?: 0
        val initialCategoryRows = minOf(INITIAL_CATEGORY_ROWS_PER_KIND, maxCategoryRows)

        fun addCategoryTasks(fromIndex: Int, toIndex: Int) {
            for (index in fromIndex until toIndex) {
                HOST_KINDS.forEach { kind ->
                    val category = categoriesByKind[kind].orEmpty().getOrNull(index) ?: return@forEach
                    val refs = sources.filter { it.kind == kind }
                    val supported = supportFor(category).filter { it.kind == kind }
                    val candidates = supported.ifEmpty { refs }
                    if (candidates.isEmpty()) return@forEach
                    val startCursor = cursors[kind] ?: 0
                    tasks += {
                        var cursor = startCursor
                        var chosen: Pair<HostSource, Pair<List<FeedItem>, Boolean>>? = null
                        for (offset in candidates.indices) {
                            val ref = candidates[(cursor + offset) % candidates.size]
                            val page = fetchCategoryPage(ref, category, 1)
                            if (page.first.any { it.rowKey !in used }) {
                                chosen = ref to page
                                cursor = (candidates.indexOf(ref) + 1) % candidates.size
                                break
                            }
                        }
                        if (chosen == null) {
                            // No source served the category: fall back to the first one, as requested.
                            val ref = candidates[cursor % candidates.size]
                            chosen = ref to fetchCategoryPage(ref, category, 1)
                            cursor = (cursor + 1) % candidates.size
                        }
                        cursors[kind] = cursor
                        chosen?.let { (picked, result) ->
                            val items = result.first.filterNot { it.rowKey in used }
                                .take(mutableState.value.itemsPerSection)
                            if (items.isEmpty()) {
                                null
                            } else {
                                items.forEach { used += it.rowKey }
                                FeedRow(
                                    key = "genre:$kind:${normalized(category)}",
                                    kind = kind,
                                    category = category,
                                    sourceId = picked.id,
                                    sourceLang = picked.lang,
                                    items = items,
                                    hasNextPage = result.second || items.size >= mutableState.value.itemsPerSection,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Flow: 2 categories per kind first, then every active extension, then the remaining
        // categories and finally the movie/series rows. Extensions no longer hide behind dozens of
        // category rows.
        addCategoryTasks(0, initialCategoryRows)

        // One row per enabled extension, in priority order, titled with the extension name.
        // The first source of each kind may already be in the fast first paint above.
        sources.filterNot { "source:${it.kind}:${it.id}" in preloadedSourceKeys }
            .forEach { ref -> tasks += sourceRowTask(ref) }

        addCategoryTasks(initialCategoryRows, maxCategoryRows)
        // Películas y series: format rows only, deliberately without a "de todo" block.
        for (kind in HOST_KINDS) {
            for (format in listOf(ContentFormat.MOVIE, ContentFormat.SERIES)) {
                val refs = sources.filter { it.kind == kind }
                if (refs.isEmpty()) continue
                val categoryName = support.keys.firstOrNull { isFormatName(it, format) }
                val candidates = if (categoryName == null) {
                    refs
                } else {
                    support[categoryName].orEmpty().filter { it.kind == kind }.ifEmpty { refs }
                }
                tasks += {
                    var picked: HostSource? = null
                    var found = emptyList<FeedItem>()
                    var hasNext = false
                    for (ref in candidates) {
                        val page = if (categoryName == null) {
                            fetchPopularPage(ref, 1)
                        } else {
                            fetchCategoryPage(ref, categoryName, 1)
                        }
                        val matching = page.first.filter { format in it.contentFormats }
                        if (matching.any { it.rowKey !in used }) {
                            picked = ref
                            found = matching
                            hasNext = page.second
                            break
                        }
                    }
                    picked?.let { source ->
                        val items = found.filterNot { it.rowKey in used }
                            .take(mutableState.value.itemsPerSection)
                        if (items.isEmpty()) {
                            null
                        } else {
                            items.forEach { used += it.rowKey }
                            FeedRow(
                                key = "format:$kind:${format.name}",
                                kind = kind,
                                format = format,
                                sourceId = source.id,
                                sourceLang = source.lang,
                                items = items,
                                hasNextPage = hasNext || items.size >= mutableState.value.itemsPerSection,
                            )
                        }
                    }
                }
            }
        }
        return tasks
    }

    private suspend fun fetchCategoryPage(
        ref: HostSource,
        category: String,
        page: Int,
        forcedFormat: ContentFormat? = null,
    ): Pair<List<FeedItem>, Boolean> = withIOContext {
        withTimeout(PAGE_TIMEOUT) {
            if (ref.kind == KIND_ANIME) {
                val source = animeSourceFor(ref.id)
                    ?: return@withTimeout emptyList<FeedItem>() to false
                val filters = source.safeFilterList()
                if (!applyAnimeNamedFilter(filters, category)) {
                    return@withTimeout emptyList<FeedItem>() to false
                }
                val result = source.getSearchAnime(page, "", filters)
                result.animes.mapNotNull { anime ->
                    runCatching {
                        val local = networkToLocalAnime.await(anime.toDomainAnime(ref.id))
                        anime.toSourceFeedItem(local.id, ref.id, KIND_ANIME, ref.lang).copy(
                            contentFormats = feedFormatsFor(
                                ref,
                                anime.getGenres().orEmpty(),
                                forcedFormat,
                            ),
                        )
                    }.getOrNull()
                } to result.hasNextPage
            } else {
                val source = mangaSourceFor(ref.id)
                    ?: return@withTimeout emptyList<FeedItem>() to false
                val filters = source.safeFilterList()
                if (!applyMangaNamedFilter(filters, category)) {
                    return@withTimeout emptyList<FeedItem>() to false
                }
                val result = source.getSearchManga(page, "", filters)
                result.mangas.mapNotNull { manga ->
                    runCatching {
                        val local = networkToLocalManga.await(manga.toDomainManga(ref.id))
                        manga.toSourceFeedItem(local.id, ref.id, ref.kind, ref.lang).copy(
                            contentFormats = feedFormatsFor(
                                ref,
                                manga.getGenres().orEmpty(),
                                forcedFormat,
                            ),
                        )
                    }.getOrNull()
                } to result.hasNextPage
            }
        }
    }

    private suspend fun fetchPopularPage(
        ref: HostSource,
        page: Int,
    ): Pair<List<FeedItem>, Boolean> = withIOContext {
        withTimeout(PAGE_TIMEOUT) {
            if (ref.kind == KIND_ANIME) {
                val source = animeSourceFor(ref.id)
                    ?: return@withTimeout emptyList<FeedItem>() to false
                val result = source.getPopularAnime(page)
                result.animes.mapNotNull { anime ->
                    runCatching {
                        val local = networkToLocalAnime.await(anime.toDomainAnime(ref.id))
                        anime.toSourceFeedItem(local.id, ref.id, KIND_ANIME, ref.lang).copy(
                            contentFormats = feedFormatsFor(ref, anime.getGenres().orEmpty()),
                        )
                    }.getOrNull()
                } to result.hasNextPage
            } else {
                val source = mangaSourceFor(ref.id)
                    ?: return@withTimeout emptyList<FeedItem>() to false
                val result = source.getPopularManga(page)
                result.mangas.mapNotNull { manga ->
                    runCatching {
                        val local = networkToLocalManga.await(manga.toDomainManga(ref.id))
                        manga.toSourceFeedItem(local.id, ref.id, ref.kind, ref.lang).copy(
                            contentFormats = feedFormatsFor(ref, manga.getGenres().orEmpty()),
                        )
                    }.getOrNull()
                } to result.hasNextPage
            }
        }
    }

    /** Paginates the global rows without refetching the whole feed. */
    private fun loadMoreGlobalSection(key: String) {
        val generation = refreshGeneration
        val pagination = synchronized(sectionPaginationLock) {
            val state = mutableState.value
            val page = state.sectionPages[key] ?: FeedPagination(1, false)
            if (page.isLoadingMore || !page.hasNextPage) return
            mutableState.update { current ->
                val latest = current.sectionPages[key] ?: page
                current.copy(
                    sectionPages = current.sectionPages + (key to latest.copy(isLoadingMore = true)),
                )
            }
            page
        }
        screenModelScope.launchIO {
            fun markExhausted() {
                if (generation != refreshGeneration) return
                mutableState.update { state ->
                    val current = state.sectionPages[key] ?: pagination
                    state.copy(
                        sectionPages = state.sectionPages + (
                            key to current.copy(hasNextPage = false, isLoadingMore = false)
                            ),
                    )
                }
            }
            try {
                val nextPage = pagination.page + 1
                when {
                    key == SECTION_TRENDING || key == SECTION_RECOMMENDED || key == SECTION_POPULAR -> {
                        val sort = when (key) {
                            SECTION_TRENDING -> "TRENDING_DESC"
                            SECTION_RECOMMENDED -> "SCORE_DESC"
                            else -> "POPULARITY_DESC"
                        }
                        val genre = if (key == SECTION_RECOMMENDED) currentHostGenre else null
                        val media = coroutineScope {
                            val anime = async { safeFeed(true, sort, genre, nextPage) }
                            val manga = async { safeFeed(false, sort, genre, nextPage) }
                            anime.await() + manga.await()
                        }
                        val items = media.map(::toGlobalFeedItem)
                            .distinctBy { normalized(it.title) to it.isAnime }
                        val hasNext = media.isNotEmpty() && nextPage < MAX_SUGGESTION_PAGES
                        if (generation != refreshGeneration) return@launchIO
                        mutableState.update { state ->
                            val updated = state.copy(
                                sectionPages = state.sectionPages + (
                                    key to FeedPagination(nextPage, hasNext, false)
                                    ),
                            )
                            when (key) {
                                SECTION_TRENDING -> updated.copy(
                                    trending = appendUnique(updated.trending, items),
                                )
                                SECTION_RECOMMENDED -> updated.copy(
                                    recommended = appendUnique(updated.recommended, items),
                                )
                                else -> updated.copy(popular = appendUnique(updated.popular, items))
                            }
                        }
                    }
                    else -> {
                        val row = mutableState.value.feedRows.firstOrNull { it.key == key }
                        if (row == null) {
                            markExhausted()
                            return@launchIO
                        }
                        val ref = hostSources().firstOrNull {
                            it.id == row.sourceId && it.kind == row.kind
                        }
                        if (ref == null) {
                            markExhausted()
                            return@launchIO
                        }
                        val result = when {
                            (key.startsWith("genre:") || key.startsWith("format:")) &&
                                row.category != null ->
                                fetchCategoryPage(ref, row.category, nextPage, row.format)
                            key.startsWith("latest:") ->
                                fetchLatestSourcePage(ref, nextPage)
                            else -> fetchPopularPage(ref, nextPage)
                        }
                        if (generation != refreshGeneration) return@launchIO
                        mutableState.update { state ->
                            val fresh = result.first.filterNot { item ->
                                state.feedRows.any { other ->
                                    other.key != key &&
                                        other.items.any { it.rowKey == item.rowKey }
                                }
                            }
                            // Stop on repeat pages, continue while new cards arrive even if the
                            // extension under-reports hasNextPage on a full page.
                            val hasNext = fresh.isNotEmpty()
                            state.copy(
                                sectionPages = state.sectionPages + (
                                    key to FeedPagination(nextPage, hasNext, false)
                                    ),
                                feedRows = state.feedRows.map { current ->
                                    if (current.key == key) {
                                        val items = appendUnique(current.items, fresh)
                                        current.copy(
                                            items = if (key.startsWith("format:")) {
                                                items.filter { row.format in it.contentFormats }
                                            } else {
                                                items
                                            },
                                            hasNextPage = hasNext,
                                        )
                                    } else {
                                        current
                                    }
                                },
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Home pagination failed for $key" }
                markExhausted()
            } finally {
                if (generation == refreshGeneration) {
                    mutableState.update { state ->
                        val current = state.sectionPages[key] ?: pagination
                        state.copy(
                            sectionPages = state.sectionPages + (key to current.copy(isLoadingMore = false)),
                        )
                    }
                }
            }
        }
    }

    fun loadMoreContinue() = mutableState.update { state ->
        state.copy(continueVisibleCount = state.continueVisibleCount + state.itemsPerSection)
    }

    fun setSortMode(mode: HomeFeedSort) {
        uiPreferences.homeFeedSort().set(mode)
        mutableState.update { it.copy(sortMode = mode) }
    }

    fun setBlockedCategories(names: Set<String>) {
        uiPreferences.homeFeedBlockedCategories().set(names)
        refresh()
    }

    fun setEnabledCategories(names: Set<String>) {
        uiPreferences.homeFeedEnabledCategories().set(names)
        refresh()
    }

    fun setCategoryOrder(names: List<String>) {
        uiPreferences.homeFeedCategoryOrder().set(names.joinToString(","))
        refresh()
    }

    fun onSourcePreferencesChanged() {
        // A cached row may still point at the old source order/extension; never reuse it after
        // the user changes feed sources.
        runCatching { cacheFile.delete() }
        mutableState.update {
            it.copy(
                feedRows = emptyList(),
                categorySections = emptyList(),
                heroPreview = null,
                heroPreviewKey = null,
                heroPreviewLoading = false,
            )
        }
        refresh()
    }

    /**
     * The feed source order/disabled list and the enabled languages are edited outside this
     * screen. Refresh as soon as they change so the Home never keeps using the old source set.
     */
    private fun observeFeedSourcePreferences() {
        screenModelScope.launchIO {
            merge(
                uiPreferences.homeFeedSourceOrder(KIND_ANIME).changes().drop(1).map { Unit },
                uiPreferences.homeFeedSourceOrder(KIND_MANGA).changes().drop(1).map { Unit },
                uiPreferences.homeFeedSourceOrder(KIND_NOVEL).changes().drop(1).map { Unit },
                uiPreferences.homeFeedDisabledSources(KIND_ANIME).changes().drop(1).map { Unit },
                uiPreferences.homeFeedDisabledSources(KIND_MANGA).changes().drop(1).map { Unit },
                uiPreferences.homeFeedDisabledSources(KIND_NOVEL).changes().drop(1).map { Unit },
                sourcePreferences.enabledLanguages().changes().drop(1).map { Unit },
            )
                .debounce(600)
                .collect {
                    logcat(LogPriority.ERROR) {
                        "HomeDiag: feed source preferences changed; invalidating cache and refreshing"
                    }
                    onSourcePreferencesChanged()
                }
        }
    }

    // ---------------------------------------------------------------------------
    // Standalone: the catalogue of the bundled extension is the source of truth.
    // ---------------------------------------------------------------------------

    private suspend fun refreshFromSource(continueList: List<ContinueItem>): Boolean = coroutineScope {
        val startedAt = System.currentTimeMillis()
        val animeScope = StandaloneScope.appliesTo(StandaloneScope.KIND_ANIME)
        standalonePopularFallback = false
        standalonePopularUsesSuggestions = false

        // The bundled extension may still be loading on a cold start. Wait for its manager and for
        // the concrete source instead of rendering an empty catalogue until the user retries.
        withTimeoutOrNull(SOURCE_INIT_TIMEOUT) {
            if (animeScope) {
                animeSourceManager.isInitialized.first { it }
            } else {
                mangaSourceManager.isInitialized.first { it }
            }
        }
        var sourceWait = 0
        while (
            (if (animeScope) animeSourceManager.get(sourceId) else mangaSourceManager.get(sourceId)) == null &&
            sourceWait < SOURCE_EMPTY_RETRIES * 2
        ) {
            sourceWait++
            delay(SOURCE_EMPTY_RETRY_DELAY)
        }
        val sourceReady =
            (if (animeScope) animeSourceManager.get(sourceId) else mangaSourceManager.get(sourceId)) != null
        logcat(LogPriority.ERROR) {
            "HomeDiag standalone: kind=${if (animeScope) KIND_ANIME else KIND_MANGA}, source=$sourceId, " +
                "ready=$sourceReady after ${System.currentTimeMillis() - startedAt}ms"
        }
        if (!sourceReady) {
            logcat(LogPriority.ERROR) { "HomeDiag standalone: bundled source $sourceId is not available" }
            mutableState.update { it.copy(isLoading = false, isRefreshing = false) }
            return@coroutineScope false
        }

        val (trendingName, allCategoryNames) = if (animeScope) {
            val source = animeSourceManager.get(sourceId) as? AnimeCatalogueSource
            val trendingName = source?.let(::animeTrendingFilterName)
            trendingName to source?.let(::animeCategoryNames).orEmpty()
        } else {
            val source = mangaSourceManager.get(sourceId) as? CatalogueSource
            val trendingName = source?.let(::mangaTrendingFilterName)
            trendingName to source?.let(::mangaCategoryNames).orEmpty()
        }
        currentTrendingName = trendingName
        // Trending and recents are their own sections, not duplicated as genre categories.
        // Keep the same first-page budget as the host feed: a source can expose dozens of genres
        // and fetching every one sequentially is what made the standalone Home feel slow.
        val categoryNames = allCategoryNames
            .filterNot { name -> name.equals(trendingName, ignoreCase = true) || isRecentName(name) }
            .take(MAX_CATEGORY_ROWS_PER_KIND)
        logcat(LogPriority.ERROR) {
            "HomeDiag standalone: trending=$trendingName, categories=${categoryNames.size}/" +
                "${allCategoryNames.size} (${categoryNames.joinToString()})"
        }

        suspend fun fetchFilter(name: String): Pair<List<FeedItem>, Boolean> =
            if (animeScope) searchAnimeWith(name) else searchMangaWith(name)

        suspend fun fetchPopular(page: Int): Pair<List<FeedItem>, Boolean> =
            if (animeScope) popularAnimePage(page) else popularMangaPage(page)

        suspend fun fetchRecent(page: Int): Pair<List<FeedItem>, Boolean> =
            if (animeScope) latestAnimePage(page) else latestMangaPage(page)

        // External APIs only suggest titles. A suggestion becomes a card only after its title was
        // found, with an exact normalised match, in the bundled extension. Only ask for titles of
        // the kind this standalone actually bundles (novels use the manga source).
        suspend fun suggestions(sort: String, page: Int = 1): List<HomeFeedMedia> {
            val animeHits = if (animeScope) safeFeed(true, sort, page = page) else emptyList()
            val mangaHits = if (animeScope) emptyList() else safeFeed(false, sort, page = page)
            return animeHits + mangaHits
        }

        // The three source-backed sections run at the same time; the previous sequential order
        // made the first screen wait for every request even before it could show a card.
        val popularDeferred = async { fetchPopular(1) }
        val recentDeferred = async { fetchRecent(1) }
        val trendingDeferred = trendingName?.let { name -> async { fetchFilter(name) } }
        val popularResult = popularDeferred.await()
        val recentResult = recentDeferred.await()
        val trendingResult = trendingDeferred?.await() ?: (emptyList<FeedItem>() to false)
        val allEntries = popularResult.first

        // Start the AniList suggestions now, while the (usually slow) category pages run.
        val recommendedMediaDeferred = async { suggestions("SCORE_DESC") }
        val popularMediaDeferred = async {
            if (popularResult.first.isEmpty()) suggestions("POPULARITY_DESC") else emptyList()
        }
        val trendingMediaDeferred = async {
            if (trendingResult.first.isEmpty()) suggestions("TRENDING_DESC") else emptyList()
        }

        val initialPages = buildMap {
            put(SECTION_ALL, FeedPagination(1, popularResult.first.isNotEmpty() || popularResult.second))
            put(SECTION_POPULAR, FeedPagination(1, popularResult.first.isNotEmpty() || popularResult.second))
            put(SECTION_RECENT, FeedPagination(1, recentResult.first.isNotEmpty() || recentResult.second))
            if (trendingResult.first.isNotEmpty()) {
                put(SECTION_TRENDING, FeedPagination(1, trendingResult.first.isNotEmpty() || trendingResult.second))
            }
        }
        mutableState.update {
            it.copy(
                isLoading = false,
                isRefreshing = true,
                allEntries = allEntries,
                popular = popularResult.first,
                recent = recentResult.first,
                trending = trendingResult.first,
                hasTrending = trendingName != null && trendingResult.first.isNotEmpty(),
                sectionPages = it.sectionPages + initialPages,
                continueList = continueList,
            )
        }
        logcat(LogPriority.ERROR) {
            "HomeDiag standalone: initial popular=${popularResult.first.size}, " +
                "recent=${recentResult.first.size}, trending=${trendingResult.first.size}"
        }
        if (popularResult.first.isNotEmpty() ||
            recentResult.first.isNotEmpty() ||
            trendingResult.first.isNotEmpty()
        ) {
            finishFirstPaint()
        }
        yield()

        // Categories are appended one by one so the Home fills progressively instead of waiting
        // for every genre before showing anything.
        val categories = mutableListOf<FeedCategory>()
        categoryNames.forEach { name ->
            val result = fetchFilter(name)
            if (result.first.isNotEmpty()) {
                // Allow one more page even when a source under-reports hasNextPage on a full page;
                // the pagination stops as soon as a page brings no new cards.
                val hasNext = result.first.isNotEmpty() || result.second
                categories += FeedCategory(name, result.first, hasNext)
                mutableState.update { state ->
                    state.copy(
                        categorySections = categories.toList(),
                        sectionPages = state.sectionPages + (
                            categoryKey(name) to FeedPagination(1, hasNext)
                            ),
                    )
                }
                yield()
            }
        }

        val finalTrending = if (trendingResult.first.isNotEmpty()) {
            trendingResult.first
        } else {
            matchSuggestions(trendingMediaDeferred.await())
        }
        val matchedRecommended = matchSuggestions(recommendedMediaDeferred.await())
        val matchedPopular = matchSuggestions(popularMediaDeferred.await())
        // Some sources do not implement a popular page. Fall back to their normal catalogue
        // listing so the standalone Home still has something to show under Todo/Populares.
        val fallbackPopular = if (popularResult.first.isEmpty() && matchedPopular.isEmpty()) {
            if (animeScope) {
                searchAnimePage(AnimeFilterList(), "")
            } else {
                searchMangaPage(FilterList(), "")
            }
        } else {
            emptyList<FeedItem>() to false
        }
        standalonePopularFallback = popularResult.first.isEmpty() &&
            matchedPopular.isEmpty() &&
            fallbackPopular.first.isNotEmpty()
        standalonePopularUsesSuggestions = popularResult.first.isEmpty() && matchedPopular.isNotEmpty()
        val popular = popularResult.first.ifEmpty {
            matchedPopular.ifEmpty { fallbackPopular.first.ifEmpty { allEntries.take(POPULAR_FALLBACK_COUNT) } }
        }
        val finalAllEntries = popularResult.first.ifEmpty {
            matchedPopular.ifEmpty { fallbackPopular.first }
        }
        val popularHasNext = popularResult.first.isNotEmpty() ||
            popularResult.second ||
            matchedPopular.isNotEmpty() ||
            fallbackPopular.first.isNotEmpty() ||
            fallbackPopular.second

        val finalPages = buildMap {
            put(SECTION_ALL, FeedPagination(1, popularHasNext))
            put(SECTION_POPULAR, FeedPagination(1, popularHasNext))
            put(SECTION_RECENT, FeedPagination(1, recentResult.first.isNotEmpty() || recentResult.second))
            if (trendingResult.first.isNotEmpty()) {
                put(SECTION_TRENDING, FeedPagination(1, trendingResult.first.isNotEmpty() || trendingResult.second))
            }
            if (matchedRecommended.isNotEmpty()) {
                // The recommended row is AniList-backed and paginates through loadMoreSection.
                put(SECTION_RECOMMENDED, FeedPagination(1, true))
            }
            categories.forEach {
                put(categoryKey(it.name), FeedPagination(1, it.items.isNotEmpty() || it.hasNextPage))
            }
        }
        mutableState.update {
            it.copy(
                isLoading = false,
                allEntries = finalAllEntries,
                popular = popular,
                recommended = matchedRecommended,
                trending = finalTrending,
                // Trending is a real section only when the extension exposes a trending filter.
                hasTrending = trendingName != null && finalTrending.isNotEmpty(),
                categorySections = categories,
                sectionPages = it.sectionPages + finalPages,
                continueList = continueList,
            )
        }
        logcat(LogPriority.ERROR) {
            "HomeDiag standalone: done in ${System.currentTimeMillis() - startedAt}ms " +
                "(popular=${popular.size}, recent=${recentResult.first.size}, " +
                "trending=${finalTrending.size}, categories=${categories.size}, " +
                "recommended=${matchedRecommended.size})"
        }
        true
    }

    /** Latest updates: the same listing the normal catalogue shows as "Recientes". */
    private suspend fun latestAnimePage(page: Int): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = animeSourceManager.get(sourceId) as? AnimeCatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) { source.getLatestUpdates(page) }
        }.getOrNull()?.let { result ->
            result.animes.mapNotNull { anime ->
                runCatching {
                    val local = networkToLocalAnime.await(anime.toDomainAnime(sourceId))
                    anime.toSourceFeedItem(local.id)
                }.getOrNull()
            } to result.hasNextPage
        } ?: (emptyList<FeedItem>() to false)
    }

    private suspend fun latestMangaPage(page: Int): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = mangaSourceManager.get(sourceId) as? CatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) { source.getLatestUpdates(page) }
        }.getOrNull()?.let { result ->
            result.mangas.mapNotNull { manga ->
                runCatching {
                    val local = networkToLocalManga.await(manga.toDomainManga(sourceId))
                    manga.toSourceFeedItem(local.id)
                }.getOrNull()
            } to result.hasNextPage
        } ?: (emptyList<FeedItem>() to false)
    }

    /** Popular listing: the same listing the normal catalogue shows as "Populares". */
    private suspend fun popularAnimePage(page: Int): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = animeSourceManager.get(sourceId) as? AnimeCatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) { source.getPopularAnime(page) }
        }.getOrNull()?.let { result ->
            result.animes.mapNotNull { anime ->
                runCatching {
                    val local = networkToLocalAnime.await(anime.toDomainAnime(sourceId))
                    anime.toSourceFeedItem(local.id)
                }.getOrNull()
            } to result.hasNextPage
        } ?: (emptyList<FeedItem>() to false)
    }

    private suspend fun popularMangaPage(page: Int): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = mangaSourceManager.get(sourceId) as? CatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) { source.getPopularManga(page) }
        }.getOrNull()?.let { result ->
            result.mangas.mapNotNull { manga ->
                runCatching {
                    val local = networkToLocalManga.await(manga.toDomainManga(sourceId))
                    manga.toSourceFeedItem(local.id)
                }.getOrNull()
            } to result.hasNextPage
        } ?: (emptyList<FeedItem>() to false)
    }

    private suspend fun searchAnimeWith(
        name: String,
        page: Int = 1,
    ): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = animeSourceManager.get(sourceId) as? AnimeCatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) {
                val filters = source.safeFilterList()
                if (!applyAnimeNamedFilter(filters, name)) return@withTimeout emptyList<FeedItem>() to false
                val result = source.getSearchAnime(page, "", filters)
                result.animes.mapNotNull { anime ->
                    runCatching {
                        val local = networkToLocalAnime.await(anime.toDomainAnime(sourceId))
                        anime.toSourceFeedItem(local.id)
                    }.getOrNull()
                } to result.hasNextPage
            }
        }.getOrDefault(emptyList<FeedItem>() to false)
    }

    private suspend fun searchMangaWith(
        name: String,
        page: Int = 1,
    ): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = mangaSourceManager.get(sourceId) as? CatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) {
                val filters = source.safeFilterList()
                if (!applyMangaNamedFilter(filters, name)) return@withTimeout emptyList<FeedItem>() to false
                val result = source.getSearchManga(page, "", filters)
                result.mangas.mapNotNull { manga ->
                    runCatching {
                        val local = networkToLocalManga.await(manga.toDomainManga(sourceId))
                        manga.toSourceFeedItem(local.id)
                    }.getOrNull()
                } to result.hasNextPage
            }
        }.getOrDefault(emptyList<FeedItem>() to false)
    }

    private suspend fun searchAnimePage(
        filters: AnimeFilterList,
        query: String,
        page: Int = 1,
    ): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = animeSourceManager.get(sourceId) as? AnimeCatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) {
                val result = source.getSearchAnime(page, query, filters)
                result.animes.mapNotNull { anime ->
                    runCatching {
                        val local = networkToLocalAnime.await(anime.toDomainAnime(sourceId))
                        anime.toSourceFeedItem(local.id)
                    }.getOrNull()
                } to result.hasNextPage
            }
        }.getOrDefault(emptyList<FeedItem>() to false)
    }

    private suspend fun searchMangaPage(
        filters: FilterList,
        query: String,
        page: Int = 1,
    ): Pair<List<FeedItem>, Boolean> = withIOContext {
        val source = mangaSourceManager.get(sourceId) as? CatalogueSource
            ?: return@withIOContext emptyList<FeedItem>() to false
        runCatching {
            withTimeout(PAGE_TIMEOUT) {
                val result = source.getSearchManga(page, query, filters)
                result.mangas.mapNotNull { manga ->
                    runCatching {
                        val local = networkToLocalManga.await(manga.toDomainManga(sourceId))
                        manga.toSourceFeedItem(local.id)
                    }.getOrNull()
                } to result.hasNextPage
            }
        }.getOrDefault(emptyList<FeedItem>() to false)
    }

    /** Fetches the next page of a Home section without repeating entries already shown. */
    fun loadMoreSection(key: String) {
        if (!isStandalone) {
            loadMoreGlobalSection(key)
            return
        }
        screenModelScope.launchIO {
            val pagination = mutableState.value.sectionPages[key] ?: FeedPagination()
            if (pagination.isLoadingMore || !pagination.hasNextPage) return@launchIO
            mutableState.update { state ->
                state.copy(
                    sectionPages = state.sectionPages + (key to pagination.copy(isLoadingMore = true)),
                )
            }
            val result = when {
                key == SECTION_FILTERED -> if (isAnimeScope) {
                    searchAnimePage(currentAnimeFilters ?: AnimeFilterList(), pendingSearchQuery, pagination.page + 1)
                } else {
                    searchMangaPage(currentMangaFilters ?: FilterList(), pendingSearchQuery, pagination.page + 1)
                }
                key.startsWith(CATEGORY_PREFIX) -> {
                    val name = key.removePrefix(CATEGORY_PREFIX)
                    if (isAnimeScope) {
                        searchAnimeWith(name, pagination.page + 1)
                    } else {
                        searchMangaWith(
                            name,
                            pagination.page + 1,
                        )
                    }
                }
                key == SECTION_RECOMMENDED -> {
                    val page = pagination.page + 1
                    val media = if (isAnimeScope) {
                        safeFeed(true, "SCORE_DESC", page = page)
                    } else {
                        safeFeed(false, "SCORE_DESC", page = page)
                    }
                    matchSuggestions(media) to (media.isNotEmpty() && page < MAX_SUGGESTION_PAGES)
                }
                key == SECTION_TRENDING -> {
                    val page = pagination.page + 1
                    val name = currentTrendingName
                    when {
                        name != null && isAnimeScope -> searchAnimeWith(name, page)
                        name != null -> searchMangaWith(name, page)
                        else -> {
                            val media = if (isAnimeScope) {
                                safeFeed(true, "TRENDING_DESC", page = page)
                            } else {
                                safeFeed(false, "TRENDING_DESC", page = page)
                            }
                            matchSuggestions(media) to (media.isNotEmpty() && page < MAX_SUGGESTION_PAGES)
                        }
                    }
                }
                key == SECTION_RECENT -> if (isAnimeScope) {
                    latestAnimePage(pagination.page + 1)
                } else {
                    latestMangaPage(pagination.page + 1)
                }
                key == SECTION_POPULAR || key == SECTION_ALL -> when {
                    standalonePopularFallback -> if (isAnimeScope) {
                        searchAnimePage(AnimeFilterList(), "", pagination.page + 1)
                    } else {
                        searchMangaPage(FilterList(), "", pagination.page + 1)
                    }
                    standalonePopularUsesSuggestions -> {
                        val page = pagination.page + 1
                        val media = if (isAnimeScope) {
                            safeFeed(true, "POPULARITY_DESC", page = page)
                        } else {
                            safeFeed(false, "POPULARITY_DESC", page = page)
                        }
                        matchSuggestions(media) to (media.isNotEmpty() && page < MAX_SUGGESTION_PAGES)
                    }
                    isAnimeScope -> popularAnimePage(pagination.page + 1)
                    else -> popularMangaPage(pagination.page + 1)
                }
                else -> emptyList<FeedItem>() to false
            }
            val (items, hasNext) = result
            mutableState.update { state ->
                val existing = when {
                    key == SECTION_FILTERED -> state.filteredEntries.orEmpty()
                    key.startsWith(CATEGORY_PREFIX) ->
                        state.categorySections
                            .firstOrNull { categoryKey(it.name) == key }?.items.orEmpty()
                    key == SECTION_TRENDING -> state.trending
                    key == SECTION_RECENT -> state.recent
                    key == SECTION_POPULAR -> state.popular
                    key == SECTION_ALL -> state.allEntries
                    key == SECTION_RECOMMENDED -> state.recommended
                    else -> emptyList()
                }
                val fresh = items.filterNot { item -> existing.any { it.rowKey == item.rowKey } }
                // Keep paginating while cards actually change. AniList rows retry empty pages up
                // to their page cap because a page can contain titles this source doesn't have.
                val keepRetrying = key == SECTION_RECOMMENDED ||
                    ((key == SECTION_POPULAR || key == SECTION_ALL) && standalonePopularUsesSuggestions) ||
                    (key == SECTION_TRENDING && currentTrendingName == null)
                val keepPaging = fresh.isNotEmpty() || (keepRetrying && hasNext)
                val updated = state.copy(
                    sectionPages = state.sectionPages + (
                        key to FeedPagination(pagination.page + 1, keepPaging, false)
                        ),
                )
                when {
                    key == SECTION_FILTERED -> updated.copy(
                        filteredEntries = appendUnique(state.filteredEntries.orEmpty(), items),
                    )
                    key == SECTION_TRENDING -> updated.copy(
                        trending = appendUnique(state.trending, items),
                    )
                    key == SECTION_RECENT -> updated.copy(
                        recent = appendUnique(state.recent, items),
                    )
                    key.startsWith(CATEGORY_PREFIX) -> {
                        val name = key.removePrefix(CATEGORY_PREFIX)
                        updated.copy(
                            categorySections = state.categorySections.map { category ->
                                if (category.name == name) {
                                    category.copy(items = appendUnique(category.items, items))
                                } else {
                                    category
                                }
                            },
                        )
                    }
                    key == SECTION_POPULAR -> updated.copy(
                        popular = appendUnique(state.popular, items),
                    )
                    key == SECTION_ALL -> updated.copy(
                        allEntries = appendUnique(state.allEntries, items),
                    )
                    else -> updated
                }
            }
        }
    }

    private fun appendUnique(
        existing: List<FeedItem>,
        newItems: List<FeedItem>,
    ): List<FeedItem> = (existing + newItems).distinctBy { it.isAnime to (it.localId ?: it.id) }

    /**
     * Converts AniList suggestions into cards backed by real extension entries. Nothing is shown
     * when the title does not match exactly after normalisation (case and signs ignored).
     */
    private suspend fun matchSuggestions(media: List<HomeFeedMedia>): List<FeedItem> {
        val unique = media.distinctBy { normalized(it.title) to it.isAnime }
        if (unique.isEmpty()) return emptyList()
        val semaphore = Semaphore(4)
        return coroutineScope {
            unique.map { suggestion ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            withTimeout(SEARCH_TIMEOUT) { findSourceEntry(suggestion) }
                        }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private suspend fun findSourceEntry(media: HomeFeedMedia): FeedItem? = withIOContext {
        if (media.isAnime) {
            val source = animeSourceManager.get(sourceId) as? AnimeCatalogueSource
                ?: return@withIOContext null
            val page = source.getSearchAnime(1, media.title, source.safeFilterList())
            val match = page.animes.firstOrNull { normalized(it.title) == normalized(media.title) }
                ?: return@withIOContext null
            val local = networkToLocalAnime.await(match.toDomainAnime(sourceId))
            FeedItem(
                id = local.id,
                title = match.title,
                sourceBannerUrl = match.background_url,
                coverUrl = match.thumbnail_url,
                isAnime = true,
                rating = media.rating,
                ratingValue = media.ratingValue,
                synopsis = media.synopsis,
                format = media.format,
                genres = media.genres,
                available = true,
                localId = local.id,
            )
        } else {
            val source = mangaSourceManager.get(sourceId) as? CatalogueSource
                ?: return@withIOContext null
            val page = source.getSearchManga(1, media.title, source.safeFilterList())
            val match = page.mangas.firstOrNull { normalized(it.title) == normalized(media.title) }
                ?: return@withIOContext null
            val local = networkToLocalManga.await(match.toDomainManga(sourceId))
            FeedItem(
                id = local.id,
                title = match.title,
                coverUrl = match.thumbnail_url,
                isAnime = false,
                rating = media.rating,
                ratingValue = media.ratingValue,
                synopsis = media.synopsis,
                format = media.format,
                genres = media.genres,
                available = true,
                localId = local.id,
            )
        }
    }

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        /** Extra rows generated for the host from categories, sources and content formats. */
        val feedRows: List<FeedRow> = emptyList(),
        /** Every category offered by the enabled extensions, including inactive ones. */
        val availableCategories: List<String> = emptyList(),
        /** Categories currently active; only these generate Home rows. */
        val activeCategories: List<String> = emptyList(),
        /** Source kinds with at least one active Home source in the last refresh. */
        val availableKinds: Set<String> = emptySet(),
        val continueVisibleCount: Int = 10,
        val sortMode: HomeFeedSort = HomeFeedSort.NONE,
        val trending: List<FeedItem> = emptyList(),
        val recommended: List<FeedItem> = emptyList(),
        val popular: List<FeedItem> = emptyList(),
        /** Entries from the latest listing of the bundled extension (or each host extension). */
        val recent: List<FeedItem> = emptyList(),
        /** All entries exposed by the bundled extension. */
        val allEntries: List<FeedItem> = emptyList(),
        /** Non-null once the Home's search or filter sheet has been applied; null means no filter. */
        val filteredEntries: List<FeedItem>? = null,
        /** Text currently searched in the standalone Home (for the active-result chip). */
        val searchQuery: String = "",
        /** Source filter auto-selected from the search text, when there was a name match. */
        val activeFilterName: String? = null,
        /** Library members as `anime:<id>` / `manga:<id>`, used to badge feed cards. */
        val libraryKeys: Set<String> = emptySet(),
        val categorySections: List<FeedCategory> = emptyList(),
        /** Page/loading state of each load-more section, keyed by section id. */
        val sectionPages: Map<String, FeedPagination> = emptyMap(),
        /** More feed rows (categories/extensions) are waiting to be loaded while scrolling. */
        val hasPendingRows: Boolean = false,
        val isLoadingMoreRows: Boolean = false,
        val hasTrending: Boolean = false,
        val continueList: List<ContinueItem> = emptyList(),
        val showFeatured: Boolean = true,
        val showContinue: Boolean = true,
        val showRecommended: Boolean = true,
        val showPopular: Boolean = true,
        val autoScrollHero: Boolean = true,
        /** Whether the featured hero may play its trailer preview (muted, shared MPV engine). */
        val heroPreviewEnabled: Boolean = true,
        /** Mobile data is opt-in: previews stay on the cover until the user allows it. */
        val heroPreviewOnMobileData: Boolean = false,
        /** Seconds each featured title stays before the carousel moves on (30, 60 or 120). */
        val heroPreviewRotationSeconds: Int = 60,
        /** Whether the preview plays its audio instead of staying muted. */
        val heroPreviewSound: Boolean = true,
        /** Muted preview of the featured entry, null while there is nothing playable or it is off. */
        val heroPreview: HeroPreview? = null,
        /** Identity of the card the preview is being resolved for (set even while loading). */
        val heroPreviewKey: String? = null,
        val heroPreviewLoading: Boolean = false,
        val onlyAvailable: Boolean = true,
        val itemsPerSection: Int = 10,
    )

    @Immutable
    data class FeedCategory(
        val name: String,
        val items: List<FeedItem>,
        val hasNextPage: Boolean = false,
    )

    @Immutable
    data class FeedPagination(
        val page: Int = 1,
        val hasNextPage: Boolean = false,
        val isLoadingMore: Boolean = false,
    )

    /** One generated horizontal row of the host feed. The UI builds its title from these fields. */
    @Immutable
    data class FeedRow(
        val key: String,
        val kind: String,
        val category: String? = null,
        val format: ContentFormat? = null,
        val sourceId: Long? = null,
        val sourceName: String? = null,
        val sourceLang: String? = null,
        val items: List<FeedItem> = emptyList(),
        val hasNextPage: Boolean = false,
        val isLoadingMore: Boolean = false,
        /** True for the "latest updates" strip of an extension, false for its popular strip. */
        val latest: Boolean = false,
    )

    @Immutable
    data class FeedItem(
        val id: Long,
        val title: String,
        val nativeTitle: String? = null,
        val bannerUrl: String? = null,
        /** Wide artwork returned by the extension (usually the TMDB backdrop). */
        val sourceBannerUrl: String? = null,
        val coverUrl: String?,
        /** Extension cover (usually TMDB-hosted); primary on phones, fallback on large screens. */
        val sourceCoverUrl: String? = null,
        val isAnime: Boolean,
        val rating: String,
        /** Numeric rating for sorting; null for source-only cards without a score. */
        val ratingValue: Double? = null,
        val synopsis: String,
        val format: String,
        val genres: List<String>,
        /** null while the bundled source is still being queried (global feed only). */
        val available: Boolean? = null,
        /** Local database id of the real extension entry; used to open its detail screen. */
        val localId: Long? = null,
        /** Numeric source id when the card came from an extension, so its own catalogue can open. */
        val sourceId: Long? = null,
        /** Source kind of [sourceId], to choose the correct anime/manga/novel screen. */
        val sourceKind: String? = null,
        /** Language of [sourceId], used to label per-language source rows. */
        val sourceLang: String? = null,
        /** Optional format metadata used by the Películas/Series rows and the Ordenar tab. */
        val contentFormats: Set<ContentFormat> = emptySet(),
        val episodeCount: Int? = null,
        val airingAt: Long? = null,
    )

    @Immutable
    data class ContinueItem(
        val id: Long,
        val episodeId: Long?,
        val chapterId: Long?,
        val title: String,
        val subtitle: String,
        val coverUrl: String?,
        val isAnime: Boolean,
        val isNovel: Boolean,
        /** Timestamp used to merge anime, manga and novel into one recency-ordered row. */
        val seenAt: Long = 0L,
    )

    companion object {
        const val SECTION_ALL = "all"
        const val SECTION_TRENDING = "trending"
        const val SECTION_RECENT = "recent"
        const val SECTION_POPULAR = "popular"
        const val SECTION_FILTERED = "filtered"
        const val SECTION_RECOMMENDED = "recommended"
        const val CATEGORY_PREFIX = "category:"

        const val KIND_ANIME = "anime"
        const val KIND_MANGA = "manga"
        const val KIND_NOVEL = "novel"
        val HOST_KINDS = listOf(KIND_ANIME, KIND_MANGA, KIND_NOVEL)

        /** Defaults from the filter dialog; extension categories are appended after them. */
        val DEFAULT_HOST_CATEGORIES = listOf(
            "Acción",
            "Aventura",
            "Comedia",
            "Terror",
            "Ciencia ficción",
            "Romance",
            "Drama",
            "Fantasía",
            "Suspenso",
        )

        const val MAX_HOST_CONTINUE_ENTRIES = 60

        fun categoryKey(name: String) = CATEGORY_PREFIX + name

        const val PAGE_TIMEOUT = 8_000L
        const val SEARCH_TIMEOUT = 8_000L
        const val ANILIST_TIMEOUT = 10_000L
        const val FILTER_TIMEOUT = 2_000L
        private const val SOURCE_INIT_TIMEOUT = 20_000L
        private const val SOURCE_EMPTY_RETRIES = 3
        private const val SOURCE_EMPTY_RETRY_DELAY = 1_500L
        private const val FAST_ROW_TIMEOUT = 5_000L
        private const val FILTER_CONCURRENCY = 12
        private const val MAX_SOURCE_ROWS_PER_KIND = 64
        private const val MAX_LATEST_SOURCE_ROWS_PER_KIND = 32

        /** Initial Home strips: mix of top extension popular/latest rows across all kinds. */
        private const val INITIAL_ROW_BATCH = 6
        private const val INITIAL_CATEGORY_ROWS_PER_KIND = 2
        private const val INITIAL_CATEGORY_SOURCE_ATTEMPTS = 4
        private const val INITIAL_CATEGORY_ATTEMPT_TIMEOUT = 2_500L
        private const val INITIAL_ROW_TIMEOUT = 10_000L
        private const val INITIAL_ROW_CONCURRENCY = 3
        private const val INITIAL_AUTO_LOAD_BATCHES = 2
        private const val DISCOVERY_AUTO_LOAD_BATCHES = 4

        /** Rows loaded per scroll step after the initial batch. */
        private const val PENDING_ROWS_PER_BATCH = 4
        private const val PENDING_ROW_TIMEOUT = 12_000L
        const val MAX_SUGGESTIONS_TO_VALIDATE = 12
        const val VALIDATION_TIMEOUT = 6_000L
        const val SOURCE_SEARCH_TIMEOUT = 5_000L
        const val POPULAR_FALLBACK_COUNT = 20
        const val MIN_ITEMS_PER_SECTION = 3
        const val MAX_ITEMS_PER_SECTION = 20
        const val MAX_RECENT_SOURCES = 3
        const val RECENT_PER_SOURCE = 8
        private const val MAX_SUGGESTION_PAGES = 10
        const val MIN_HERO_ROTATION_SECONDS = 30
        const val MAX_HERO_ROTATION_SECONDS = 120
        val HERO_ROTATION_STEPS = listOf(30, 60, 120)
        const val MAX_PREVIEW_HOSTERS = 6
        private const val MAX_HERO_RETRIES = 5
        private const val MAX_HERO_SOURCES = 4
        private const val EPISODE_REFRESH_COOLDOWN_MS = 10 * 60 * 1_000L
        const val MAX_PREVIEW_VIDEOS = 3
        private const val MAX_CATEGORY_ROWS_PER_KIND = 4
        private const val MAX_ACTIVE_HOST_CATEGORIES = 12
        private const val MAX_SEARCH_SOURCES = 12
        private const val MAX_SEARCH_RESULTS = 60
        private const val MAX_GENRE_SOURCES = 12
        private const val MAX_GENRE_RESULTS = 60
        const val PREVIEW_EPISODE_TIMEOUT = 15_000L
        private const val PREVIEW_HOSTER_TIMEOUT = 12_000L
        private const val HOSTER_STAGGER_MS = 1_200L

        /** Stable identity of a hero card, shared by the model and the carousel. */
        fun heroKey(item: FeedItem): String = "${item.sourceId ?: 0L}:${item.id}:${item.title}"
    }
}

/**
 * Anime and manga/novel database ids come from separate tables and can collide (both can be 1).
 * History can also contain several episodes/chapters of the same entry, so the row key needs the
 * kind and the concrete episode/chapter as well as the entry id.
 */
internal fun StandaloneFeedScreenModel.ContinueItem.feedKey(): String {
    val kind = when {
        isAnime -> "anime"
        isNovel -> "novel"
        else -> "manga"
    }
    return "continue-$kind-$id-${episodeId ?: chapterId ?: 0L}"
}

private val StandaloneFeedScreenModel.FeedItem.rowKey: String
    get() = "$isAnime-${localId ?: id}"

private fun isFormatName(name: String, format: ContentFormat): Boolean = when (format) {
    ContentFormat.MOVIE, ContentFormat.SERIES -> formatForCategory(name) == format
    else -> false
}

private fun SAnime.toSourceFeedItem(
    localId: Long,
    sourceId: Long? = null,
    sourceKind: String? = null,
    sourceLang: String? = null,
) = StandaloneFeedScreenModel.FeedItem(
    id = localId,
    title = title,
    sourceBannerUrl = background_url,
    coverUrl = thumbnail_url,
    isAnime = true,
    rating = "",
    synopsis = description.orEmpty(),
    format = "",
    genres = getGenres().orEmpty(),
    available = true,
    localId = localId,
    sourceId = sourceId,
    sourceKind = sourceKind,
    sourceLang = sourceLang,
)

private fun SManga.toSourceFeedItem(
    localId: Long,
    sourceId: Long? = null,
    sourceKind: String? = null,
    sourceLang: String? = null,
) = StandaloneFeedScreenModel.FeedItem(
    id = localId,
    title = title,
    coverUrl = thumbnail_url,
    isAnime = false,
    rating = "",
    synopsis = description.orEmpty(),
    format = "",
    genres = getGenres().orEmpty(),
    available = true,
    localId = localId,
    sourceId = sourceId,
    sourceKind = sourceKind,
    sourceLang = sourceLang,
)

private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")
private val COMBINING_MARKS = Regex("\\p{M}+")

private fun normalized(title: String): String =
    title.lowercase().replace(NON_ALPHANUMERIC, " ").trim()

/** Accent/case-insensitive category key used for matching source filters and user settings. */
private fun normalizedCategory(name: String): String {
    val decomposed = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD)
    return decomposed.replace(COMBINING_MARKS, "").replace(NON_ALPHANUMERIC, " ").trim()
}

private val CATEGORY_ALIASES = mapOf(
    "accion" to "action",
    "action" to "action",
    "aventura" to "adventure",
    "adventure" to "adventure",
    "comedia" to "comedy",
    "comedy" to "comedy",
    "terror" to "horror",
    "horror" to "horror",
    "miedo" to "horror",
    "ciencia ficcion" to "science fiction",
    "science fiction" to "science fiction",
    "sci fi" to "science fiction",
    "scifi" to "science fiction",
    "romance" to "romance",
    "romantico" to "romance",
    "drama" to "drama",
    "dramatico" to "drama",
    "fantasia" to "fantasy",
    "fantasy" to "fantasy",
    "suspenso" to "thriller",
    "thriller" to "thriller",
    "suspense" to "thriller",
    "misterio" to "mystery",
    "mystery" to "mystery",
    "pelicula" to "movie",
    "peliculas" to "movie",
    "movie" to "movie",
    "movies" to "movie",
    "film" to "movie",
    "films" to "movie",
    "cine" to "movie",
    "serie" to "series",
    "series" to "series",
    "tv" to "series",
    "tv show" to "series",
    "tv shows" to "series",
    "programa" to "series",
    "programas" to "series",
)

private fun canonicalCategory(name: String): String {
    val key = normalizedCategory(name)
    return CATEGORY_ALIASES[key] ?: key
}

private fun formatForCategory(name: String): ContentFormat? = when (canonicalCategory(name)) {
    "movie" -> ContentFormat.MOVIE
    "series" -> ContentFormat.SERIES
    else -> null
}

private fun categoryNamesMatch(left: String, right: String): Boolean =
    left.equals(right, ignoreCase = true) || canonicalCategory(left) == canonicalCategory(right)

private fun orderedHostCategories(names: Collection<String>): List<String> {
    val byCanonical = LinkedHashMap<String, String>()
    names.forEach { name ->
        if (name.isBlank()) return@forEach
        val key = canonicalCategory(name)
        if (!byCanonical.containsKey(key)) byCanonical[key] = name
    }
    return byCanonical.values.toList()
}

/** Active categories explicitly enabled in feed settings, in their saved order. */
private fun orderedEnabledHostCategories(
    savedOrder: List<String>,
    savedEnabled: Set<String>,
): List<String> {
    if (savedEnabled.isEmpty()) return emptyList()
    val enabledByCanonical = LinkedHashMap<String, String>()
    savedEnabled.forEach { name ->
        if (name.isNotBlank()) {
            enabledByCanonical.putIfAbsent(canonicalCategory(name), name)
        }
    }
    val ordered = savedOrder.mapNotNull { name ->
        val key = canonicalCategory(name)
        enabledByCanonical.remove(key)?.let { name }
    }
    return orderedHostCategories(ordered + enabledByCanonical.values)
}

private fun isTrendingName(name: String): Boolean {
    val value = normalizedCategory(name)
    return value.contains("trend") || value.contains("tendenc")
}

/** Matches the "recent"/"latest"/"new" filters extensions expose for freshly added titles. */
private fun isRecentName(name: String): Boolean {
    val value = normalizedCategory(name)
    return listOf("recent", "recient", "latest", "ultim", "nuev", "new", "estren")
        .any { it in value }
}

private fun AnimeCatalogueSource.safeFilterList(): AnimeFilterList = try {
    getFilterList()
} catch (e: Throwable) {
    logcat(LogPriority.ERROR, e) { "Failed to build filters for source $name ($id)" }
    AnimeFilterList()
}

private fun CatalogueSource.safeFilterList(): FilterList = try {
    getFilterList()
} catch (e: Throwable) {
    logcat(LogPriority.ERROR, e) { "Failed to build filters for source $name ($id)" }
    FilterList()
}

private fun animeTrendingFilterName(source: AnimeCatalogueSource): String? =
    source.safeFilterList().firstOrNull { filter ->
        isTrendingName(filter.name) && (filter is AnimeFilter.Sort || filter is AnimeFilter.Select<*>)
    }?.name

private fun mangaTrendingFilterName(source: CatalogueSource): String? =
    source.safeFilterList().firstOrNull { filter ->
        isTrendingName(filter.name) && (filter is Filter.Sort || filter is Filter.Select<*>)
    }?.name

private fun applyAnimeNamedFilter(filters: AnimeFilterList, name: String): Boolean =
    applyAnimeCategory(filters, name) || applyAnimeTrending(filters, name)

private fun applyMangaNamedFilter(filters: FilterList, name: String): Boolean =
    applyMangaCategory(filters, name) || applyMangaTrending(filters, name)

/** Adds a filter name/value as a Home category, excluding pseudo-filters and trend/recent. */
private fun MutableList<String>.addDiscoveredCategory(name: String) {
    if (name.isNotBlank() &&
        !isTrendingName(name) &&
        !isRecentName(name) &&
        !isPseudoFilterName(name)
    ) {
        add(name)
    }
}

/** Some extensions use a Select for genres; other Selects are year/status/sort controls. */
private fun isGenreFilterName(name: String): Boolean {
    val value = normalizedCategory(name)
    return listOf(
        "genero",
        "genre",
        "categoria",
        "category",
        "tags",
        "tag",
        "demografia",
    ).any { it in value }
}

/** Filter names/values that are controls, not genres. */
private fun isPseudoFilterName(name: String): Boolean {
    val value = normalizedCategory(name)
    return listOf(
        "buscar",
        "search",
        "exact",
        "orden",
        "sort",
        "filtro",
        "filter",
        "ano",
        "year",
        "estado",
        "status",
        "temporada",
        "season",
        "todos",
        "todas",
        "all",
        "any",
        "ninguno",
        "ninguna",
        "none",
    ).any { it in value }
}

private data class SourceFilterInfo(
    val categories: List<String>,
    val formatOptions: Map<ContentFormat, String>,
)

private fun animeFilterInfo(source: AnimeCatalogueSource): SourceFilterInfo {
    val categories = mutableListOf<String>()
    val formatOptions = mutableMapOf<ContentFormat, String>()
    fun addFormatOptions(values: Collection<*>) {
        values.forEach { value ->
            if (value is String) {
                HomeFeedFormatMetadata.detect(null, listOf(value), "")
                    .filter { it == ContentFormat.MOVIE || it == ContentFormat.SERIES }
                    .forEach { format -> formatOptions.putIfAbsent(format, value) }
            }
        }
    }
    fun addSelectOptions(name: String, values: Array<*>) {
        if (isGenreFilterName(name)) {
            values.forEach { value -> if (value is String) categories.addDiscoveredCategory(value) }
        }
        addFormatOptions(values.toList())
    }
    source.safeFilterList().forEach { filter ->
        when (filter) {
            is AnimeFilter.Group<*> -> filter.state.forEach { child ->
                when (child) {
                    is AnimeFilter.Select<*> -> addSelectOptions(child.name, child.values)
                    is AnimeFilter<*> -> {
                        val name = child.name
                        if (name.isNotBlank() &&
                            child !is AnimeFilter.Header &&
                            child !is AnimeFilter.Separator
                        ) {
                            categories.addDiscoveredCategory(name)
                            addFormatOptions(listOf(name))
                        }
                    }
                }
            }
            is AnimeFilter.Select<*> -> addSelectOptions(filter.name, filter.values)
            is AnimeFilter.TriState, is AnimeFilter.CheckBox -> {
                categories.addDiscoveredCategory(filter.name)
                addFormatOptions(listOf(filter.name))
            }
            else -> Unit
        }
    }
    return SourceFilterInfo(categories.distinct(), formatOptions)
}

private fun mangaFilterInfo(source: CatalogueSource): SourceFilterInfo {
    val categories = mutableListOf<String>()
    val formatOptions = mutableMapOf<ContentFormat, String>()
    fun addFormatOptions(values: Collection<*>) {
        values.forEach { value ->
            if (value is String) {
                HomeFeedFormatMetadata.detect(null, listOf(value), "")
                    .filter { it == ContentFormat.MOVIE || it == ContentFormat.SERIES }
                    .forEach { format -> formatOptions.putIfAbsent(format, value) }
            }
        }
    }
    fun addSelectOptions(name: String, values: Array<*>) {
        if (isGenreFilterName(name)) {
            values.forEach { value -> if (value is String) categories.addDiscoveredCategory(value) }
        }
        addFormatOptions(values.toList())
    }
    source.safeFilterList().forEach { filter ->
        when (filter) {
            is Filter.Group<*> -> filter.state.forEach { child ->
                when (child) {
                    is Filter.Select<*> -> addSelectOptions(child.name, child.values)
                    is Filter<*> -> {
                        val name = child.name
                        if (name.isNotBlank() &&
                            child !is Filter.Header &&
                            child !is Filter.Separator
                        ) {
                            categories.addDiscoveredCategory(name)
                            addFormatOptions(listOf(name))
                        }
                    }
                }
            }
            is Filter.Select<*> -> addSelectOptions(filter.name, filter.values)
            is Filter.TriState, is Filter.CheckBox -> {
                categories.addDiscoveredCategory(filter.name)
                addFormatOptions(listOf(filter.name))
            }
            else -> Unit
        }
    }
    return SourceFilterInfo(categories.distinct(), formatOptions)
}

private fun animeCategoryNames(source: AnimeCatalogueSource): List<String> = buildList {
    source.safeFilterList().forEach { filter ->
        when (filter) {
            is AnimeFilter.Group<*> -> filter.state.forEach { child ->
                when (child) {
                    is AnimeFilter.Select<*> -> {
                        if (isGenreFilterName(child.name)) {
                            child.values.forEach { value ->
                                if (value is String) addDiscoveredCategory(value)
                            }
                        }
                    }
                    is AnimeFilter<*> -> {
                        val name = child.name
                        if (name.isNotBlank() &&
                            child !is AnimeFilter.Header &&
                            child !is AnimeFilter.Separator
                        ) {
                            addDiscoveredCategory(name)
                        }
                    }
                }
            }
            is AnimeFilter.Select<*> -> {
                if (isGenreFilterName(filter.name)) {
                    filter.values.forEach { value ->
                        if (value is String) addDiscoveredCategory(value)
                    }
                }
            }
            is AnimeFilter.TriState, is AnimeFilter.CheckBox -> {
                addDiscoveredCategory(filter.name)
            }
            else -> Unit
        }
    }
}.distinct()

private fun mangaCategoryNames(source: CatalogueSource): List<String> = buildList {
    source.safeFilterList().forEach { filter ->
        when (filter) {
            is Filter.Group<*> -> filter.state.forEach { child ->
                when (child) {
                    is Filter.Select<*> -> {
                        if (isGenreFilterName(child.name)) {
                            child.values.forEach { value ->
                                if (value is String) addDiscoveredCategory(value)
                            }
                        }
                    }
                    is Filter<*> -> {
                        val name = child.name
                        if (name.isNotBlank() &&
                            child !is Filter.Header &&
                            child !is Filter.Separator
                        ) {
                            addDiscoveredCategory(name)
                        }
                    }
                }
            }
            is Filter.Select<*> -> {
                if (isGenreFilterName(filter.name)) {
                    filter.values.forEach { value ->
                        if (value is String) addDiscoveredCategory(value)
                    }
                }
            }
            is Filter.TriState, is Filter.CheckBox -> {
                addDiscoveredCategory(filter.name)
            }
            else -> Unit
        }
    }
}.distinct()

private fun AnimeFilter.Select<*>.selectOption(name: String): Boolean {
    val index = values.indexOfFirst { it is String && categoryNamesMatch(it, name) }
    if (index < 0) return false
    state = index
    return true
}

private fun Filter.Select<*>.selectOption(name: String): Boolean {
    val index = values.indexOfFirst { it is String && categoryNamesMatch(it, name) }
    if (index < 0) return false
    state = index
    return true
}

private fun applyAnimeCategory(filters: AnimeFilterList, name: String): Boolean {
    filters.forEach { filter ->
        when (filter) {
            is AnimeFilter.Group<*> -> filter.state.forEach { child ->
                when (child) {
                    is AnimeFilter.Select<*> -> if (child.selectOption(name)) return true
                    is AnimeFilter<*> -> if (categoryNamesMatch(child.name, name)) {
                        when (child) {
                            is AnimeFilter.TriState -> child.state = AnimeFilter.TriState.STATE_INCLUDE
                            is AnimeFilter.CheckBox -> child.state = true
                            else -> Unit
                        }
                        return true
                    }
                }
            }
            is AnimeFilter.Select<*> -> if (filter.selectOption(name)) return true
            is AnimeFilter.TriState -> if (categoryNamesMatch(filter.name, name)) {
                filter.state = AnimeFilter.TriState.STATE_INCLUDE
                return true
            }
            is AnimeFilter.CheckBox -> if (categoryNamesMatch(filter.name, name)) {
                filter.state = true
                return true
            }
            else -> Unit
        }
    }
    return false
}

private fun applyMangaCategory(filters: FilterList, name: String): Boolean {
    filters.forEach { filter ->
        when (filter) {
            is Filter.Group<*> -> filter.state.forEach { child ->
                when (child) {
                    is Filter.Select<*> -> if (child.selectOption(name)) return true
                    is Filter<*> -> if (categoryNamesMatch(child.name, name)) {
                        when (child) {
                            is Filter.TriState -> child.state = Filter.TriState.STATE_INCLUDE
                            is Filter.CheckBox -> child.state = true
                            else -> Unit
                        }
                        return true
                    }
                }
            }
            is Filter.Select<*> -> if (filter.selectOption(name)) return true
            is Filter.TriState -> if (categoryNamesMatch(filter.name, name)) {
                filter.state = Filter.TriState.STATE_INCLUDE
                return true
            }
            is Filter.CheckBox -> if (categoryNamesMatch(filter.name, name)) {
                filter.state = true
                return true
            }
            else -> Unit
        }
    }
    return false
}

/** Undoes the filter automatically selected for a previous search query. */
private fun clearAnimeCategory(filters: AnimeFilterList, name: String) {
    filters.forEach { filter ->
        when (filter) {
            is AnimeFilter.Group<*> -> filter.state.forEach { child ->
                if (child is AnimeFilter<*> && child.name.equals(name, ignoreCase = true)) {
                    when (child) {
                        is AnimeFilter.TriState -> child.state = AnimeFilter.TriState.STATE_IGNORE
                        is AnimeFilter.CheckBox -> child.state = false
                        else -> Unit
                    }
                }
            }
            is AnimeFilter.TriState -> if (filter.name.equals(name, ignoreCase = true)) {
                filter.state = AnimeFilter.TriState.STATE_IGNORE
            }
            is AnimeFilter.CheckBox -> if (filter.name.equals(name, ignoreCase = true)) {
                filter.state = false
            }
            else -> Unit
        }
    }
}

/** Undoes the filter automatically selected for a previous search query. */
private fun clearMangaCategory(filters: FilterList, name: String) {
    filters.forEach { filter ->
        when (filter) {
            is Filter.Group<*> -> filter.state.forEach { child ->
                if (child is Filter<*> && child.name.equals(name, ignoreCase = true)) {
                    when (child) {
                        is Filter.TriState -> child.state = Filter.TriState.STATE_IGNORE
                        is Filter.CheckBox -> child.state = false
                        else -> Unit
                    }
                }
            }
            is Filter.TriState -> if (filter.name.equals(name, ignoreCase = true)) {
                filter.state = Filter.TriState.STATE_IGNORE
            }
            is Filter.CheckBox -> if (filter.name.equals(name, ignoreCase = true)) {
                filter.state = false
            }
            else -> Unit
        }
    }
}

private fun applyAnimeTrending(filters: AnimeFilterList, name: String): Boolean {
    val filter = filters.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return false
    return when (filter) {
        is AnimeFilter.Sort -> {
            val index = filter.values.indexOfFirst {
                isTrendingName(it) || isRecentName(it) || it.equals(name, ignoreCase = true)
            }
            filter.state = AnimeFilter.Sort.Selection(
                index = if (index >= 0) index else 0,
                ascending = false,
            )
            true
        }
        is AnimeFilter.Select<*> -> {
            val index = filter.values.indexOfFirst {
                val value = it.toString()
                isTrendingName(value) || isRecentName(value) || value.equals(name, ignoreCase = true)
            }
            filter.state = if (index >= 0) index else 0
            true
        }
        else -> false
    }
}

private fun applyMangaTrending(filters: FilterList, name: String): Boolean {
    val filter = filters.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return false
    return when (filter) {
        is Filter.Sort -> {
            val index = filter.values.indexOfFirst {
                isTrendingName(it) || isRecentName(it) || it.equals(name, ignoreCase = true)
            }
            filter.state = Filter.Sort.Selection(
                index = if (index >= 0) index else 0,
                ascending = false,
            )
            true
        }
        is Filter.Select<*> -> {
            val index = filter.values.indexOfFirst {
                val value = it.toString()
                isTrendingName(value) || isRecentName(value) || value.equals(name, ignoreCase = true)
            }
            filter.state = if (index >= 0) index else 0
            true
        }
        else -> false
    }
}
