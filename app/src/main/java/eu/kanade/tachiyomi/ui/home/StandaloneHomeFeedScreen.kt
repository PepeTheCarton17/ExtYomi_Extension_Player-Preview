package eu.kanade.tachiyomi.ui.home

import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.ContentFormat
import eu.kanade.domain.ui.model.HomeFeedSort
import eu.kanade.domain.ui.model.HomeFeedStyle
import eu.kanade.presentation.browse.InLibraryBadge
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.browse.BrowseTab
import eu.kanade.tachiyomi.ui.browse.anime.source.browse.BrowseAnimeSourceScreen
import eu.kanade.tachiyomi.ui.browse.anime.source.globalsearch.GlobalAnimeSearchScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.browse.BrowseMangaSourceScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.globalsearch.GlobalMangaSearchScreen
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.LocaleHelper
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.networkStateFlow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.LocalNavigationBarPadding
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.random.Random
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceState

internal enum class FeedFormat {
    ALL,
    ANIME,
    MANGA,
    NOVEL,
    MOVIE,
    SERIES,
    POPULAR,
    RECENT,
}

/** The Home search icon follows the selected format instead of always opening manga search. */
internal fun FeedFormat.usesAnimeSearch(): Boolean =
    this == FeedFormat.ANIME || this == FeedFormat.MOVIE || this == FeedFormat.SERIES

internal fun FeedFormat.toNekoyomiSearchType(): NekoyomiSearchType = when (this) {
    FeedFormat.ANIME, FeedFormat.MOVIE, FeedFormat.SERIES -> NekoyomiSearchType.ANIME
    FeedFormat.MANGA -> NekoyomiSearchType.MANGA
    FeedFormat.NOVEL -> NekoyomiSearchType.NOVEL
    FeedFormat.ALL, FeedFormat.POPULAR, FeedFormat.RECENT -> NekoyomiSearchType.ANIME
}

internal fun StandaloneFeedScreenModel.FeedItem.matches(format: FeedFormat): Boolean = when (format) {
    FeedFormat.ALL -> true
    FeedFormat.ANIME -> isAnime
    FeedFormat.MANGA -> !isAnime && !isNovelItem
    FeedFormat.NOVEL -> isNovelItem
    FeedFormat.MOVIE ->
        ContentFormat.MOVIE in contentFormats ||
            this.format.equals("MOVIE", ignoreCase = true)
    FeedFormat.SERIES ->
        ContentFormat.SERIES in contentFormats ||
            this.format.equals("TV", ignoreCase = true) ||
            this.format.equals("TV_SHORT", ignoreCase = true) ||
            this.format.equals("ONA", ignoreCase = true)
    // Popular and Recent show extension rows sourced from the active Home extensions.
    FeedFormat.POPULAR, FeedFormat.RECENT -> true
}

private val StandaloneFeedScreenModel.FeedItem.isNovelItem: Boolean
    get() = sourceKind == StandaloneFeedScreenModel.KIND_NOVEL ||
        ContentFormat.WEBNOVEL in contentFormats ||
        ContentFormat.LIGHT_NOVEL in contentFormats

/** Extension rows shown by the Popular and Recent tabs. */
internal fun StandaloneFeedScreenModel.FeedRow.matchesFormat(format: FeedFormat): Boolean = when (format) {
    FeedFormat.RECENT -> latest
    FeedFormat.POPULAR -> key.startsWith("source:")
    else -> true
}

/** Whether the selected kind tab has at least one active source to load rows from. */
internal fun formatHasActiveSources(
    state: StandaloneFeedScreenModel.State,
    format: FeedFormat,
): Boolean = when (format) {
    FeedFormat.ANIME -> state.availableKinds.isEmpty() || StandaloneFeedScreenModel.KIND_ANIME in state.availableKinds
    FeedFormat.MANGA -> state.availableKinds.isEmpty() || StandaloneFeedScreenModel.KIND_MANGA in state.availableKinds
    FeedFormat.NOVEL -> state.availableKinds.isEmpty() || StandaloneFeedScreenModel.KIND_NOVEL in state.availableKinds
    else -> true
}

internal fun StandaloneFeedScreenModel.ContinueItem.matches(format: FeedFormat): Boolean = when (format) {
    FeedFormat.ALL -> true
    FeedFormat.ANIME -> isAnime
    FeedFormat.MANGA -> !isAnime && !isNovel
    FeedFormat.NOVEL -> isNovel
    // A history entry has no published format/date, so it is hidden in those format chips.
    else -> false
}

/** Text tabs shared by the classic and Nekoyomi Home presentations. */
@Composable
internal fun FormatTabs(
    selected: FeedFormat,
    onSelect: (FeedFormat) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .nestedScroll(StripNestedScroll)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        FeedFormat.entries.forEach { format ->
            val active = format == selected
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onSelect(format) },
            ) {
                Text(
                    text = formatLabel(format),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                Box(
                    modifier = Modifier
                        .width(if (active) 26.dp else 0.dp)
                        .height(2.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
        }
    }
}

@Composable
internal fun formatLabel(format: FeedFormat): String = when (format) {
    FeedFormat.ALL -> stringResource(MR.strings.standalone_feed_all)
    FeedFormat.ANIME -> stringResource(AYMR.strings.label_anime)
    FeedFormat.MANGA -> stringResource(AYMR.strings.label_manga)
    FeedFormat.NOVEL -> stringResource(AYMR.strings.label_novel)
    FeedFormat.MOVIE -> stringResource(MR.strings.standalone_feed_movies)
    FeedFormat.SERIES -> stringResource(MR.strings.standalone_feed_series)
    FeedFormat.POPULAR -> stringResource(MR.strings.standalone_feed_popular)
    FeedFormat.RECENT -> stringResource(MR.strings.standalone_feed_recent)
}

/**
 * Wide artwork for the hero: AniList banner on large screens, extension/TMDB backdrop on
 * phones; the other banner is the fallback, and the poster is the last resort.
 */
private fun heroBannerUrl(
    item: StandaloneFeedScreenModel.FeedItem,
    wide: Boolean,
): String? = if (wide) {
    item.bannerUrl ?: item.sourceBannerUrl ?: item.coverUrl ?: item.sourceCoverUrl
} else {
    item.sourceBannerUrl ?: item.bannerUrl ?: item.sourceCoverUrl ?: item.coverUrl
}

/** Left-to-right fade over the full cover; both-edge fade while the player is active. */
@Composable
private fun HeroCoverGradient(
    videoVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(
            if (videoVisible) {
                // Active split layout: fade the banner on both its outer left edge and at the
                // right edge where it meets the player, leaving the artwork clear in the middle.
                Brush.horizontalGradient(
                    0f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.90f),
                    0.22f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f),
                    0.48f to Color.Transparent,
                    0.76f to Color.Transparent,
                    1f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.92f),
                )
            } else {
                Brush.horizontalGradient(
                    0f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.92f),
                    0.42f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.62f),
                    0.78f to Color.Transparent,
                )
            },
        ),
    )
}

internal fun homeFeedComparator(sort: HomeFeedSort): Comparator<StandaloneFeedScreenModel.FeedItem> =
    when (sort) {
        HomeFeedSort.NONE -> Comparator { _, _ -> 0 }
        HomeFeedSort.ALPHABETICAL -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        HomeFeedSort.EPISODE_COUNT -> compareByDescending<StandaloneFeedScreenModel.FeedItem> {
            it.episodeCount ?: Int.MIN_VALUE
        }
        HomeFeedSort.AIRING_DATE -> compareByDescending<StandaloneFeedScreenModel.FeedItem> {
            it.airingAt ?: Long.MIN_VALUE
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StandaloneHomeFeedScreen(
    screen: Screen,
    screenModel: StandaloneFeedScreenModel,
    modifier: Modifier = Modifier,
    requestSettings: Boolean = false,
    onSettingsHandled: () -> Unit = {},
    isExplore: Boolean = false,
    searchQuery: String? = null,
    onSearchQueryChange: (String?) -> Unit = {},
    searchExtensions: Boolean = false,
    onSearchExtensionsChange: (Boolean) -> Unit = {},
    searchNonce: Int = 0,
) {
    // A generated app has one bundled extension: its Home is catalogue-backed and never shows the
    // global, multi-source feed. It has its own filter icon and extension settings action.
    if (StandaloneScope.isActive) {
        StandaloneLocalHomeFeedScreen(
            screen = screen,
            screenModel = screenModel,
            modifier = modifier,
            requestSettings = requestSettings,
            onSettingsHandled = onSettingsHandled,
        )
        return
    }

    val state by screenModel.state.collectAsState()
    val navigator = LocalNavigator.currentOrThrow
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val homeFeedStyle by remember { Injekt.get<UiPreferences>() }.homeFeedStyle().collectPreferenceState()
    var selectedFormat by remember { mutableStateOf(FeedFormat.ALL) }
    var showSettings by remember { mutableStateOf(false) }
    // Sections toggled to the same catalogue-style vertical grid used by the standalone apps.
    var gridSections by remember { mutableStateOf(emptySet<String>()) }
    // One section can be expanded in-place to a full-screen vertical catalogue view.
    var fullScreenSection by remember { mutableStateOf<String?>(null) }
    // Back undoes the last section turned into a vertical strip before leaving the Home.
    var lastGridSection by remember { mutableStateOf<String?>(null) }

    fun toggleSectionView(sectionKey: String) {
        gridSections = if (sectionKey in gridSections) {
            if (lastGridSection == sectionKey) lastGridSection = null
            gridSections - sectionKey
        } else {
            lastGridSection = sectionKey
            gridSections + sectionKey
        }
    }

    // Search is an in-place state, not a screen: back must clear it instead of leaving Home.
    BackHandler(
        enabled = searchQuery != null && fullScreenSection == null && gridSections.isEmpty(),
    ) {
        onSearchExtensionsChange(false)
        onSearchQueryChange(null)
    }
    BackHandler(enabled = fullScreenSection != null) {
        fullScreenSection = null
    }
    BackHandler(enabled = fullScreenSection == null && gridSections.isNotEmpty()) {
        val key = lastGridSection ?: gridSections.last()
        gridSections = gridSections - key
        lastGridSection = null
    }

    fun toggleFullScreenSection(sectionKey: String) {
        fullScreenSection = if (fullScreenSection == sectionKey) null else sectionKey
    }

    // Re-selecting the Home tab opens the feed settings, as in Animetail.
    LaunchedEffect(requestSettings) {
        if (requestSettings) {
            showSettings = true
            onSettingsHandled()
        }
    }

    val extensionFilter = StandaloneScope.extensionPkg.ifBlank { null }
    val feedListState = rememberLazyListState()
    // Kept outside the LazyColumn item so it survives the hero being disposed while scrolling.
    val heroResumeState = remember { HeroResumeState() }

    // Hero previews: only with the setting on, on an unmetered network unless the user opted in,
    // and never while the real player exists (foreground or PiP) because libmpv is process-wide.
    val networkState by remember(context) { context.networkStateFlow() }
        .collectAsState(initial = remember(context) { context.activeNetworkState() })
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumeTick by remember { mutableIntStateOf(0) }
    // The player can disappear while Home stays resumed (PiP closed), so re-check it periodically.
    var playerCheckTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        var lastPlayerRunning = PlayerActivity.playerRunning
        while (true) {
            delay(5_000)
            val running = PlayerActivity.playerRunning
            if (running != lastPlayerRunning) {
                lastPlayerRunning = running
                playerCheckTick++
            }
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumeTick++
                // Leaving the Home (player, another app, screen off) releases libmpv at once.
                Lifecycle.Event.ON_PAUSE -> screenModel.stopHeroPreview()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val heroPreviewAllowed = remember(
        state.heroPreviewEnabled,
        state.heroPreviewOnMobileData,
        networkState.isUnmetered,
        networkState.isCellular,
        resumeTick,
        playerCheckTick,
    ) {
        state.heroPreviewEnabled &&
            // Only mobile data needs the explicit opt-in; Wi-Fi, Ethernet, WSA and VPN setups play.
            (networkState.isUnmetered || !networkState.isCellular || state.heroPreviewOnMobileData) &&
            !PlayerActivity.playerRunning
    }
    LaunchedEffect(heroPreviewAllowed, networkState.isUnmetered, networkState.isCellular) {
        logcat(LogPriority.ERROR) {
            "HomeDiag: previews allowed=$heroPreviewAllowed " +
                "(enabled=${state.heroPreviewEnabled}, mobileDataOk=${state.heroPreviewOnMobileData}, " +
                "unmetered=${networkState.isUnmetered}, cellular=${networkState.isCellular}, " +
                "playerRunning=${PlayerActivity.playerRunning})"
        }
    }

    val onFeedItemClick: (StandaloneFeedScreenModel.FeedItem) -> Unit = { item ->
        // Opening any entry leaves the hero behind: release libmpv before navigating.
        screenModel.stopHeroPreview()
        val localId = item.localId
        val isAnimeEntry = item.isAnime || item.sourceKind == StandaloneFeedScreenModel.KIND_ANIME
        when {
            // The feed already knows the database entry: open its details straight away.
            localId != null && isAnimeEntry -> navigator.push(AnimeScreen(localId))
            localId != null -> navigator.push(MangaScreen(localId))
            else -> scope.launch {
                // Suggestions are only resolved by title; resolve against the Home source priority
                // so the click opens a real extension entry instead of a global search.
                val resolved = runCatching { screenModel.resolveFeedEntry(item) }.getOrNull()
                if (resolved != null) {
                    if (resolved.isAnime) {
                        navigator.push(AnimeScreen(resolved.id))
                    } else {
                        navigator.push(MangaScreen(resolved.id))
                    }
                    return@launch
                }
                val sourceId = item.sourceId
                when {
                    // A card generated from an extension must open that exact source/language variant.
                    sourceId != null && isAnimeEntry ->
                        navigator.push(BrowseAnimeSourceScreen(sourceId, item.title))
                    sourceId != null ->
                        navigator.push(BrowseMangaSourceScreen(sourceId, item.title))
                    item.isAnime -> navigator.push(GlobalAnimeSearchScreen(item.title, extensionFilter))
                    else -> navigator.push(
                        GlobalMangaSearchScreen(
                            searchQuery = item.title,
                            extensionFilter = extensionFilter,
                            novelOnly = item.sourceKind == StandaloneFeedScreenModel.KIND_NOVEL,
                        ),
                    )
                }
            }
        }
    }

    val onContinueClick: (StandaloneFeedScreenModel.ContinueItem) -> Unit = { item ->
        screenModel.stopHeroPreview()
        val episodeId = item.episodeId
        val chapterId = item.chapterId
        when {
            item.isAnime && episodeId != null -> scope.launch {
                releaseHeroBeforePlayer()
                MainActivity.startPlayerActivity(context, item.id, episodeId, false)
            }
            !item.isAnime && chapterId != null -> {
                context.startActivity(ReaderActivity.newIntent(context, item.id, chapterId))
            }
            item.isAnime -> navigator.push(GlobalAnimeSearchScreen(item.title, extensionFilter))
            else -> navigator.push(
                GlobalMangaSearchScreen(
                    searchQuery = item.title,
                    extensionFilter = extensionFilter,
                    novelOnly = item.isNovel,
                ),
            )
        }
    }

    val onHeroLongPress: (StandaloneFeedScreenModel.FeedItem, Long?, StandaloneFeedScreenModel.HeroPreview?) -> Unit =
        { item, positionMs, handedPreview ->
            scope.launch {
                // If the hero already resolved this card, hand its hoster list to the player: it starts
                // at the same second without loading servers again. The preview is passed explicitly
                // because the callers clear the state before opening the player.
                val resolved = handedPreview?.takeIf {
                    it.key == StandaloneFeedScreenModel.heroKey(item) && it.hosters.isNotEmpty()
                }
                if (resolved != null) {
                    releaseHeroBeforePlayer()
                    MainActivity.startPlayerActivity(
                        context = context,
                        animeId = resolved.animeId,
                        episodeId = resolved.episodeId,
                        extPlayer = false,
                        hosterIndex = resolved.hosterIndex,
                        videoIndex = resolved.videoIndex,
                        hosterList = resolved.hosters,
                        position = positionMs ?: (resolved.startSeconds * 1_000L),
                    )
                    return@launch
                }
                // Otherwise resolve against the Home source priority and open the episode they left.
                val playable = runCatching { screenModel.resolvePlayableEpisode(item) }.getOrNull()
                if (playable != null) {
                    releaseHeroBeforePlayer()
                    MainActivity.startPlayerActivity(context, playable.first, playable.second, false)
                } else {
                    onFeedItemClick(item)
                }
            }
        }

    val onSearch: () -> Unit = {
        // Start in fuzzy mode; the explicit Search action switches to extension search.
        onSearchExtensionsChange(false)
        onSearchQueryChange("")
    }

    LaunchedEffect(searchQuery) {
        if (searchQuery == null) onSearchExtensionsChange(false)
    }

    if (showSettings) {
        HostFeedSettingsDialog(
            state = state,
            onDismiss = { showSettings = false },
            onToggleFeatured = screenModel::toggleFeatured,
            onToggleContinue = screenModel::toggleContinue,
            onToggleRecommended = screenModel::toggleRecommended,
            onTogglePopular = screenModel::togglePopular,
            onToggleAutoScrollHero = screenModel::toggleAutoScrollHero,
            onToggleHeroPreview = screenModel::toggleHeroPreview,
            onToggleHeroPreviewMobileData = screenModel::toggleHeroPreviewMobileData,
            onToggleHeroPreviewSound = screenModel::toggleHeroPreviewSound,
            onSetHeroPreviewRotationSeconds = screenModel::setHeroPreviewRotationSeconds,
            onSetItemsPerSection = screenModel::setItemsPerSection,
            onEnabledCategoriesChanged = screenModel::setEnabledCategories,
            onCategoryOrderChanged = screenModel::setCategoryOrder,
            onSortChanged = screenModel::setSortMode,
            onSourcesChanged = screenModel::onSourcePreferencesChanged,
        )
    }

    if (searchQuery != null && searchExtensions) {
        val extensionSearchContent: @Composable () -> Unit = {
            NekoyomiInlineSearchContent(
                screen = screen,
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                initialType = selectedFormat.toNekoyomiSearchType(),
                isExplore = true,
                searchNonce = searchNonce,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Nekoyomi Explore uses the shared TabbedScreen bar; every other case draws it here.
        if (!isExplore || homeFeedStyle != HomeFeedStyle.NEKOYOMI) {
            Column(modifier = modifier.fillMaxSize()) {
                SearchToolbar(
                    searchQuery = searchQuery,
                    onChangeSearchQuery = onSearchQueryChange,
                    navigateUp = {
                        onSearchExtensionsChange(false)
                        onSearchQueryChange(null)
                    },
                    titleContent = {},
                    searchEnabled = true,
                    showHideKeyboardAction = true,
                )
                Box(modifier = Modifier.weight(1f)) {
                    extensionSearchContent()
                }
            }
        } else {
            extensionSearchContent()
        }
        return
    }

    if (homeFeedStyle == HomeFeedStyle.NEKOYOMI) {
        NekoyomiHomeFeedScreen(
            state = state,
            selectedFormat = selectedFormat,
            onFormatSelected = { selectedFormat = it },
            onItemClick = onFeedItemClick,
            onContinueClick = onContinueClick,
            onHeroLongClick = onHeroLongPress,
            onSearch = onSearch,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            showSearchToolbar = !isExplore,
            searchExtensions = searchExtensions,
            onSearchExtensionsChange = onSearchExtensionsChange,
            onOpenSettings = { showSettings = true },
            heroPreviewAllowed = heroPreviewAllowed,
            resumeTick = resumeTick,
            heroResumeState = heroResumeState,
            onRequestPreview = { item -> screenModel.prepareHeroPreview(item, heroPreviewAllowed) },
            onStopPreview = screenModel::stopHeroPreview,
            onRetryPreview = { item -> screenModel.retryHeroPreview(item, heroPreviewAllowed) },
            onRefresh = screenModel::refresh,
            onLoadMoreSection = screenModel::loadMoreSection,
            onLoadMoreContinue = screenModel::loadMoreContinue,
            onLoadNextPage = screenModel::loadNextPage,
            onBrowse = { navigator.push(BrowseTab) },
            onOpenGenre = { genre -> navigator.push(NekoyomiGenreScreen(genre, screenModel)) },
            libraryKeys = state.libraryKeys,
            navBarPadding = LocalNavigationBarPadding.current,
            isExplore = isExplore,
            modifier = modifier,
        )
        return
    }

    Scaffold(
        topBar = {
            when {
                searchQuery != null -> SearchToolbar(
                    searchQuery = searchQuery,
                    onChangeSearchQuery = onSearchQueryChange,
                    navigateUp = {
                        onSearchExtensionsChange(false)
                        onSearchQueryChange(null)
                    },
                    titleContent = {},
                    searchEnabled = true,
                    onSearch = { onSearchExtensionsChange(true) },
                )
                else -> TopAppBar(
                    title = {
                        Text(
                            text = stringResource(MR.strings.standalone_feed_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                    actions = {
                        IconButton(onClick = onSearch) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = stringResource(MR.strings.action_search),
                            )
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = stringResource(MR.strings.standalone_feed_settings),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            }
        },
    ) { padding ->
        PullRefresh(
            refreshing = state.isRefreshing,
            enabled = true,
            onRefresh = screenModel::refresh,
            indicatorPadding = padding,
        ) {
            if (state.isLoading) {
                LoadingScreen(
                    modifier = modifier
                        .fillMaxSize()
                        .padding(padding),
                )
                return@PullRefresh
            }

            val visible = remember(
                state.trending,
                state.recommended,
                state.popular,
                state.recent,
                state.continueList,
                selectedFormat,
                state.sortMode,
                state.continueVisibleCount,
                searchQuery,
            ) {
                val comparator = homeFeedComparator(state.sortMode)

                // Availability is decided in the model against the enabled sources of the new
                // setting; the rows reveal itemsPerSection at a time and load further pages.
                fun List<StandaloneFeedScreenModel.FeedItem>.filtered() = filter {
                    it.matches(selectedFormat) &&
                        (searchQuery.isNullOrBlank() || fuzzyTitleMatch(it.title, searchQuery))
                }.sortedWith(comparator)

                FeedLists(
                    trending = state.trending.filtered(),
                    recommended = state.recommended.filtered(),
                    popular = state.popular.filtered(),
                    recent = state.recent.filtered(),
                    continueList = state.continueList
                        .filter {
                            it.matches(selectedFormat) &&
                                (searchQuery.isNullOrBlank() || fuzzyTitleMatch(it.title, searchQuery))
                        }
                        .sortedByDescending { it.seenAt }
                        .take(state.continueVisibleCount),
                )
            }
            val generatedRows = remember(state.feedRows, selectedFormat, searchQuery) {
                state.feedRows.mapNotNull { row ->
                    if (!row.matchesFormat(selectedFormat)) return@mapNotNull null
                    val items = row.items.filter {
                        it.matches(selectedFormat) &&
                            (searchQuery.isNullOrBlank() || fuzzyTitleMatch(it.title, searchQuery))
                    }
                    if (items.isEmpty()) null else row to items
                }
            }

            val isSearching = !searchQuery.isNullOrBlank()
            val canAutoLoad = !isSearching && formatHasActiveSources(state, selectedFormat)
            val hasGeneratedContent = generatedRows.isNotEmpty()
            val hasContent = visible.trending.isNotEmpty() ||
                visible.recommended.isNotEmpty() ||
                visible.popular.isNotEmpty() ||
                visible.recent.isNotEmpty() ||
                visible.continueList.isNotEmpty() ||
                hasGeneratedContent ||
                (!isSearching && (state.hasPendingRows || state.isLoadingMoreRows))

            val heroItems = rememberStableHeroItems(visible.trending, selectedFormat)

            LaunchedEffect(
                selectedFormat,
                state.isRefreshing,
                state.showFeatured,
                visible.trending.size,
            ) {
                logcat(LogPriority.ERROR) {
                    "HomeDiag UI: classic format=$selectedFormat, refreshing=${state.isRefreshing}, " +
                        "featured=${state.showFeatured}, hero=${visible.trending.size}, " +
                        "popular=${visible.popular.size}, recent=${visible.recent.size}, " +
                        "previewAllowed=$heroPreviewAllowed"
                }
            }
            // The feed resolves extensions and enabled sources in several passes. Show the loader
            // until the first refresh ends instead of claiming there are no extensions.
            if (!hasContent) {
                if (state.isRefreshing) {
                    LoadingScreen(
                        modifier = modifier
                            .fillMaxSize()
                            .padding(padding),
                    )
                } else if (!searchQuery.isNullOrBlank()) {
                    EmptyScreen(
                        stringRes = MR.strings.no_results_found,
                        modifier = modifier
                            .fillMaxSize()
                            .padding(padding),
                    )
                } else {
                    EmptyScreen(
                        stringRes = MR.strings.home_feed_no_sources,
                        modifier = modifier
                            .fillMaxSize()
                            .padding(padding),
                        actions = persistentListOf(
                            EmptyScreenAction(
                                stringRes = MR.strings.browse,
                                icon = Icons.Outlined.Explore,
                                onClick = { navigator.push(BrowseTab) },
                            ),
                        ),
                    )
                }
                return@PullRefresh
            }

            val hasMorePages = state.hasPendingRows ||
                state.continueList.size > state.continueVisibleCount ||
                state.sectionPages.values.any { it.hasNextPage && !it.isLoadingMore }
            LaunchedEffect(
                feedListState,
                hasMorePages,
                selectedFormat,
                state.feedRows,
                state.hasPendingRows,
                state.isLoadingMoreRows,
                state.sectionPages.count { it.value.hasNextPage },
                canAutoLoad,
            ) {
                snapshotFlow {
                    val info = feedListState.layoutInfo
                    val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                    lastVisible to info.totalItemsCount
                }.collect { (lastVisible, total) ->
                    if (hasMorePages &&
                        canAutoLoad &&
                        !state.isLoadingMoreRows &&
                        total > 0 &&
                        lastVisible >= total - 4
                    ) {
                        screenModel.loadNextPage()
                    }
                }
            }

            val fullScreenFeed = fullScreenSection?.let { key ->
                when (key) {
                    StandaloneFeedScreenModel.SECTION_RECENT -> Triple(
                        stringResource(MR.strings.standalone_feed_recent),
                        visible.recent,
                        key,
                    )
                    StandaloneFeedScreenModel.SECTION_POPULAR -> Triple(
                        stringResource(MR.strings.standalone_feed_popular),
                        visible.popular,
                        key,
                    )
                    StandaloneFeedScreenModel.SECTION_RECOMMENDED -> Triple(
                        stringResource(MR.strings.standalone_feed_recommended),
                        visible.recommended,
                        key,
                    )
                    else -> state.feedRows.firstOrNull { it.key == key }?.let { row ->
                        Triple(feedRowTitle(row), row.items.filter { it.matches(selectedFormat) }, key)
                    }
                }
            }
            if (fullScreenFeed != null) {
                val (title, items, key) = fullScreenFeed
                Column(
                    modifier = modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    FeedSection(
                        enabled = true,
                        title = title,
                        feedItems = items,
                        sectionKey = key,
                        gridMode = true,
                        fullScreen = true,
                        hasNextPage = state.sectionPages[key]?.hasNextPage == true,
                        isLoadingMore = state.sectionPages[key]?.isLoadingMore == true,
                        onToggleView = { toggleSectionView(key) },
                        onToggleFullScreen = { toggleFullScreenSection(key) },
                        onLoadMore = { screenModel.loadMoreSection(key) },
                        libraryKeys = state.libraryKeys,
                        onClick = onFeedItemClick,
                    )
                }
                return@PullRefresh
            }

            LazyColumn(
                state = feedListState,
                modifier = modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // The main formats put the chips under Destacados; RECENT and POPULAR have no
                // hero, so they keep the chips at the top.
                if (selectedFormat == FeedFormat.RECENT || selectedFormat == FeedFormat.POPULAR) {
                    item { FormatTabs(selectedFormat, { selectedFormat = it }) }
                }

                when (selectedFormat) {
                    FeedFormat.RECENT, FeedFormat.POPULAR -> {
                        if (generatedRows.isNotEmpty()) {
                            generatedRows.forEach { (row, items) ->
                                item(key = row.key) {
                                    HomeGeneratedFeedRow(
                                        row = row,
                                        items = items,
                                        state = state,
                                        libraryKeys = state.libraryKeys,
                                        gridMode = row.key in gridSections,
                                        fullScreen = fullScreenSection == row.key,
                                        onToggleView = { toggleSectionView(row.key) },
                                        onToggleFullScreen = { toggleFullScreenSection(row.key) },
                                        onClick = onFeedItemClick,
                                        onLoadMore = { screenModel.loadMoreSection(row.key) },
                                    )
                                }
                            }
                        } else if (selectedFormat == FeedFormat.RECENT) {
                            item {
                                FeedSection(
                                    enabled = true,
                                    title = stringResource(MR.strings.standalone_feed_recent),
                                    feedItems = visible.recent,
                                    sectionKey = StandaloneFeedScreenModel.SECTION_RECENT,
                                    gridMode = StandaloneFeedScreenModel.SECTION_RECENT in gridSections,
                                    fullScreen = fullScreenSection == StandaloneFeedScreenModel.SECTION_RECENT,
                                    hasNextPage =
                                    state.sectionPages[StandaloneFeedScreenModel.SECTION_RECENT]?.hasNextPage == true,
                                    isLoadingMore =
                                    state.sectionPages[StandaloneFeedScreenModel.SECTION_RECENT]?.isLoadingMore == true,
                                    onToggleView = {
                                        toggleSectionView(StandaloneFeedScreenModel.SECTION_RECENT)
                                    },
                                    onToggleFullScreen = {
                                        toggleFullScreenSection(StandaloneFeedScreenModel.SECTION_RECENT)
                                    },
                                    onLoadMore = {
                                        screenModel.loadMoreSection(StandaloneFeedScreenModel.SECTION_RECENT)
                                    },
                                    libraryKeys = state.libraryKeys,
                                    onClick = onFeedItemClick,
                                )
                            }
                        } else {
                            item {
                                FeedSection(
                                    enabled = true,
                                    title = stringResource(MR.strings.standalone_feed_popular),
                                    feedItems = visible.popular,
                                    sectionKey = StandaloneFeedScreenModel.SECTION_POPULAR,
                                    gridMode = StandaloneFeedScreenModel.SECTION_POPULAR in gridSections,
                                    fullScreen = fullScreenSection == StandaloneFeedScreenModel.SECTION_POPULAR,
                                    hasNextPage = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                    ]?.hasNextPage == true,
                                    isLoadingMore = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                    ]?.isLoadingMore == true,
                                    onToggleView = {
                                        toggleSectionView(StandaloneFeedScreenModel.SECTION_POPULAR)
                                    },
                                    onToggleFullScreen = {
                                        toggleFullScreenSection(StandaloneFeedScreenModel.SECTION_POPULAR)
                                    },
                                    onLoadMore = {
                                        screenModel.loadMoreSection(StandaloneFeedScreenModel.SECTION_POPULAR)
                                    },
                                    libraryKeys = state.libraryKeys,
                                    onClick = onFeedItemClick,
                                )
                            }
                        }
                    }
                    else -> {
                        if (searchQuery == null && state.showFeatured && heroItems.isNotEmpty()) {
                            item {
                                HeroCarousel(
                                    items = heroItems,
                                    autoScroll = state.autoScrollHero,
                                    rotationSeconds = state.heroPreviewRotationSeconds,
                                    preview = state.heroPreview,
                                    previewAllowed = heroPreviewAllowed,
                                    previewSound = state.heroPreviewSound,
                                    requestTick = resumeTick,
                                    listScrolling = feedListState.isScrollInProgress,
                                    onClick = onFeedItemClick,
                                    onLongClick = onHeroLongPress,
                                    onRequestPreview = { item ->
                                        screenModel.prepareHeroPreview(item, heroPreviewAllowed)
                                    },
                                    onStopPreview = screenModel::stopHeroPreview,
                                    onRetryPreview = { item ->
                                        screenModel.retryHeroPreview(item, heroPreviewAllowed)
                                    },
                                    resumeState = heroResumeState,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }

                        item { FormatTabs(selectedFormat, { selectedFormat = it }) }

                        if (state.showContinue && visible.continueList.isNotEmpty()) {
                            item {
                                val continueState = rememberLazyListState()
                                val moreContinue = state.continueList.count { it.matches(selectedFormat) } >
                                    visible.continueList.size
                                LaunchedEffect(continueState, moreContinue) {
                                    snapshotFlow {
                                        val info = continueState.layoutInfo
                                        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                                        lastVisible >= info.totalItemsCount - 2
                                    }.collect { atEnd ->
                                        if (atEnd && moreContinue) screenModel.loadMoreContinue()
                                    }
                                }
                                SectionTitle(
                                    title = stringResource(MR.strings.standalone_feed_continue),
                                    showToggle = false,
                                )
                                LazyRow(
                                    state = continueState,
                                    modifier = Modifier.nestedScroll(StripNestedScroll),
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(items = visible.continueList, key = { it.feedKey() }) { item ->
                                        ContinueCard(item, onClick = { onContinueClick(item) })
                                    }
                                    if (moreContinue) {
                                        item(key = "continue-load-more-sentinel") {
                                            Box(Modifier.size(1.dp))
                                        }
                                    }
                                }
                            }
                        }

                        if (state.showRecommended && visible.recommended.isNotEmpty()) {
                            item(key = "recommended") {
                                GlobalFeedRow(
                                    loadMoreKey = StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    title = stringResource(MR.strings.standalone_feed_recommended),
                                    items = visible.recommended,
                                    itemsPerSection = state.itemsPerSection,
                                    hasNextPage = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    ]?.hasNextPage == true,
                                    isLoadingMore = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    ]?.isLoadingMore == true,
                                    sectionKey = StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    gridMode = StandaloneFeedScreenModel.SECTION_RECOMMENDED in gridSections,
                                    fullScreen = fullScreenSection == StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                    onToggleView = {
                                        toggleSectionView(StandaloneFeedScreenModel.SECTION_RECOMMENDED)
                                    },
                                    onToggleFullScreen = {
                                        toggleFullScreenSection(StandaloneFeedScreenModel.SECTION_RECOMMENDED)
                                    },
                                    onClick = onFeedItemClick,
                                    onLoadMore = {
                                        screenModel.loadMoreSection(
                                            StandaloneFeedScreenModel.SECTION_RECOMMENDED,
                                        )
                                    },
                                    libraryKeys = state.libraryKeys,
                                )
                            }
                        }
                        if (state.showPopular && visible.popular.isNotEmpty()) {
                            item(key = "popular") {
                                GlobalFeedRow(
                                    loadMoreKey = StandaloneFeedScreenModel.SECTION_POPULAR,
                                    title = stringResource(MR.strings.standalone_feed_popular),
                                    items = visible.popular,
                                    itemsPerSection = state.itemsPerSection,
                                    hasNextPage = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                    ]?.hasNextPage == true,
                                    isLoadingMore = state.sectionPages[
                                        StandaloneFeedScreenModel.SECTION_POPULAR,
                                    ]?.isLoadingMore == true,
                                    sectionKey = StandaloneFeedScreenModel.SECTION_POPULAR,
                                    gridMode = StandaloneFeedScreenModel.SECTION_POPULAR in gridSections,
                                    fullScreen = fullScreenSection == StandaloneFeedScreenModel.SECTION_POPULAR,
                                    onToggleView = {
                                        toggleSectionView(StandaloneFeedScreenModel.SECTION_POPULAR)
                                    },
                                    onToggleFullScreen = {
                                        toggleFullScreenSection(StandaloneFeedScreenModel.SECTION_POPULAR)
                                    },
                                    onClick = onFeedItemClick,
                                    onLoadMore = {
                                        screenModel.loadMoreSection(
                                            StandaloneFeedScreenModel.SECTION_POPULAR,
                                        )
                                    },
                                    libraryKeys = state.libraryKeys,
                                )
                            }
                        }

                        // Generated rows: genres, then per-extension rows (titled with the extension
                        // name), then películas/series. They respect the category filter and source priority.
                        generatedRows.forEach { (row, rowItems) ->
                            item(key = row.key) {
                                HomeGeneratedFeedRow(
                                    row = row,
                                    items = rowItems,
                                    state = state,
                                    libraryKeys = state.libraryKeys,
                                    gridMode = row.key in gridSections,
                                    fullScreen = fullScreenSection == row.key,
                                    onToggleView = { toggleSectionView(row.key) },
                                    onToggleFullScreen = { toggleFullScreenSection(row.key) },
                                    onClick = onFeedItemClick,
                                    onLoadMore = { screenModel.loadMoreSection(row.key) },
                                )
                            }
                        }
                    }
                }

                val generatedVisible = generatedRows.isNotEmpty()
                val nothingToShow = when (selectedFormat) {
                    FeedFormat.RECENT -> visible.recent.isEmpty() && !generatedVisible
                    FeedFormat.POPULAR -> visible.popular.isEmpty() && !generatedVisible
                    else -> visible.trending.isEmpty() &&
                        visible.recommended.isEmpty() &&
                        visible.popular.isEmpty() &&
                        visible.recent.isEmpty() &&
                        visible.continueList.isEmpty() &&
                        !generatedVisible
                }
                if (nothingToShow && !state.hasPendingRows && !state.isLoadingMoreRows) {
                    item {
                        Text(
                            text = stringResource(MR.strings.standalone_feed_empty),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                item(key = "home-load-more-footer") {
                    HomeFeedLoadMoreFooter(
                        state = state,
                        onLoadMore = screenModel::loadNextPage,
                        enabled = canAutoLoad,
                    )
                }
            }
        }
    }
}

private data class FeedLists(
    val trending: List<StandaloneFeedScreenModel.FeedItem>,
    val recommended: List<StandaloneFeedScreenModel.FeedItem>,
    val popular: List<StandaloneFeedScreenModel.FeedItem>,
    val recent: List<StandaloneFeedScreenModel.FeedItem>,
    val continueList: List<StandaloneFeedScreenModel.ContinueItem>,
)

@Composable
internal fun SectionTitle(
    title: String,
    gridMode: Boolean = false,
    fullScreen: Boolean = false,
    onToggle: () -> Unit = {},
    onToggleFullScreen: (() -> Unit)? = null,
    showToggle: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        if (showToggle) {
            if (onToggleFullScreen != null) {
                IconButton(onClick = onToggleFullScreen) {
                    Icon(
                        imageVector = if (fullScreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                        contentDescription = stringResource(MR.strings.standalone_feed_toggle_fullscreen),
                    )
                }
            }
            IconButton(onClick = onToggle) {
                Icon(
                    imageVector = if (gridMode) {
                        Icons.AutoMirrored.Filled.ViewList
                    } else {
                        Icons.Filled.ViewModule
                    },
                    contentDescription = stringResource(MR.strings.standalone_feed_toggle_view),
                )
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun FeedSection(
    enabled: Boolean,
    title: String,
    feedItems: List<StandaloneFeedScreenModel.FeedItem>,
    sectionKey: String? = null,
    gridMode: Boolean = false,
    fullScreen: Boolean = false,
    hasNextPage: Boolean = false,
    isLoadingMore: Boolean = false,
    onToggleView: () -> Unit = {},
    onToggleFullScreen: (() -> Unit)? = null,
    onLoadMore: () -> Unit = {},
    libraryKeys: Set<String>,
    onClick: (StandaloneFeedScreenModel.FeedItem) -> Unit,
) {
    if (!enabled || feedItems.isEmpty()) return
    SectionTitle(
        title = title,
        gridMode = gridMode || fullScreen,
        fullScreen = fullScreen,
        onToggle = onToggleView,
        onToggleFullScreen = onToggleFullScreen,
        showToggle = sectionKey != null,
    )
    if (gridMode || fullScreen) {
        HostFeedGrid(
            items = feedItems,
            hasNextPage = hasNextPage,
            isLoadingMore = isLoadingMore,
            fullScreen = fullScreen,
            onLoadMore = onLoadMore,
            libraryKeys = libraryKeys,
            onClick = onClick,
        )
    } else {
        val carouselRows by remember { Injekt.get<UiPreferences>() }.feedCarouselRows()
            .collectPreferenceState()
        if (carouselRows) {
            FeedCarouselRow(
                items = feedItems,
                hasMore = hasNextPage,
                isLoadingMore = isLoadingMore,
                onLoadMore = onLoadMore,
                libraryKeys = libraryKeys,
                onClick = onClick,
            )
        } else {
            LazyRow(
                modifier = Modifier.nestedScroll(StripNestedScroll),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items = feedItems, key = { "${it.isAnime}-${it.id}" }) { item ->
                    FeedCard(
                        item = item,
                        isInLibrary = item.isInLibrary(libraryKeys),
                        onClick = { onClick(item) },
                    )
                }
            }
        }
    }
}

/** Catalogue-style vertical strip, the same layout the standalone apps use for a section. */
@Composable
private fun HostFeedGrid(
    items: List<StandaloneFeedScreenModel.FeedItem>,
    hasNextPage: Boolean = false,
    isLoadingMore: Boolean = false,
    fullScreen: Boolean = false,
    onLoadMore: () -> Unit = {},
    libraryKeys: Set<String>,
    onClick: (StandaloneFeedScreenModel.FeedItem) -> Unit,
) {
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    LaunchedEffect(gridState, items.size, hasNextPage, isLoadingMore) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to info.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (total > 0 && lastVisible >= total - 4 && hasNextPage && !isLoadingMore) {
                onLoadMore()
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (fullScreen) Modifier.fillMaxSize() else Modifier.height(420.dp))
            .padding(horizontal = 12.dp),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(128.dp),
            state = gridState,
            contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = items, key = { "${it.isAnime}-${it.localId ?: it.id}" }) { item ->
                FeedCard(
                    item = item,
                    isInLibrary = item.isInLibrary(libraryKeys),
                    onClick = { onClick(item) },
                )
            }
            if (isLoadingMore || hasNextPage) {
                item(key = "feed-grid-load-more-${items.size}") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (isLoadingMore) MR.strings.loading else MR.strings.standalone_feed_load_more,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

/** Horizontal row that reveals itemsPerSection cards at a time, then loads another page. */
@Composable
internal fun GlobalFeedRow(
    loadMoreKey: String,
    title: String,
    items: List<StandaloneFeedScreenModel.FeedItem>,
    itemsPerSection: Int,
    hasNextPage: Boolean,
    isLoadingMore: Boolean,
    subtitle: String? = null,
    sectionKey: String? = null,
    gridMode: Boolean = false,
    fullScreen: Boolean = false,
    onToggleView: () -> Unit = {},
    onToggleFullScreen: (() -> Unit)? = null,
    libraryKeys: Set<String>,
    onClick: (StandaloneFeedScreenModel.FeedItem) -> Unit,
    onLoadMore: () -> Unit,
) {
    if (items.isEmpty()) return
    val pageSize = itemsPerSection.coerceAtLeast(1)
    var visibleCount by remember(loadMoreKey) { mutableStateOf(pageSize) }
    LaunchedEffect(pageSize) {
        if (visibleCount < pageSize) visibleCount = pageSize
    }
    val hasCachedMore = visibleCount < items.size
    val visible = if (gridMode || fullScreen) items else items.take(visibleCount)

    SectionTitle(
        title = title,
        gridMode = gridMode || fullScreen,
        fullScreen = fullScreen,
        onToggle = onToggleView,
        onToggleFullScreen = onToggleFullScreen,
        showToggle = sectionKey != null,
    )
    if (subtitle != null) {
        Text(
            text = subtitle,
            modifier = Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
    }

    if (gridMode || fullScreen) {
        HostFeedGrid(
            items = visible,
            hasNextPage = hasNextPage || hasCachedMore,
            isLoadingMore = isLoadingMore,
            fullScreen = fullScreen,
            onLoadMore = {
                if (hasCachedMore) {
                    visibleCount = (visibleCount + pageSize).coerceAtMost(items.size)
                } else {
                    onLoadMore()
                }
            },
            libraryKeys = libraryKeys,
            onClick = onClick,
        )
        return
    }

    val rowState = rememberLazyListState()
    LaunchedEffect(
        rowState,
        visibleCount,
        items.size,
        hasCachedMore,
        hasNextPage,
        isLoadingMore,
    ) {
        snapshotFlow {
            val info = rowState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to info.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (total <= 1 || lastVisible < total - 2) return@collect
            if (hasCachedMore) {
                visibleCount = (visibleCount + pageSize).coerceAtMost(items.size)
            } else if (hasNextPage && !isLoadingMore) {
                onLoadMore()
            }
        }
    }
    val carouselRows by remember { Injekt.get<UiPreferences>() }.feedCarouselRows()
        .collectPreferenceState()
    if (carouselRows) {
        FeedCarouselRow(
            items = items,
            hasMore = hasNextPage,
            isLoadingMore = isLoadingMore,
            onLoadMore = onLoadMore,
            libraryKeys = libraryKeys,
            onClick = onClick,
        )
        return
    }
    LazyRow(
        state = rowState,
        modifier = Modifier.nestedScroll(StripNestedScroll),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items = visible, key = { "${it.isAnime}-${it.localId ?: it.id}" }) { item ->
            FeedCard(
                item = item,
                isInLibrary = item.isInLibrary(libraryKeys),
                onClick = { onClick(item) },
            )
        }
        if (hasCachedMore || hasNextPage) {
            // Invisible end sentinel: reaching it reveals cached cards or fetches the next page.
            item(key = "$loadMoreKey-$visibleCount-${items.size}-sentinel") {
                Box(Modifier.size(1.dp))
            }
        }
    }
}

internal fun StandaloneFeedScreenModel.FeedItem.isInLibrary(keys: Set<String>): Boolean =
    localId?.let { id -> (if (isAnime) "anime:" else "manga:") + id in keys } == true

@Composable
internal fun HomeGeneratedFeedRow(
    row: StandaloneFeedScreenModel.FeedRow,
    items: List<StandaloneFeedScreenModel.FeedItem>,
    state: StandaloneFeedScreenModel.State,
    libraryKeys: Set<String>,
    gridMode: Boolean,
    fullScreen: Boolean,
    onToggleView: () -> Unit,
    onToggleFullScreen: () -> Unit,
    onClick: (StandaloneFeedScreenModel.FeedItem) -> Unit,
    onLoadMore: () -> Unit,
) {
    GlobalFeedRow(
        loadMoreKey = row.key,
        title = feedRowTitle(row),
        items = items,
        itemsPerSection = state.itemsPerSection,
        hasNextPage = state.sectionPages[row.key]?.hasNextPage == true,
        isLoadingMore = state.sectionPages[row.key]?.isLoadingMore == true,
        sectionKey = row.key,
        gridMode = gridMode,
        fullScreen = fullScreen,
        onToggleView = onToggleView,
        onToggleFullScreen = onToggleFullScreen,
        onClick = onClick,
        onLoadMore = onLoadMore,
        libraryKeys = libraryKeys,
    )
}

/**
 * Bottom sentinel for Home: while it is composed near the end of the feed, queued extension rows
 * keep loading automatically as the user scrolls instead of requiring a manual refresh.
 */
@Composable
internal fun HomeFeedLoadMoreFooter(
    state: StandaloneFeedScreenModel.State,
    onLoadMore: () -> Unit,
    enabled: Boolean = true,
) {
    if (!enabled || (!state.hasPendingRows && !state.isLoadingMoreRows)) return
    LaunchedEffect(state.hasPendingRows, state.isLoadingMoreRows, state.feedRows) {
        if (state.hasPendingRows && !state.isLoadingMoreRows) {
            onLoadMore()
        }
    }
    if (state.isLoadingMoreRows) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
            )
        }
    }
}

@Composable
internal fun feedRowTitle(row: StandaloneFeedScreenModel.FeedRow): String {
    val kind = when (row.kind) {
        StandaloneFeedScreenModel.KIND_ANIME -> stringResource(MR.strings.home_feed_kind_anime)
        StandaloneFeedScreenModel.KIND_MANGA -> stringResource(MR.strings.home_feed_kind_manga)
        else -> stringResource(MR.strings.home_feed_kind_novel)
    }
    val sourceName = row.sourceName
    return when {
        sourceName != null -> {
            val lang = row.sourceLang
                ?.takeIf { it.isNotBlank() }
                ?.let { LocaleHelper.getSourceDisplayName(it, LocalContext.current) }
            val formatName = row.format?.let { format ->
                if (format == ContentFormat.MOVIE) {
                    stringResource(MR.strings.home_feed_movies)
                } else {
                    stringResource(MR.strings.home_feed_series)
                }
            }
            when {
                formatName != null -> stringResource(
                    MR.strings.home_feed_row_source_format,
                    sourceName,
                    formatName,
                )
                row.latest && lang.isNullOrBlank() -> stringResource(
                    MR.strings.home_feed_row_source_latest,
                    sourceName,
                )
                row.latest -> stringResource(
                    MR.strings.home_feed_row_source_lang_latest,
                    sourceName,
                    lang.orEmpty(),
                )
                lang.isNullOrBlank() -> stringResource(MR.strings.home_feed_row_source, sourceName)
                else -> stringResource(MR.strings.home_feed_row_source_lang, sourceName, lang)
            }
        }
        row.format != null -> stringResource(
            MR.strings.home_feed_row_format,
            when (row.format) {
                ContentFormat.MOVIE -> stringResource(MR.strings.home_feed_movies)
                else -> stringResource(MR.strings.home_feed_series)
            },
            kind.lowercase(),
        )
        else -> stringResource(
            MR.strings.home_feed_row_category,
            kind,
            row.category?.lowercase().orEmpty(),
        )
    }
}

/**
 * 50/50 keeps the banner and a 16:9 player at the same full-height width on the wide hero,
 * so the banner is not cropped into a narrow strip.
 */
private const val WIDE_TEXT_WIDTH = 0.50f
private const val WIDE_MEDIA_WIDTH = 0.50f

/**
 * libmpv is process-wide. Destroy the hero instance and give the surface one frame to detach before
 * [PlayerActivity] initializes its own engine; on some devices the player otherwise starts against
 * a half-released instance and stays black.
 */
private suspend fun releaseHeroBeforePlayer() {
    HeroPreviewRegistry.releaseCurrent()
    // The hero surface is disposed on the next recomposition; give it enough time to detach
    // before PlayerActivity calls mpv_initialize.
    delay(650)
}

/**
 * Last playback position of the featured preview, kept by the screen (not by the carousel) so it
 * survives the hero item being disposed while the user scrolls the feed.
 */
internal class HeroResumeState {
    var previewKey: String? = null
    var seconds: Double = -1.0
}

/**
 * Keeps the first hero items in the order they arrived. The feed resolves sources and sections in
 * several passes, so using [items] directly reorders the pager under the player, recreating the
 * MPV surface and cutting the audio. New items are appended up to [MAX_STABLE_HERO_ITEMS].
 */
@Composable
internal fun rememberStableHeroItems(
    items: List<StandaloneFeedScreenModel.FeedItem>,
    resetKey: Any?,
): List<StandaloneFeedScreenModel.FeedItem> {
    val stable = remember(resetKey) { mutableStateListOf<StandaloneFeedScreenModel.FeedItem>() }
    LaunchedEffect(items, resetKey) {
        if (stable.size >= MAX_STABLE_HERO_ITEMS) return@LaunchedEffect
        val known = stable.mapTo(HashSet()) { StandaloneFeedScreenModel.heroKey(it) }
        items.forEach { item ->
            if (stable.size < MAX_STABLE_HERO_ITEMS &&
                known.add(StandaloneFeedScreenModel.heroKey(item))
            ) {
                stable.add(item)
            }
        }
    }
    return stable
}

private const val MAX_STABLE_HERO_ITEMS = 6

@Composable
internal fun HeroCarousel(
    items: List<StandaloneFeedScreenModel.FeedItem>,
    autoScroll: Boolean,
    rotationSeconds: Int,
    preview: StandaloneFeedScreenModel.HeroPreview?,
    previewAllowed: Boolean,
    previewSound: Boolean,
    requestTick: Int,
    listScrolling: Boolean,
    onClick: (StandaloneFeedScreenModel.FeedItem) -> Unit,
    onLongClick: (
        StandaloneFeedScreenModel.FeedItem,
        Long?,
        StandaloneFeedScreenModel.HeroPreview?,
    ) -> Unit,
    onRequestPreview: (StandaloneFeedScreenModel.FeedItem) -> Unit,
    onStopPreview: () -> Unit,
    // Retries a preview whose inline player stalled; the Nekoyomi-style host keeps the default.
    onRetryPreview: (StandaloneFeedScreenModel.FeedItem) -> Unit = {},
    resumeState: HeroResumeState,
    presentation: HomeFeedStyle = HomeFeedStyle.CLASSIC,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { items.size })
    var loadedKey by remember { mutableStateOf<String?>(null) }
    var paused by remember { mutableStateOf(false) }
    val controller = remember {
        HeroPreviewController(
            context = context.applicationContext,
            scope = scope,
            advancedPreferences = Injekt.get(),
            playerPreferences = Injekt.get(),
            storageManager = Injekt.get(),
            getTracks = Injekt.get(),
            trackerManager = Injekt.get(),
            uiPreferences = Injekt.get(),
        ).apply {
            onLoaded = { key ->
                loadedKey = key
                paused = false
            }
        }
    }
    // The controller callback outlives recompositions, so resolve the card and the retry action
    // through state instead of capturing the first composition's values.
    val currentItems by rememberUpdatedState(items)
    val currentOnRetryPreview by rememberUpdatedState(onRetryPreview)
    DisposableEffect(Unit) {
        HeroPreviewRegistry.register { controller.release() }
        controller.onFailed = { failedKey ->
            // A stalled preview is forwarded from the main thread so the model update is safe.
            scope.launch {
                currentItems.firstOrNull {
                    StandaloneFeedScreenModel.heroKey(it) == failedKey
                }?.let { item -> currentOnRetryPreview(item) }
            }
        }
        onDispose {
            HeroPreviewRegistry.register(null)
            controller.onLoaded = null
            // Drop the callback with the composition so a retry never targets a disposed hero.
            controller.onFailed = null
            controller.release()
        }
    }

    LaunchedEffect(previewSound, preview?.key, requestTick) {
        controller.setSound(previewSound)
    }

    // A new resolved preview replaces the old one: the cover comes back until it loads.
    LaunchedEffect(preview?.key) {
        if (preview == null) {
            // Preview stopped (leaving Home, player opened, previews disabled): release audio.
            controller.stopPlayback()
        }
        if (resumeState.previewKey != preview?.key) {
            resumeState.previewKey = preview?.key
            resumeState.seconds = -1.0
            loadedKey = null
            paused = false
        }
    }

    // Remember the playback position while the preview plays, for the next time this item composes.
    LaunchedEffect(loadedKey) {
        while (loadedKey != null) {
            controller.currentPositionMs()?.let { if (it > 0) resumeState.seconds = it / 1_000.0 }
            delay(1_000)
        }
    }

    // Scrolling the feed pauses the preview instead of tearing libmpv down; the surface stays
    // attached behind the cover and resumes exactly where it was.
    LaunchedEffect(listScrolling) {
        if (listScrolling) {
            controller.pause()
        } else if (!paused) {
            controller.resume()
        }
    }

    // Resolve the preview for the page being shown, and drop it as soon as previews are not allowed.
    // Wait for the pager to settle so dragging through cards doesn't resolve/tear down previews
    // for every page passed and auto-rotation doesn't cancel itself mid-animation.
    val settledPage = pagerState.settledPage
    val settledItemKey = items.getOrNull(settledPage)?.let(StandaloneFeedScreenModel::heroKey)
    LaunchedEffect(settledPage, previewAllowed, preview, requestTick) {
        if (!previewAllowed) {
            onStopPreview()
        } else {
            // Start as soon as the hero exists. Waiting for the whole feed refresh made the first
            // preview several seconds slower than opening the same episode manually.
            items.getOrNull(settledPage)?.let(onRequestPreview)
        }
    }

    // The hero only rotates while its preview is actually playing, as asked.
    val playing = loadedKey != null && loadedKey == settledItemKey && !paused && !listScrolling
    val currentPlaying by rememberUpdatedState(playing)
    val heroAutoScrollPreference = remember { Injekt.get<eu.kanade.domain.ui.UiPreferences>().homeHeroAutoScroll() }
    // Not keyed on the preview/playing state: changing the preview must not cancel a page
    // animation already in progress (that made each rotation jump at the page change).
    LaunchedEffect(autoScroll, rotationSeconds, items.size) {
        if (!autoScroll || items.size <= 1) return@LaunchedEffect
        val interval = rotationSeconds.coerceIn(30, 120) * 1_000L
        while (true) {
            // Start counting only while the settled card's preview is playing.
            snapshotFlow { currentPlaying }.first { it }
            val stayedPlaying = withTimeoutOrNull(interval) {
                snapshotFlow { currentPlaying }.first { !it }
                false
            } == null
            if (!stayedPlaying) continue
            // Belt and suspenders: the switch can be turned off while this timer is already
            // sleeping, before the state recomposition cancels this effect.
            if (!autoScroll || !heroAutoScrollPreference.get()) break
            val nextPage = (pagerState.settledPage + 1) % items.size
            try {
                pagerState.animateScrollToPage(nextPage)
            } catch (e: CancellationException) {
                // A manual drag cancels the animation; only leave the loop when the effect
                // itself is being cancelled.
                if (!isActive) throw e
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // TV / tablet: title and metadata on the left over a gradient; compact keeps the bottom bar.
        val wide = maxWidth >= 600.dp
        val heroHeight = when {
            // The free half is 16:9 so the banner fits there without being cut.
            wide -> (maxWidth * WIDE_TEXT_WIDTH) * 9f / 16f
            presentation == HomeFeedStyle.NEKOYOMI -> 260.dp
            else -> 210.dp
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
                .then(
                    if (presentation == HomeFeedStyle.CLASSIC) {
                        Modifier.clip(RoundedCornerShape(12.dp))
                    } else {
                        Modifier
                    },
                )
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) { page ->
            val item = items[page]
            val itemKey = StandaloneFeedScreenModel.heroKey(item)
            val isPreviewPage = page == settledPage && preview?.key == itemKey
            val canPreparePreview = page == settledPage &&
                previewAllowed &&
                (item.isAnime || item.sourceKind == StandaloneFeedScreenModel.KIND_ANIME)
            val activePreview = preview?.takeIf { it.key == itemKey }
            val videoVisible = isPreviewPage && loadedKey == itemKey && !paused && !listScrolling
            val handOffToPlayer: () -> Unit = {
                val position = controller.currentPositionMs()
                val handedPreview = preview?.takeIf { it.key == itemKey }
                logcat(LogPriority.ERROR) {
                    "HomeDiag hero: long-press '${item.title}' position=$position " +
                        "handed=${handedPreview != null}"
                }
                // Drop the hero's audio focus and libmpv instance before the player starts. Mute
                // only for the hand-off so returning to Home restores the preview sound.
                controller.muteForHandoff()
                HeroPreviewRegistry.releaseCurrent()
                loadedKey = null
                paused = false
                onStopPreview()
                onLongClick(item, position, handedPreview)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(itemKey) {
                        detectTapGestures(
                            onTap = { offset ->
                                val onMediaSide = offset.x > size.width * 0.5f
                                when {
                                    // Right side (the player) pauses or resumes the preview.
                                    videoVisible && onMediaSide -> {
                                        controller.pause()
                                        paused = true
                                    }
                                    isPreviewPage && loadedKey == itemKey && onMediaSide -> {
                                        controller.resume()
                                        paused = false
                                    }
                                    // Left side (the title/panel) opens the anime, as before.
                                    else -> onClick(item)
                                }
                            },
                            onLongPress = { handOffToPlayer() },
                        )
                    },
            ) {
                if (presentation == HomeFeedStyle.NEKOYOMI) {
                    NekoyomiHeroPage(
                        item = item,
                        preview = activePreview,
                        canPreparePreview = canPreparePreview,
                        previewSound = previewSound,
                        videoVisible = videoVisible,
                        controller = controller,
                        contentKey = itemKey,
                        resumeSeconds = activePreview?.let { shown ->
                            if (resumeState.previewKey == shown.key) {
                                resumeState.seconds.takeIf { it > 0 }
                            } else {
                                null
                            }
                        },
                        loadedKey = loadedKey,
                        wide = wide,
                        onClick = { onClick(item) },
                        onPause = {
                            controller.pause()
                            paused = true
                        },
                        onResume = {
                            controller.resume()
                            paused = false
                        },
                        onLongPress = handOffToPlayer,
                    )
                } else {
                    HeroVisual(
                        item = item,
                        preview = activePreview,
                        canPreparePreview = canPreparePreview,
                        videoVisible = videoVisible,
                        loadedKey = loadedKey,
                        controller = controller,
                        contentKey = itemKey,
                        resumeSeconds = activePreview?.let { shown ->
                            if (resumeState.previewKey == shown.key) {
                                resumeState.seconds.takeIf { it > 0 }
                            } else {
                                null
                            }
                        },
                        wide = wide,
                        onClick = { onClick(item) },
                        onPause = {
                            controller.pause()
                            paused = true
                        },
                        onResume = {
                            controller.resume()
                            paused = false
                        },
                        onLongPress = handOffToPlayer,
                    )
                    if (wide && videoVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(WIDE_TEXT_WIDTH)
                                .fillMaxHeight()
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.45f to Color.Transparent,
                                        1f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.88f),
                                    ),
                                ),
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(WIDE_TEXT_WIDTH)
                                .fillMaxHeight()
                                .padding(horizontal = 24.dp, vertical = 20.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = item.title,
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.headlineSmall,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isPreviewPage && preview != null) {
                                Text(
                                    text = preview.episodeLabel,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (item.genres.isNotEmpty()) {
                                Text(
                                    text = item.genres.take(3).joinToString(" • "),
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (item.rating.isNotBlank()) {
                                Text(
                                    text = "★ ${item.rating}",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    } else {
                        HeroBottomOverlay(
                            item = item,
                            episodeLabel = preview?.takeIf { isPreviewPage }?.episodeLabel,
                            presentation = presentation,
                            videoVisible = videoVisible,
                            previewSound = previewSound,
                            wide = wide,
                            onClick = { onClick(item) },
                            onWatchNow = handOffToPlayer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NekoyomiHeroPage(
    item: StandaloneFeedScreenModel.FeedItem,
    preview: StandaloneFeedScreenModel.HeroPreview?,
    canPreparePreview: Boolean,
    previewSound: Boolean,
    videoVisible: Boolean,
    controller: HeroPreviewController,
    contentKey: String,
    resumeSeconds: Double?,
    loadedKey: String?,
    wide: Boolean,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onLongPress: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        HeroVisual(
            item = item,
            preview = preview,
            canPreparePreview = canPreparePreview,
            videoVisible = videoVisible,
            loadedKey = loadedKey,
            controller = controller,
            contentKey = contentKey,
            resumeSeconds = resumeSeconds,
            wide = wide,
            onClick = onClick,
            onPause = onPause,
            onResume = onResume,
            onLongPress = onLongPress,
        )

        // Keep the bottom title readable on the artwork in both the compact and wide hero.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.9f),
                    ),
                ),
        )
        NekoyomiHeroInfo(
            item = item,
            episodeLabel = preview?.episodeLabel,
            videoVisible = videoVisible,
            previewSound = previewSound,
            onTitleClick = onClick,
            onWatchNow = onLongPress,
            onPanel = false,
            wide = wide,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(if (wide) 0.62f else 1f)
                .padding(
                    start = if (wide) 32.dp else 16.dp,
                    end = 16.dp,
                    bottom = if (wide) 24.dp else 14.dp,
                ),
        )
    }
}

/**
 * Full-width banner and the video preview as a card on the right. The banner is never resized or
 * cropped to make room: the card overlays a small part and the rest of the artwork stays visible.
 */
@Composable
private fun BoxScope.HeroVisual(
    item: StandaloneFeedScreenModel.FeedItem,
    preview: StandaloneFeedScreenModel.HeroPreview?,
    canPreparePreview: Boolean,
    videoVisible: Boolean,
    loadedKey: String?,
    controller: HeroPreviewController,
    contentKey: String,
    resumeSeconds: Double?,
    wide: Boolean,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onLongPress: () -> Unit,
) {
    if (wide) {
        // The player keeps its full-height half; while it is actively playing the banner fills
        // the free half (cropped from its left edge) and while paused/loading it spans the hero.
        if (canPreparePreview) {
            HeroPreviewSurface(
                controller = controller,
                preview = preview,
                contentKey = contentKey,
                resumeSeconds = resumeSeconds,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxWidth(WIDE_MEDIA_WIDTH)
                    .fillMaxHeight(),
            )
        }
        // Without an actively playing preview (still loading, paused or scrolling) the banner
        // takes the whole hero again. Once the video is playing on the right half, the banner
        // adapts to the free left half and is anchored to its left edge so the wide artwork shows
        // its left portion instead of a center crop. `loadedKey` survives a pause, so resuming
        // keeps the existing mpv instance alive without reloading.
        val bannerWidth = if (videoVisible) WIDE_TEXT_WIDTH else 1f
        val bannerModifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxWidth(bannerWidth)
            .fillMaxHeight()
        AsyncImage(
            model = heroBannerUrl(item, wide),
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            alignment = if (videoVisible) Alignment.CenterStart else Alignment.Center,
            modifier = bannerModifier,
        )
        HeroCoverGradient(
            videoVisible = videoVisible,
            modifier = bannerModifier,
        )
    } else {
        AsyncImage(
            model = heroBannerUrl(item, wide),
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        HeroCoverGradient(
            videoVisible = videoVisible,
            modifier = Modifier.fillMaxSize(),
        )
        if (canPreparePreview) {
            // There is no free half on a phone: once the preview starts, let the video use the
            // whole hero instead of squeezing it into the right half between the cover and the
            // title. The banner still covers it until the first frame is ready.
            HeroPreviewSurface(
                controller = controller,
                preview = preview,
                contentKey = contentKey,
                resumeSeconds = resumeSeconds,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!videoVisible) {
            AsyncImage(
                model = heroBannerUrl(item, wide),
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            HeroCoverGradient(
                videoVisible = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    if (canPreparePreview) {
        // SurfaceView can swallow taps; this layer keeps pause/resume and hand-off usable.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(contentKey, videoVisible, loadedKey) {
                    detectTapGestures(
                        onTap = { offset ->
                            val onMediaSide = offset.x > size.width * 0.5f
                            when {
                                videoVisible && onMediaSide -> onPause()
                                !videoVisible && loadedKey == contentKey && onMediaSide -> onResume()
                                else -> onClick()
                            }
                        },
                        onLongPress = { onLongPress() },
                    )
                },
        )
    }
}

/** Bottom information of the normal hero: used by the compact layout and the wide paused state. */
@Composable
private fun BoxScope.HeroBottomOverlay(
    item: StandaloneFeedScreenModel.FeedItem,
    episodeLabel: String?,
    presentation: HomeFeedStyle,
    videoVisible: Boolean,
    previewSound: Boolean,
    wide: Boolean,
    onClick: () -> Unit,
    onWatchNow: () -> Unit,
) {
    if (presentation == HomeFeedStyle.NEKOYOMI) {
        NekoyomiHeroInfo(
            item = item,
            episodeLabel = episodeLabel,
            videoVisible = videoVisible,
            previewSound = previewSound,
            onTitleClick = onClick,
            onWatchNow = onWatchNow,
            onPanel = false,
            wide = wide,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.scrim.copy(alpha = 0.85f),
                        ),
                    ),
                )
                .padding(
                    horizontal = if (wide) 24.dp else 16.dp,
                    vertical = if (wide) 16.dp else 12.dp,
                ),
        )
    } else {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f))
                .padding(12.dp),
        ) {
            Text(
                text = item.title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!episodeLabel.isNullOrBlank()) {
                Text(
                    text = episodeLabel,
                    color = Color.White.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.rating.isNotBlank()) {
                Text(
                    text = "★ ${item.rating}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (item.genres.isNotEmpty()) {
                Text(
                    text = item.genres.take(3).joinToString(" • "),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NekoyomiHeroInfo(
    item: StandaloneFeedScreenModel.FeedItem,
    episodeLabel: String?,
    videoVisible: Boolean,
    previewSound: Boolean,
    onTitleClick: () -> Unit,
    onWatchNow: () -> Unit,
    onPanel: Boolean,
    wide: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val titleColor = if (onPanel) MaterialTheme.colorScheme.onSurface else Color.White
    val metaColor = titleColor.copy(alpha = 0.78f)
    val actionColor = if (onPanel) MaterialTheme.colorScheme.primary else Color.White

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
    ) {
        if (videoVisible && previewSound) {
            NekoyomiAudioIndicator(
                tint = if (onPanel) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Text(
            text = item.title,
            color = titleColor,
            style = when {
                onPanel -> MaterialTheme.typography.headlineSmall
                wide -> MaterialTheme.typography.headlineMedium
                else -> MaterialTheme.typography.titleLarge
            },
            fontWeight = FontWeight.Bold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable(onClick = onTitleClick),
        )
        if (!item.nativeTitle.isNullOrBlank()) {
            Text(
                text = item.nativeTitle,
                color = metaColor,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!episodeLabel.isNullOrBlank()) {
            Text(
                text = episodeLabel,
                color = metaColor,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val meta = buildList {
            if (item.genres.isNotEmpty()) {
                add(item.genres.take(3).joinToString(" • "))
            }
            item.episodeCount?.takeIf { it > 0 }?.let {
                add(stringResource(MR.strings.home_feed_episodes_short, it))
            }
        }.joinToString(" • ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                color = metaColor,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.synopsis.isNotBlank()) {
            Text(
                text = item.synopsis,
                color = metaColor,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Text(
            text = stringResource(MR.strings.home_feed_watch_now),
            color = actionColor,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(top = 8.dp)
                .clickable(onClick = onWatchNow),
        )
    }
}

@Composable
private fun NekoyomiRatingBadge(
    rating: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = rating,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun NekoyomiAudioIndicator(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "nekoyomi-audio")
    val first by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
        label = "nekoyomi-audio-1",
    )
    val second by transition.animateFloat(
        initialValue = 0.6f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "nekoyomi-audio-2",
    )
    val third by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1000), RepeatMode.Reverse),
        label = "nekoyomi-audio-3",
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(first, second, third).forEach { level ->
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(12.dp * level)
                    .background(tint, RoundedCornerShape(1.dp)),
            )
        }
    }
}

/** Left panel of the wide hero: the app's surface colour dissolving into the cover with particles. */
@Composable
private fun HeroWideScrim() {
    val surface = MaterialTheme.colorScheme.surface
    // Fixed dissolve "particles" so the transition looks organic without recomputing each frame.
    val particles = remember {
        val random = Random(42)
        List(90) { Triple(random.nextFloat(), random.nextFloat(), 0.6f + random.nextFloat() * 2.6f) }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        // Inverted from the old layout: the cover is on the left and the player on the right, so
        // the surface now fades in towards the player instead of away from it.
        val fadeStart = size.width * 0.38f
        val solidStart = size.width * WIDE_MEDIA_WIDTH
        drawRect(
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to Color.Transparent,
                    (fadeStart / size.width).coerceAtLeast(0.01f) to Color.Transparent,
                    0.48f to surface.copy(alpha = 0.55f),
                    0.52f to surface.copy(alpha = 0.85f),
                    (solidStart / size.width).coerceAtMost(0.99f) to surface,
                    1f to surface,
                ),
                startX = 0f,
                endX = size.width,
            ),
            size = size,
        )
        val band = solidStart - fadeStart
        particles.forEach { (fractionX, fractionY, radiusDp) ->
            drawCircle(
                color = surface.copy(alpha = fractionX * 0.8f),
                radius = radiusDp.dp.toPx(),
                center = Offset(fadeStart + fractionX * band, fractionY * size.height),
            )
        }
    }
}

/** Cover under the title while the preview plays, using the entry backdrop appearance settings. */
@Composable
private fun HeroCoverBackdrop(coverUrl: String?, modifier: Modifier = Modifier) {
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val opacity by uiPreferences.entryBackdropOpacity().collectPreferenceState()
    val blur by uiPreferences.entryBackdropBlur().collectPreferenceState()
    val dim by uiPreferences.entryBackdropDim().collectPreferenceState()
    val surface = MaterialTheme.colorScheme.surface
    Box(modifier.clip(RoundedCornerShape(8.dp))) {
        AsyncImage(
            model = coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, surface, surface)))
                }
                .blur(blur.dp)
                .alpha(opacity / 100f),
        )
        if (dim > 0) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = dim / 100f)),
            )
        }
    }
}

/** One MPV surface for the resolved preview; destroyed when the page leaves the composition. */
@Composable
private fun HeroPreviewSurface(
    controller: HeroPreviewController,
    preview: StandaloneFeedScreenModel.HeroPreview?,
    contentKey: String,
    resumeSeconds: Double? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    key(contentKey) {
        val view = remember {
            (LayoutInflater.from(context).inflate(R.layout.hero_preview_player, null) as AniyomiMPVView)
                .apply {
                    // The hero handles gestures in Compose; the native surface must not swallow them.
                    isClickable = false
                    isFocusable = false
                }
        }
        // Capture the resume position once per preview so the per-second updates don't reload it.
        val startAt = remember(preview?.key) { resumeSeconds }
        DisposableEffect(view, contentKey) {
            // Attach before the hoster URL is known: preparing libmpv and the surface here takes
            // time, and the full player starts it while resolving. The cover stays on top.
            controller.attach(view)
            onDispose { controller.release(view) }
        }
        // Guarantee the surface plays the preview currently shown, even if the view is reused.
        LaunchedEffect(preview?.key) {
            preview?.let { controller.play(it, startAt) }
        }
        AndroidView(
            factory = { view },
            modifier = modifier,
        )
    }
}

/** Swallows horizontal leftovers so dragging a Home strip never slides the whole Explore. */
private val StripNestedScroll = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        return Offset(available.x, 0f)
    }
}

/**
 * Material 3 multi-browse carousel for the Home strips: the neighbours peek in and slide as a
 * single surface (the system AniTail uses). The classic flat row stays available in settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedCarouselRow(
    items: List<StandaloneFeedScreenModel.FeedItem>,
    hasMore: Boolean,
    isLoadingMore: Boolean,
    onLoadMore: () -> Unit,
    libraryKeys: Set<String>,
    onClick: (StandaloneFeedScreenModel.FeedItem) -> Unit,
    ranked: Boolean = false,
) {
    // The pager inside CarouselState keeps the item-count lambda from its first composition, so a
    // plain `{ items.size + 1 }` froze the count and stopped loading more. Reading a mutable state
    // inside the lambda makes the count grow with the list.
    val dynamicCount = remember { mutableIntStateOf(items.size + 1) }
    SideEffect { dynamicCount.intValue = items.size + 1 }
    val carouselState = rememberCarouselState { dynamicCount.intValue }
    // Small rows preload a second page immediately; the sentinel below handles the rest.
    LaunchedEffect(items.size, hasMore, isLoadingMore) {
        if (hasMore && !isLoadingMore && items.size < 12) {
            onLoadMore()
        }
    }
    HorizontalMultiBrowseCarousel(
        state = carouselState,
        preferredItemWidth = 132.dp,
        itemSpacing = 12.dp,
        modifier = Modifier
            .fillMaxWidth()
            .nestedScroll(StripNestedScroll)
            .padding(horizontal = 16.dp),
    ) { index ->
        val item = items.getOrNull(index)
        if (item == null) {
            // A real (sizeable) end card instead of an empty slot: the carousel can always scroll
            // to it, and composing it loads the next page like the classic row's sentinel did.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (hasMore) {
                    CircularProgressIndicator()
                    // Re-evaluate after every attempt: a page can add zero or one card, and the
                    // carousel must be able to ask for the next one without switching views.
                    LaunchedEffect(items.size, isLoadingMore, hasMore) {
                        if (hasMore && !isLoadingMore) onLoadMore()
                    }
                }
            }
        } else {
            FeedCard(
                item = item,
                isInLibrary = item.isInLibrary(libraryKeys),
                onClick = { onClick(item) },
                rank = if (ranked) index + 1 else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .maskClip(RoundedCornerShape(8.dp)),
            )
        }
    }
}

@Composable
internal fun FeedCard(
    item: StandaloneFeedScreenModel.FeedItem,
    isInLibrary: Boolean,
    onClick: () -> Unit,
    rank: Int? = null,
    modifier: Modifier = Modifier.width(120.dp),
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Box {
            AsyncImage(
                model = item.coverUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = if (rank != null) 10.dp else 0.dp)
                    .height(170.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
            if (isInLibrary) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp),
                ) {
                    InLibraryBadge(enabled = true)
                }
            }
            if (item.rating.isNotBlank()) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(text = item.rating, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (item.available == false) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.9f),
                ) {
                    Text(
                        text = stringResource(MR.strings.standalone_feed_not_available),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (rank != null) {
                Text(
                    text = rank.toString().padStart(2, '0'),
                    style = TextStyle(
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Black,
                        drawStyle = Stroke(width = 3f, join = StrokeJoin.Round),
                    ),
                    color = Color.White.copy(alpha = 0.48f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(bottom = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ContinueCard(
    item: StandaloneFeedScreenModel.ContinueItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .width(220.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = item.coverUrl,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(64.dp)
                .height(90.dp),
        )
        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(text = item.subtitle, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun FeedSettingsDialog(
    state: StandaloneFeedScreenModel.State,
    onDismiss: () -> Unit,
    onToggleFeatured: () -> Unit,
    onToggleContinue: () -> Unit,
    onToggleRecommended: () -> Unit,
    onTogglePopular: () -> Unit,
    onToggleAutoScrollHero: () -> Unit,
    onToggleOnlyAvailable: () -> Unit,
    onSetItemsPerSection: (Int) -> Unit,
    showOnlyAvailable: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.standalone_feed_settings)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StandaloneSyncToggle()
                SwitchRow(
                    label = stringResource(MR.strings.standalone_feed_show_featured),
                    checked = state.showFeatured,
                    onCheckedChange = onToggleFeatured,
                )
                SwitchRow(
                    label = stringResource(MR.strings.standalone_feed_show_continue),
                    checked = state.showContinue,
                    onCheckedChange = onToggleContinue,
                )
                SwitchRow(
                    label = stringResource(MR.strings.standalone_feed_show_recommended),
                    checked = state.showRecommended,
                    onCheckedChange = onToggleRecommended,
                )
                SwitchRow(
                    label = stringResource(MR.strings.standalone_feed_show_popular),
                    checked = state.showPopular,
                    onCheckedChange = onTogglePopular,
                )
                SwitchRow(
                    label = stringResource(MR.strings.standalone_feed_auto_scroll),
                    checked = state.autoScrollHero,
                    onCheckedChange = onToggleAutoScrollHero,
                )
                if (showOnlyAvailable) {
                    SwitchRow(
                        label = stringResource(MR.strings.standalone_feed_only_available),
                        checked = state.onlyAvailable,
                        onCheckedChange = onToggleOnlyAvailable,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(
                            MR.strings.standalone_feed_items_per_section,
                            state.itemsPerSection,
                        ),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { onSetItemsPerSection(state.itemsPerSection - 1) }) {
                        Text("−")
                    }
                    TextButton(onClick = { onSetItemsPerSection(state.itemsPerSection + 1) }) {
                        Text("+")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Switch(checked = checked, onCheckedChange = { onCheckedChange() })
    }
}
