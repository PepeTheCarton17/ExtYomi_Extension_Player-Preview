package eu.kanade.tachiyomi.ui.browse

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.ExploreSection
import eu.kanade.domain.ui.model.ExploreSectionGroup
import eu.kanade.domain.ui.model.ExploreSwipeMode
import eu.kanade.domain.ui.model.HomeFeedStyle
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.domain.ui.model.exploreSectionEnabled
import eu.kanade.domain.ui.model.orderedExploreSections
import eu.kanade.domain.ui.model.resolveDefaultExploreSection
import eu.kanade.domain.ui.model.visibleExploreSections
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.components.TabbedScreen
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.browse.anime.extension.AnimeExtensionsScreenModel
import eu.kanade.tachiyomi.ui.browse.anime.extension.animeExtensionsTab
import eu.kanade.tachiyomi.ui.browse.anime.migration.sources.migrateAnimeSourceTab
import eu.kanade.tachiyomi.ui.browse.anime.source.animeSourcesTab
import eu.kanade.tachiyomi.ui.browse.anime.source.globalsearch.GlobalAnimeSearchScreen
import eu.kanade.tachiyomi.ui.browse.manga.extension.MangaExtensionsScreenModel
import eu.kanade.tachiyomi.ui.browse.manga.extension.mangaExtensionsTab
import eu.kanade.tachiyomi.ui.browse.manga.migration.sources.migrateMangaSourceTab
import eu.kanade.tachiyomi.ui.browse.manga.source.globalsearch.GlobalMangaSearchScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.mangaSourcesTab
import eu.kanade.tachiyomi.ui.browse.novel.migrateNovelSourceTab
import eu.kanade.tachiyomi.ui.browse.novel.novelExtensionsTab
import eu.kanade.tachiyomi.ui.browse.novel.novelSourcesTab
import eu.kanade.tachiyomi.ui.browse.standalone.standaloneAppsTab
import eu.kanade.tachiyomi.ui.home.HomeFeedTab
import eu.kanade.tachiyomi.ui.home.HomeFeedTabContent
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.loader.NovelSourceCompat
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

data object BrowseTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current is BrowseTab
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_browse_enter)
            return TabOptions(
                index = 3u,
                title = stringResource(MR.strings.browse),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    // Explore's pages are built inside Content(); these fields let onReselect know the page and
    // media currently shown, whether grouping is active, and which sections each page hosts.
    private var currentPage = 0
    private var currentMedia = 0
    private var groupedExplore = false
    private var pages: List<ExplorePagePlan> = emptyList()

    override suspend fun onReselect(navigator: Navigator) {
        val plan = pages.getOrNull(currentPage)
        if (plan == null) {
            // Unknown page falls back to anime, like the old behaviour.
            navigator.push(GlobalAnimeSearchScreen())
            return
        }
        // The Home feed can sit anywhere in Explore. Re-tapping Explore there must open the feed's
        // own search instead of a global source search.
        if (ExploreSection.Home in plan.sections) {
            if (HomeFeedTab.feedSearchQuery.value == null) {
                HomeFeedTab.feedSearchQuery.value = ""
            }
            return
        }
        // "Apps" is not a media page; there is nothing to search there.
        if (ExploreSection.StandaloneApps in plan.sections) return

        val media = if (groupedExplore && plan.group != null) {
            val groupMedia = plan.sections.mapNotNull { it.media }
            if (currentMedia in groupMedia) currentMedia else groupMedia.firstOrNull()
        } else {
            plan.sections.firstOrNull()?.media
        }
        when (media) {
            1 -> navigator.push(GlobalMangaSearchScreen())
            2 -> navigator.push(GlobalMangaSearchScreen(novelOnly = true))
            else -> navigator.push(GlobalAnimeSearchScreen())
        }
    }

    private val switchToSectionChannel = Channel<ExploreSection>(1, BufferOverflow.DROP_OLDEST)

    fun showExtension() {
        switchToSectionChannel.trySend(ExploreSection.ExtensionsManga)
    }

    fun showAnimeExtension() {
        switchToSectionChannel.trySend(ExploreSection.ExtensionsAnime)
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current

        // Hoisted for extensions tab's search bar
        // Manga extensions exclude novel extensions (they show in the Novel extensions tab instead).
        val mangaExtensionsScreenModel = rememberScreenModel {
            MangaExtensionsScreenModel(packageFilter = { !NovelSourceCompat.isNovelExtensionPkg(it) })
        }
        val mangaExtensionsState by mangaExtensionsScreenModel.state.collectAsState()

        val novelExtensionsScreenModel = rememberScreenModel("novel-extensions") {
            MangaExtensionsScreenModel(packageFilter = { NovelSourceCompat.isNovelExtensionPkg(it) })
        }

        val animeExtensionsScreenModel = rememberScreenModel { AnimeExtensionsScreenModel() }
        val animeExtensionsState by animeExtensionsScreenModel.state.collectAsState()

        // Explore also hosts the new Home feed and, optionally, the standalone apps. Both keep
        // their own visibility preference; the helper skips Home while it is in the bottom bar and
        // standalone apps inside generated apps.
        val uiPreferences: UiPreferences = remember { Injekt.get<UiPreferences>() }
        val exploreShowNewHome by uiPreferences.exploreShowNewHome().collectPreferenceAsState()
        val navTabs by uiPreferences.bottomNavTabs().collectPreferenceAsState()
        val homeFeedStyle by uiPreferences.homeFeedStyle().collectPreferenceAsState()
        val nekoyomiHome = homeFeedStyle == HomeFeedStyle.NEKOYOMI
        val showStandaloneApps by uiPreferences.exploreShowStandaloneApps().collectPreferenceAsState()
        val exploreHiddenSections by uiPreferences.exploreHiddenSections().collectPreferenceAsState()
        val exploreOrder by uiPreferences.exploreOrder().collectPreferenceAsState()
        val exploreDefaultSection by uiPreferences.exploreDefaultSection().collectPreferenceAsState()
        val invertSwipe by uiPreferences.exploreInvertSwipe().collectPreferenceAsState()
        val groupMedia by uiPreferences.exploreGroupMedia().collectPreferenceAsState()
        val exploreSwipeMode by uiPreferences.exploreSwipeMode().collectPreferenceAsState()

        val standalone = StandaloneScope.isActive
        val visibleSections = visibleExploreSections(
            order = exploreOrder,
            showNewHome = exploreShowNewHome,
            showStandaloneApps = showStandaloneApps,
            hiddenSections = exploreHiddenSections,
            homeInBottomNav = NavTab.Home.prefKey in navTabs,
            standalone = standalone,
        ).ifEmpty {
            // If the only enabled section is Home and it also lives in the bottom bar, keep it
            // here instead of falling back to a section the user hid.
            orderedExploreSections(exploreOrder)
                .filter { section ->
                    (!standalone || section != ExploreSection.StandaloneApps) &&
                        exploreSectionEnabled(
                            section = section,
                            showNewHome = exploreShowNewHome,
                            showStandaloneApps = showStandaloneApps,
                            hiddenSections = exploreHiddenSections,
                        )
                }
                .ifEmpty { listOf(ExploreSection.Home) }
        }

        // Each media tab carries its own search binding (see TabContent.onChangeSearchQuery), so
        // their order no longer depends on the legacy currentPage % 2 parity in TabbedScreen.
        val animeSources = animeSourcesTab()
        val mangaSources = mangaSourcesTab()
        val novelSources = novelSourcesTab()
        val animeExtensions = animeExtensionsTab(animeExtensionsScreenModel)
        val mangaExtensions = mangaExtensionsTab(mangaExtensionsScreenModel)
        val novelExtensions = novelExtensionsTab(novelExtensionsScreenModel)
        val migrateAnime = migrateAnimeSourceTab()
        val migrateManga = migrateMangaSourceTab()
        val migrateNovel = migrateNovelSourceTab()

        val sectionTabs = buildList {
            if (ExploreSection.Home in visibleSections) {
                add(
                    ExploreSection.Home to homeFeedTab(
                        nekoyomi = nekoyomiHome,
                        searchQuery = HomeFeedTab.feedSearchQuery.value,
                        onChangeSearchQuery = { HomeFeedTab.feedSearchQuery.value = it },
                        searchExtensions = HomeFeedTab.feedSearchExtensions.value,
                        onSearchExtensionsChange = {
                            HomeFeedTab.feedSearchExtensions.value = it
                            if (it) HomeFeedTab.feedSearchNonce.value++
                        },
                        searchNonce = HomeFeedTab.feedSearchNonce.value,
                    ),
                )
            }
            add(ExploreSection.SourcesAnime to animeSources)
            add(ExploreSection.SourcesManga to mangaSources)
            add(ExploreSection.SourcesNovel to novelSources)
            add(ExploreSection.ExtensionsAnime to animeExtensions)
            add(ExploreSection.ExtensionsManga to mangaExtensions)
            add(ExploreSection.ExtensionsNovel to novelExtensions)
            add(ExploreSection.MigrateAnime to migrateAnime)
            add(ExploreSection.MigrateManga to migrateManga)
            add(ExploreSection.MigrateNovel to migrateNovel)
            if (ExploreSection.StandaloneApps in visibleSections) {
                add(ExploreSection.StandaloneApps to standaloneAppsTab())
            }
        }.toMap()

        // Flat mode: one page per visible section. Grouped mode: sections sharing a group collapse
        // into one page placed where its first member appears; Home/Apps stay individual pages.
        val pagePlans = if (groupMedia) {
            val groupedSections = LinkedHashMap<ExploreSectionGroup, MutableList<ExploreSection>>()
            visibleSections.forEach { section ->
                section.group?.let { group ->
                    groupedSections.getOrPut(group) { mutableListOf() }.add(section)
                }
            }
            buildList {
                val emittedGroups = mutableSetOf<ExploreSectionGroup>()
                visibleSections.forEach { section ->
                    val group = section.group
                    if (group == null) {
                        add(ExplorePagePlan(sections = listOf(section), group = null))
                    } else if (emittedGroups.add(group)) {
                        add(
                            ExplorePagePlan(
                                sections = groupedSections[group].orEmpty(),
                                group = group,
                            ),
                        )
                    }
                }
            }
        } else {
            visibleSections.map { ExplorePagePlan(sections = listOf(it), group = null) }
        }

        val defaultSection = resolveDefaultExploreSection(exploreDefaultSection, visibleSections)
        val defaultPage = pagePlans.indexOfFirst { plan ->
            defaultSection != null && defaultSection in plan.sections
        }.coerceAtLeast(0)
        // Shared by the grouped tabs so switching anime/manga/novel in one also switches the
        // others, and so re-tapping Explore searches the media the user is looking at.
        val initialMedia = defaultSection?.media ?: currentMedia
        var mediaIndex by remember { mutableIntStateOf(initialMedia) }
        LaunchedEffect(mediaIndex) { currentMedia = mediaIndex }

        val tabs = buildList {
            pagePlans.forEach { plan ->
                val group = plan.group
                if (group == null) {
                    add(sectionTabs.getValue(plan.sections.first()))
                } else {
                    add(
                        groupedMediaTab(
                            titleRes = group.titleRes,
                            mediaTabs = plan.sections.mapNotNull { section ->
                                val media = section.media ?: return@mapNotNull null
                                val tabContent = sectionTabs[section] ?: return@mapNotNull null
                                MediaTab(media = media, tab = tabContent)
                            },
                            invertSwipe = invertSwipe,
                            swipeMedia = exploreSwipeMode == ExploreSwipeMode.MEDIA,
                            selectedMedia = mediaIndex,
                            onMediaSelected = { mediaIndex = it },
                        ),
                    )
                }
            }
        }.toImmutableList()
        val homePageIndex = pagePlans.indexOfFirst { ExploreSection.Home in it.sections }

        val state = rememberPagerState(initialPage = defaultPage) { tabs.size }
        // Keep onReselect aware of the page and media currently shown by Explore.
        LaunchedEffect(state.currentPage, groupMedia, pagePlans) {
            groupedExplore = groupMedia
            pages = pagePlans
            currentPage = state.currentPage
            if (!groupMedia) {
                val media = pagePlans.getOrNull(state.currentPage)?.sections?.firstOrNull()?.media
                if (media != null) {
                    currentMedia = media
                    mediaIndex = media
                }
            }
        }
        // Turning sections on/off changes the number of pages; keep the index in range.
        LaunchedEffect(tabs.size) {
            if (state.currentPage > tabs.lastIndex) {
                state.scrollToPage(tabs.lastIndex.coerceAtLeast(0))
            }
        }
        // Leave the feed's inline search when the user moves to another Explore page or hides Home.
        LaunchedEffect(state.currentPage, homePageIndex, exploreShowNewHome) {
            if (!exploreShowNewHome) {
                HomeFeedTab.feedSearchQuery.value = null
            } else if (homePageIndex >= 0 && state.currentPage != homePageIndex) {
                HomeFeedTab.feedSearchQuery.value = null
            }
        }

        TabbedScreen(
            titleRes = MR.strings.browse,
            tabs = tabs,
            state = state,
            mangaSearchQuery = mangaExtensionsState.searchQuery,
            onChangeMangaSearchQuery = mangaExtensionsScreenModel::search,
            animeSearchQuery = animeExtensionsState.searchQuery,
            onChangeAnimeSearchQuery = animeExtensionsScreenModel::search,
            scrollable = true,
            reverseLayout = invertSwipe,
        )
        // Extension shortcuts target their own section; when hidden, fall back to the first visible
        // extension page (or to the first member of the grouped Extensions tab).
        LaunchedEffect(groupMedia, pagePlans) {
            switchToSectionChannel.receiveAsFlow()
                .collectLatest { targetSection ->
                    val targetPlan = pagePlans.firstOrNull { targetSection in it.sections }
                        ?: pagePlans.firstOrNull { plan ->
                            plan.sections.any { it.group == ExploreSectionGroup.Extensions }
                        }
                        ?: return@collectLatest
                    val targetPage = pagePlans.indexOf(targetPlan).coerceIn(0, tabs.lastIndex)
                    if (groupMedia && targetPlan.group == ExploreSectionGroup.Extensions) {
                        val membersMedia = targetPlan.sections.mapNotNull { it.media }
                        val targetMedia = targetSection.media
                        val media = if (targetMedia != null && targetMedia in membersMedia) {
                            targetMedia
                        } else {
                            membersMedia.firstOrNull()
                        }
                        if (media != null) mediaIndex = media
                    }
                    state.scrollToPage(targetPage)
                }
        }

        LaunchedEffect(Unit) {
            (context as? MainActivity)?.ready = true
        }
    }
}

/** The new Home feed, shown as the first Explore tab. */
@Composable
private fun homeFeedTab(
    nekoyomi: Boolean,
    searchQuery: String?,
    onChangeSearchQuery: (String?) -> Unit,
    searchExtensions: Boolean,
    onSearchExtensionsChange: (Boolean) -> Unit,
    searchNonce: Int,
): TabContent = TabContent(
    titleRes = MR.strings.label_home,
    ownsAppBar = !nekoyomi,
    hideAppBarTitle = nekoyomi,
    searchEnabled = nekoyomi,
    hideKeyboardAction = true,
    searchQuery = searchQuery,
    onChangeSearchQuery = onChangeSearchQuery,
    onSearch = { onSearchExtensionsChange(true) },
    actions = if (nekoyomi) {
        persistentListOf(
            AppBar.Action(
                title = stringResource(MR.strings.standalone_feed_settings),
                icon = Icons.Filled.Tune,
                onClick = { HomeFeedTab.feedSettingsRequested.value = true },
            ),
        )
    } else {
        persistentListOf()
    },
    content = { padding, _ ->
        // Keep the last cards clear of the floating navigation bar.
        Box(modifier = Modifier.padding(bottom = padding.calculateBottomPadding())) {
            HomeFeedTabContent(
                isExplore = true,
                searchQuery = searchQuery,
                onSearchQueryChange = onChangeSearchQuery,
                searchExtensions = searchExtensions,
                onSearchExtensionsChange = onSearchExtensionsChange,
                searchNonce = searchNonce,
            )
        }
    },
)

/**
 * One Explore tab that hosts the visible anime/manga/novel variants of the same panel (sources,
 * extensions or migrate) behind a chip row and a horizontal pager, sharing the app bar with the
 * current media.
 */
@Composable
private fun groupedMediaTab(
    titleRes: StringResource,
    mediaTabs: List<MediaTab>,
    invertSwipe: Boolean,
    swipeMedia: Boolean,
    selectedMedia: Int,
    onMediaSelected: (Int) -> Unit,
): TabContent {
    val scope = rememberCoroutineScope()
    fun targetIndex(media: Int): Int =
        mediaTabs.indexOfFirst { it.media == media }.let { if (it >= 0) it else 0 }
    // Start on the chip of the shared media when this group has it, otherwise on its first member.
    val pagerState = rememberPagerState(initialPage = targetIndex(selectedMedia)) { mediaTabs.size }
    val currentIndex = pagerState.currentPage.coerceIn(0, mediaTabs.lastIndex.coerceAtLeast(0))
    val current = mediaTabs.getOrNull(currentIndex)?.tab ?: mediaTabs.first().tab
    val mediaKey = mediaTabs.map { it.media }
    // The groups share one media selection: anime/manga/novel stays in sync across Sources,
    // Extensions and Migrate, including when Explore is re-tapped to open the right search.
    LaunchedEffect(selectedMedia, mediaKey) {
        val target = targetIndex(selectedMedia)
        if (pagerState.currentPage != target) pagerState.animateScrollToPage(target)
    }
    // Hiding a section can shrink the group; keep the inner pager within bounds.
    LaunchedEffect(mediaTabs.size) {
        if (mediaTabs.isNotEmpty() && pagerState.currentPage > mediaTabs.lastIndex) {
            pagerState.scrollToPage(mediaTabs.lastIndex)
        }
    }
    val settledPage = pagerState.settledPage
    var reportedInitialPage by remember { mutableStateOf(false) }
    LaunchedEffect(settledPage) {
        if (reportedInitialPage) {
            mediaTabs.getOrNull(settledPage)?.let { onMediaSelected(it.media) }
        } else {
            // The pager is already composed on its initial target; don't overwrite the shared
            // selection from the other groups during the first composition.
            reportedInitialPage = true
        }
    }
    return TabContent(
        titleRes = titleRes,
        searchEnabled = current.searchEnabled,
        searchQuery = current.searchQuery,
        onChangeSearchQuery = current.onChangeSearchQuery,
        actions = current.actions,
        navigateUp = current.navigateUp,
        content = { padding, snackbar ->
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .consumeHorizontalDrags(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    mediaTabs.forEachIndexed { index, mediaTab ->
                        FilterChip(
                            modifier = Modifier.weight(1f),
                            selected = index == currentIndex,
                            onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                            label = {
                                Text(
                                    text = stringResource(mediaLabel(mediaTab.media)),
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    reverseLayout = invertSwipe,
                    // In "between Explore tabs" mode the group pager owns the swipe and the media
                    // is chosen with the chips above.
                    userScrollEnabled = swipeMedia,
                ) { page ->
                    mediaTabs.getOrNull(page)?.let { it.tab.content(padding, snackbar) }
                }
            }
        },
    )
}

private data class ExplorePagePlan(
    val sections: List<ExploreSection>,
    val group: ExploreSectionGroup?,
)

private data class MediaTab(
    val media: Int,
    val tab: TabContent,
)

private fun Modifier.consumeHorizontalDrags(): Modifier = pointerInput(Unit) {
    detectHorizontalDragGestures { change, _ -> change.consume() }
}

private fun mediaLabel(index: Int): StringResource = when (index) {
    1 -> AYMR.strings.label_manga
    2 -> AYMR.strings.label_novel
    else -> AYMR.strings.label_anime
}
