package eu.kanade.tachiyomi.ui.download

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.NestedMenuItem
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.download.DownloadQueueKind
import eu.kanade.tachiyomi.data.download.DownloadQueueTracker
import eu.kanade.tachiyomi.data.download.selectInitialQueuePage
import eu.kanade.tachiyomi.data.download.selectPendingQueueKind
import eu.kanade.tachiyomi.ui.download.anime.AnimeDownloadHeaderItem
import eu.kanade.tachiyomi.ui.download.anime.AnimeDownloadIssuesScreen
import eu.kanade.tachiyomi.ui.download.anime.AnimeDownloadQueueScreenModel
import eu.kanade.tachiyomi.ui.download.anime.animeDownloadTab
import eu.kanade.tachiyomi.ui.download.manga.MangaDownloadHeaderItem
import eu.kanade.tachiyomi.ui.download.manga.MangaDownloadQueueScreenModel
import eu.kanade.tachiyomi.ui.download.manga.mangaDownloadTab
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.components.Pill
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TabText
import tachiyomi.presentation.core.i18n.stringResource

data object DownloadsTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current.key == key
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_history_enter)
            return TabOptions(
                index = 6u,
                title = stringResource(MR.strings.label_download_queue),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val animeScreenModel = rememberScreenModel { AnimeDownloadQueueScreenModel() }
        val mangaScreenModel = rememberScreenModel { MangaDownloadQueueScreenModel(novelOnly = false) }
        val novelScreenModel = rememberScreenModel(tag = "novel-download-queue") {
            MangaDownloadQueueScreenModel(novelOnly = true)
        }
        val animeDownloadList by animeScreenModel.state.collectAsState()
        val mangaDownloadList by mangaScreenModel.state.collectAsState()
        val novelDownloadList by novelScreenModel.state.collectAsState()
        val animeDownloadCount by remember {
            derivedStateOf { animeDownloadList.sumOf { it.subItems.size } }
        }
        val mangaDownloadCount by remember {
            derivedStateOf { mangaDownloadList.sumOf { it.subItems.size } }
        }
        val novelDownloadCount by remember {
            derivedStateOf { novelDownloadList.sumOf { it.subItems.size } }
        }

        val trackerState by DownloadQueueTracker.state.collectAsState()
        val animeHasDownloads = animeDownloadList.isNotEmpty()
        val mangaHasDownloads = mangaDownloadList.isNotEmpty()
        val novelHasDownloads = novelDownloadList.isNotEmpty()
        val pendingKinds = remember(animeHasDownloads, mangaHasDownloads, novelHasDownloads) {
            buildSet {
                if (animeHasDownloads) add(DownloadQueueKind.ANIME)
                if (mangaHasDownloads) add(DownloadQueueKind.MANGA)
                if (novelHasDownloads) add(DownloadQueueKind.NOVEL)
            }
        }
        val initialPage = remember {
            selectInitialQueuePage(
                pendingKinds = pendingKinds,
                lastQueuedKind = trackerState.lastQueuedKind,
                order = trackerState.order,
            )
        }
        val state = rememberPagerState(initialPage = initialPage) { QUEUE_TAB_COUNT }
        val currentDownloadCount = when (state.currentPage) {
            TAB_ANIME -> animeDownloadCount
            TAB_MANGA -> mangaDownloadCount
            TAB_NOVEL -> novelDownloadCount
            else -> 0
        }
        val snackbarHostState = remember { SnackbarHostState() }

        // Follow the queue automatically until the user picks or drags a tab manually.
        var autoFollow by remember { mutableStateOf(true) }
        var autoScrolling by remember { mutableStateOf(false) }
        var initialPageApplied by remember { mutableStateOf(false) }

        LaunchedEffect(pendingKinds, trackerState, autoFollow) {
            if (!autoFollow || pendingKinds.isEmpty()) return@LaunchedEffect
            if (!initialPageApplied) {
                initialPageApplied = true
                val initial = selectInitialQueuePage(
                    pendingKinds = pendingKinds,
                    lastQueuedKind = trackerState.lastQueuedKind,
                    order = trackerState.order,
                )
                if (state.currentPage != initial) {
                    autoScrolling = true
                    try {
                        state.animateScrollToPage(initial)
                    } finally {
                        autoScrolling = false
                    }
                }
                return@LaunchedEffect
            }
            val currentKind = DownloadQueueKind.entries.getOrNull(state.currentPage) ?: return@LaunchedEffect
            if (currentKind in pendingKinds) return@LaunchedEffect
            val nextKind = selectPendingQueueKind(
                pendingKinds = pendingKinds,
                lastQueuedKind = trackerState.lastQueuedKind,
                order = trackerState.order,
            ) ?: return@LaunchedEffect
            autoScrolling = true
            try {
                state.animateScrollToPage(nextKind.ordinal)
            } finally {
                autoScrolling = false
            }
        }

        LaunchedEffect(state) {
            snapshotFlow { state.isScrollInProgress }
                .distinctUntilChanged()
                .collect { isScrolling ->
                    if (isScrolling && !autoScrolling) {
                        autoFollow = false
                    }
                }
        }

        val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
        var fabExpanded by remember { mutableStateOf(true) }
        val nestedScrollConnection = remember {
            // All this lines just for fab state :/
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    fabExpanded = available.y >= 0
                    return scrollBehavior.nestedScrollConnection.onPreScroll(available, source)
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    return scrollBehavior.nestedScrollConnection.onPostScroll(consumed, available, source)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    return scrollBehavior.nestedScrollConnection.onPreFling(available)
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    return scrollBehavior.nestedScrollConnection.onPostFling(consumed, available)
                }
            }
        }

        Scaffold(
            topBar = {
                AppBar(
                    titleContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(MR.strings.label_download_queue),
                                maxLines = 1,
                                modifier = Modifier.weight(1f, false),
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (currentDownloadCount > 0) {
                                val pillAlpha = if (isSystemInDarkTheme()) 0.12f else 0.08f
                                Pill(
                                    text = "$currentDownloadCount",
                                    modifier = Modifier.padding(start = 4.dp),
                                    color = MaterialTheme.colorScheme.onBackground
                                        .copy(alpha = pillAlpha),
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    },
                    navigateUp = navigator::pop,
                    actions = {
                        when (state.currentPage) {
                            TAB_ANIME -> AnimeActions(animeScreenModel, animeDownloadList)
                            TAB_MANGA -> MangaActions(mangaScreenModel, mangaDownloadList)
                            TAB_NOVEL -> MangaActions(novelScreenModel, novelDownloadList)
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
            floatingActionButton = {
                AnimatedVisibility(
                    visible = when (state.currentPage) {
                        TAB_ANIME -> animeDownloadList.isNotEmpty()
                        TAB_MANGA -> mangaDownloadList.isNotEmpty()
                        TAB_NOVEL -> novelDownloadList.isNotEmpty()
                        else -> false
                    },
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    val animeIsRunning by animeScreenModel.isDownloaderRunning.collectAsState()
                    val mangaIsRunning by mangaScreenModel.isDownloaderRunning.collectAsState()
                    val isAnimePage = state.currentPage == TAB_ANIME
                    val isRunning = if (isAnimePage) animeIsRunning else mangaIsRunning
                    ExtendedFloatingActionButton(
                        text = {
                            val id = when (state.currentPage) {
                                TAB_ANIME -> if (animeIsRunning) {
                                    AYMR.strings.action_stop
                                } else {
                                    AYMR.strings.action_continue
                                }
                                TAB_MANGA -> if (mangaIsRunning) {
                                    MR.strings.action_pause
                                } else {
                                    MR.strings.action_resume
                                }
                                TAB_NOVEL -> if (mangaIsRunning) {
                                    MR.strings.action_pause
                                } else {
                                    MR.strings.action_resume
                                }
                                else -> MR.strings.action_pause
                            }
                            Text(text = stringResource(id))
                        },
                        icon = {
                            val icon = if (isRunning) Icons.Outlined.Pause else Icons.Filled.PlayArrow
                            Icon(imageVector = icon, contentDescription = null)
                        },
                        onClick = {
                            when (state.currentPage) {
                                TAB_ANIME -> if (animeIsRunning) {
                                    animeScreenModel.pauseDownloads()
                                } else {
                                    animeScreenModel.startDownloads()
                                }

                                TAB_MANGA -> if (mangaIsRunning) {
                                    mangaScreenModel.pauseDownloads()
                                } else {
                                    mangaScreenModel.startDownloads()
                                }

                                TAB_NOVEL -> if (mangaIsRunning) {
                                    novelScreenModel.pauseDownloads()
                                } else {
                                    novelScreenModel.startDownloads()
                                }
                            }
                        },
                        expanded = fabExpanded,
                    )
                }
            },
        ) { contentPadding ->
            Column(
                modifier = Modifier.padding(
                    top = contentPadding.calculateTopPadding(),
                    start = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
                    end = contentPadding.calculateEndPadding(LocalLayoutDirection.current),
                ),
            ) {
                PrimaryTabRow(
                    selectedTabIndex = state.currentPage,
                    modifier = Modifier.zIndex(1f),
                ) {
                    listOf(
                        Tab(
                            selected = state.currentPage == TAB_ANIME,
                            onClick = {
                                autoFollow = false
                                scope.launch { state.animateScrollToPage(TAB_ANIME) }
                            },
                            text = {
                                TabText(
                                    text = stringResource(AYMR.strings.label_anime),
                                    badgeCount = animeDownloadCount,
                                )
                            },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        Tab(
                            selected = state.currentPage == TAB_MANGA,
                            onClick = {
                                autoFollow = false
                                scope.launch { state.animateScrollToPage(TAB_MANGA) }
                            },
                            text = {
                                TabText(
                                    text = stringResource(AYMR.strings.label_manga),
                                    badgeCount = mangaDownloadCount,
                                )
                            },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        Tab(
                            selected = state.currentPage == TAB_NOVEL,
                            onClick = {
                                autoFollow = false
                                scope.launch { state.animateScrollToPage(TAB_NOVEL) }
                            },
                            text = {
                                TabText(
                                    text = stringResource(AYMR.strings.label_novel),
                                    badgeCount = novelDownloadCount,
                                )
                            },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                }

                HorizontalPager(
                    modifier = Modifier.fillMaxSize(),
                    state = state,
                    verticalAlignment = Alignment.Top,
                    pageNestedScrollConnection = nestedScrollConnection,
                ) { page ->
                    when (page) {
                        TAB_ANIME -> animeDownloadTab(
                            nestedScrollConnection,
                        ).content(
                            PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                            snackbarHostState,
                        )
                        TAB_MANGA -> mangaDownloadTab(
                            nestedScrollConnection,
                            novelOnly = false,
                        ).content(
                            PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                            snackbarHostState,
                        )
                        TAB_NOVEL -> mangaDownloadTab(
                            nestedScrollConnection,
                            novelOnly = true,
                        ).content(
                            PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                            snackbarHostState,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun AnimeActions(
        animeScreenModel: AnimeDownloadQueueScreenModel,
        animeDownloadList: List<AnimeDownloadHeaderItem>,
    ) {
        val navigator = LocalNavigator.currentOrThrow
        val issuesAction = AppBar.OverflowAction(
            title = stringResource(TLMR.strings.label_recent_download_issues),
            onClick = { navigator.push(AnimeDownloadIssuesScreen()) },
        )
        if (animeDownloadList.isEmpty()) {
            AppBarActions(persistentListOf(issuesAction))
            return
        }
        var sortExpanded by remember { mutableStateOf(false) }
        val onDismissRequest = { sortExpanded = false }
        DropdownMenu(
            expanded = sortExpanded,
            onDismissRequest = onDismissRequest,
        ) {
            NestedMenuItem(
                text = { Text(text = stringResource(MR.strings.action_order_by_upload_date)) },
                children = { closeMenu ->
                    DropdownMenuItem(
                        text = { Text(text = stringResource(MR.strings.action_newest)) },
                        onClick = {
                            animeScreenModel.reorderQueue(
                                { it.download.episode.dateUpload },
                                true,
                            )
                            closeMenu()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = stringResource(MR.strings.action_oldest)) },
                        onClick = {
                            animeScreenModel.reorderQueue(
                                { it.download.episode.dateUpload },
                                false,
                            )
                            closeMenu()
                        },
                    )
                },
            )
            NestedMenuItem(
                text = {
                    Text(
                        text = stringResource(AYMR.strings.action_order_by_episode_number),
                    )
                },
                children = { closeMenu ->
                    DropdownMenuItem(
                        text = { Text(text = stringResource(MR.strings.action_asc)) },
                        onClick = {
                            animeScreenModel.reorderQueue(
                                { it.download.episode.episodeNumber },
                                false,
                            )
                            closeMenu()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = stringResource(MR.strings.action_desc)) },
                        onClick = {
                            animeScreenModel.reorderQueue(
                                { it.download.episode.episodeNumber },
                                true,
                            )
                            closeMenu()
                        },
                    )
                },
            )
        }

        AppBarActions(
            persistentListOf(
                AppBar.Action(
                    title = stringResource(MR.strings.action_sort),
                    icon = Icons.AutoMirrored.Outlined.Sort,
                    onClick = { sortExpanded = true },
                ),
                AppBar.OverflowAction(
                    title = stringResource(MR.strings.action_cancel_all),
                    onClick = { animeScreenModel.clearQueue() },
                ),
                issuesAction,
            ),
        )
    }

    @Composable
    private fun MangaActions(
        mangaScreenModel: MangaDownloadQueueScreenModel,
        mangaDownloadList: List<MangaDownloadHeaderItem>,
    ) {
        if (mangaDownloadList.isNotEmpty()) {
            var sortExpanded by remember { mutableStateOf(false) }
            val onDismissRequest = { sortExpanded = false }
            DropdownMenu(
                expanded = sortExpanded,
                onDismissRequest = onDismissRequest,
            ) {
                NestedMenuItem(
                    text = { Text(text = stringResource(MR.strings.action_order_by_upload_date)) },
                    children = { closeMenu ->
                        DropdownMenuItem(
                            text = { Text(text = stringResource(MR.strings.action_newest)) },
                            onClick = {
                                mangaScreenModel.reorderQueue(
                                    { it.download.chapter.dateUpload },
                                    true,
                                )
                                closeMenu()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(MR.strings.action_oldest)) },
                            onClick = {
                                mangaScreenModel.reorderQueue(
                                    { it.download.chapter.dateUpload },
                                    false,
                                )
                                closeMenu()
                            },
                        )
                    },
                )
                NestedMenuItem(
                    text = {
                        Text(
                            text = stringResource(MR.strings.action_order_by_chapter_number),
                        )
                    },
                    children = { closeMenu ->
                        DropdownMenuItem(
                            text = { Text(text = stringResource(MR.strings.action_asc)) },
                            onClick = {
                                mangaScreenModel.reorderQueue(
                                    { it.download.chapter.chapterNumber },
                                    false,
                                )
                                closeMenu()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(MR.strings.action_desc)) },
                            onClick = {
                                mangaScreenModel.reorderQueue(
                                    { it.download.chapter.chapterNumber },
                                    true,
                                )
                                closeMenu()
                            },
                        )
                    },
                )
            }

            AppBarActions(
                persistentListOf(
                    AppBar.Action(
                        title = stringResource(MR.strings.action_sort),
                        icon = Icons.AutoMirrored.Outlined.Sort,
                        onClick = { sortExpanded = true },
                    ),
                    AppBar.OverflowAction(
                        title = stringResource(MR.strings.action_cancel_all),
                        onClick = { mangaScreenModel.clearQueue() },
                    ),
                ),
            )
        }
    }
}

private const val QUEUE_TAB_COUNT = 3
private const val TAB_ANIME = 0
private const val TAB_MANGA = 1
private const val TAB_NOVEL = 2
