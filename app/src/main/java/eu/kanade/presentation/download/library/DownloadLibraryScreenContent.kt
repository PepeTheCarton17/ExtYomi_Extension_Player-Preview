package eu.kanade.presentation.download.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.tachiyomi.ui.download.library.domain.DownloadTitleSort
import eu.kanade.tachiyomi.ui.download.library.domain.filterAndSortTitles
import eu.kanade.tachiyomi.ui.download.library.domain.largestDownloads
import eu.kanade.tachiyomi.ui.download.library.domain.occupiedBytes
import eu.kanade.tachiyomi.ui.download.library.domain.sourcesOf
import eu.kanade.tachiyomi.ui.download.library.model.DownloadCatalog
import eu.kanade.tachiyomi.ui.download.library.model.DownloadLibraryState
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.download.library.model.DownloadTitle
import eu.kanade.tachiyomi.ui.download.library.model.DownloadVolume
import tachiyomi.i18n.MR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.icons.MaterialSymbols
import tachiyomi.presentation.core.screens.LoadingScreen
import java.text.Collator

@Composable
fun DownloadLibraryScreenContent(
    state: DownloadLibraryState,
    kind: DownloadMediaKind,
    refreshing: Boolean,
    queueCount: Int,
    onSelectKind: (DownloadMediaKind) -> Unit,
    onRefresh: () -> Unit,
    onDeleteTitles: (DownloadMediaKind, Set<Long>) -> Unit,
    onOpenTitle: (DownloadMediaKind, Long) -> Unit,
    onOpenQueue: () -> Unit,
    onNavigateUp: () -> Unit,
    castMiniPlayer: (@Composable () -> Unit)? = null,
    castConnected: Boolean? = null,
    onCastMenuClick: (() -> Unit)? = null,
    onCastSelected: ((List<Long>, () -> Unit) -> Unit)? = null,
) {
    val catalog = (state as? DownloadLibraryState.Ready)?.catalog
    val titles = catalog?.titles?.get(kind).orEmpty()
    val featured = remember(titles) { titles.sortedByDescending { it.count }.take(5) }

    var query by rememberSaveable(kind) { mutableStateOf<String?>(null) }
    var selected by remember(kind) { mutableStateOf(emptySet<Long>()) }
    var visibleIds by remember(kind) { mutableStateOf(emptyList<Long>()) }
    var deleteTargets by remember { mutableStateOf<List<DownloadTitle>>(emptyList()) }
    var deletingAll by remember { mutableStateOf(false) }
    var showStorage by rememberSaveable(kind) { mutableStateOf(false) }

    val showArtwork = featured.isNotEmpty() && query == null && state is DownloadLibraryState.Ready
    val gridState = rememberLazyGridState()

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    val tabs: @Composable () -> Unit = {
        DownloadMediaTabs(
            kind = kind,
            enabled = selected.isEmpty(),
            followsCarousel = showArtwork,
            onSelect = { newKind ->
                selected = emptySet()
                query = null
                onSelectKind(newKind)
            },
        )
        if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
    }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) {
                AppBar(
                    title = selected.size.toString(),
                    actionModeCounter = selected.size,
                    onCancelActionMode = { selected = emptySet() },
                    actionModeActions = {
                        IconButton(
                            onClick = { selected = visibleIds.toSet() },
                            enabled = visibleIds.isNotEmpty(),
                        ) {
                            Icon(
                                Icons.Outlined.SelectAll,
                                contentDescription = stringResource(MR.strings.action_select_all),
                            )
                        }
                        if (onCastSelected != null) {
                            IconButton(
                                onClick = {
                                    val ids = titles.filter { it.id in selected }.map { it.id }
                                    onCastSelected(ids) { selected = emptySet() }
                                },
                            ) {
                                Icon(
                                    Icons.Outlined.Cast,
                                    contentDescription = stringResource(TLMR.strings.action_cast),
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                deleteTargets = titles.filter { it.id in selected }
                                deletingAll = false
                            },
                        ) {
                            Icon(
                                MaterialSymbols.Rounded.Delete,
                                contentDescription = stringResource(MR.strings.action_delete),
                            )
                        }
                    },
                )
            } else {
                SearchToolbar(
                    searchQuery = query,
                    onChangeSearchQuery = { query = it },
                    navigateUp = onNavigateUp,
                    backgroundColor = if (showArtwork) Color.Transparent else null,
                    titleContent = { Text(stringResource(MR.strings.downloads_library_title)) },
                    actions = {
                        val queueLabel = stringResource(MR.strings.label_download_queue)
                        val queueDescription = if (queueCount > 0) "$queueLabel ($queueCount)" else queueLabel
                        IconButton(
                            onClick = onOpenQueue,
                            modifier = Modifier.semantics { contentDescription = queueDescription },
                        ) {
                            BadgedBox(
                                badge = {
                                    if (queueCount > 0) {
                                        Badge { Text(if (queueCount > 99) "99+" else queueCount.toString()) }
                                    }
                                },
                            ) {
                                Icon(MaterialSymbols.Rounded.Download, contentDescription = null)
                            }
                        }
                        Box {
                            var expanded by remember { mutableStateOf(false) }
                            IconButton(onClick = { expanded = true }) {
                                Icon(
                                    Icons.Outlined.MoreVert,
                                    contentDescription = stringResource(MR.strings.downloads_more_actions),
                                )
                            }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                if (onCastMenuClick != null) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    if (castConnected == true) {
                                                        TLMR.strings.pref_cast_controls
                                                    } else {
                                                        TLMR.strings.downloads_cast_connect
                                                    },
                                                ),
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                if (castConnected == true) {
                                                    Icons.Outlined.CastConnected
                                                } else {
                                                    Icons.Outlined.Cast
                                                },
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            expanded = false
                                            onCastMenuClick()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(MR.strings.downloads_library_refresh)) },
                                    leadingIcon = {
                                        Icon(MaterialSymbols.Rounded.Refresh, contentDescription = null)
                                    },
                                    onClick = {
                                        expanded = false
                                        onRefresh()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(MR.strings.action_select_all)) },
                                    leadingIcon = { Icon(Icons.Outlined.SelectAll, contentDescription = null) },
                                    enabled = visibleIds.isNotEmpty(),
                                    onClick = {
                                        expanded = false
                                        selected = visibleIds.toSet()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(MR.strings.downloads_delete_all)) },
                                    leadingIcon = {
                                        Icon(MaterialSymbols.Rounded.Delete, contentDescription = null)
                                    },
                                    enabled = titles.isNotEmpty(),
                                    onClick = {
                                        expanded = false
                                        deleteTargets = titles
                                        deletingAll = true
                                    },
                                )
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (selected.isEmpty() && castMiniPlayer != null) {
                castMiniPlayer()
            }
        },
    ) { padding ->
        val contentPadding = if (showArtwork) {
            PaddingValues(bottom = padding.calculateBottomPadding())
        } else {
            padding
        }
        Box(
            modifier = Modifier.fillMaxSize()
                .padding(contentPadding)
                .consumeWindowInsets(contentPadding),
        ) {
            Column(Modifier.fillMaxSize()) {
                if (!showArtwork) {
                    tabs()
                }
                when (state) {
                    DownloadLibraryState.Loading -> LoadingScreen()
                    DownloadLibraryState.Failed -> DownloadsLoadError(onRetry = onRefresh)
                    is DownloadLibraryState.Ready -> {
                        DownloadTitlesGrid(
                            catalog = state.catalog,
                            kind = kind,
                            gridState = gridState,
                            search = query.orEmpty(),
                            onResetSearch = { query = null },
                            onOpenQueue = onOpenQueue,
                            onTitle = { id -> onOpenTitle(kind, id) },
                            selected = selected,
                            onToggle = { id ->
                                selected = if (id in selected) selected - id else selected + id
                            },
                            onVisible = { visibleIds = it },
                            onShowStorage = { showStorage = true },
                            carousel = if (showArtwork) {
                                {
                                    // A shared pager state would keep its page index when switching
                                    // tabs; Manga page 2 -> one-item Novel list indexed titles[1]
                                    // and crashed. Reset the carousel per media kind and title set.
                                    key(kind, featured.map { it.id }) {
                                        DownloadFeatureCarousel(
                                            titles = featured,
                                            kind = kind,
                                            selected = selected,
                                            onTitle = { id ->
                                                if (selected.isNotEmpty()) {
                                                    selected = if (id in selected) selected - id else selected + id
                                                } else {
                                                    onOpenTitle(kind, id)
                                                }
                                            },
                                            onSelect = { id ->
                                                selected = if (id in selected) selected - id else selected + id
                                            },
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            mediaTabs = if (showArtwork) tabs else null,
                        )
                    }
                }
            }
        }
    }

    if (deleteTargets.isNotEmpty()) {
        DeleteDownloadTitlesDialog(
            targets = deleteTargets,
            deletingAll = deletingAll,
            kind = kind,
            onDismiss = {
                deleteTargets = emptyList()
                deletingAll = false
            },
            onDelete = {
                onDeleteTitles(kind, deleteTargets.map { it.id }.toSet())
                selected = emptySet()
                deleteTargets = emptyList()
                deletingAll = false
            },
        )
    }

    val readyCatalog = catalog
    if (showStorage && readyCatalog != null) {
        DownloadStorageSheet(
            kind = kind,
            catalog = readyCatalog,
            onTitle = { id ->
                showStorage = false
                onOpenTitle(kind, id)
            },
            onDismiss = { showStorage = false },
        )
    }
}

@Composable
private fun DownloadTitlesGrid(
    catalog: DownloadCatalog,
    kind: DownloadMediaKind,
    gridState: LazyGridState,
    search: String,
    onResetSearch: () -> Unit,
    onOpenQueue: () -> Unit,
    onTitle: (Long) -> Unit,
    selected: Set<Long>,
    onToggle: (Long) -> Unit,
    onVisible: (List<Long>) -> Unit,
    onShowStorage: () -> Unit,
    carousel: (@Composable () -> Unit)?,
    mediaTabs: (@Composable () -> Unit)?,
) {
    var membership by rememberSaveable(kind) { mutableStateOf<Boolean?>(null) }
    var sourceId by rememberSaveable(kind) { mutableStateOf<Long?>(null) }
    var sort by rememberSaveable(kind) { mutableStateOf(DownloadTitleSort.TITLE) }

    val titles = catalog.titles[kind].orEmpty()
    val collator = remember { Collator.getInstance() }
    val sources = remember(titles) { sourcesOf(titles, collator) }
    val selectedSource = sources.firstOrNull { it.sourceId == sourceId }
    val filtered = remember(titles, membership, selectedSource?.sourceId, sort, search) {
        filterAndSortTitles(titles, membership, selectedSource?.sourceId, sort, search, collator)
    }
    val visibleIds = remember(filtered) { filtered.map { it.id } }
    SideEffect { onVisible(visibleIds) }
    val open = { id: Long -> if (selected.isEmpty()) onTitle(id) else onToggle(id) }
    val filteredView = search.isNotBlank() || membership != null || selectedSource != null
    val clearFilters = {
        membership = null
        sourceId = null
        sort = DownloadTitleSort.TITLE
        onResetSearch()
    }
    val itemCount = remember(titles) { titles.sumOf { it.count } }
    val occupied = remember(titles) { occupiedBytes(titles) }

    LazyVerticalGrid(
        columns = DownloadedTitleCells,
        state = gridState,
        contentPadding = PaddingValues(top = if (carousel == null) 8.dp else 0.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (carousel != null) {
            item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    carousel()
                    mediaTabs?.invoke()
                }
            }
        }
        if (search.isBlank()) {
            item(key = "storage", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    DownloadStorageCard(
                        kind = kind,
                        titleCount = titles.size,
                        itemCount = itemCount,
                        occupied = occupied,
                        volume = catalog.volume,
                        onDetails = onShowStorage,
                    )
                }
            }
        }
        if (titles.isNotEmpty()) {
            item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                DownloadedTitlesHeader(
                    shownCount = filtered.size,
                    titleCount = titles.size,
                    filtered = filteredView,
                    membership = membership,
                    sources = sources,
                    selectedSource = selectedSource,
                    sort = sort,
                    onMembership = { membership = it },
                    onSource = { sourceId = it },
                    onSort = { sort = it },
                    onReset = clearFilters.takeIf { filteredView || sort != DownloadTitleSort.TITLE },
                )
            }
        }
        if (filtered.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                DownloadedTitlesEmpty(noDownloads = titles.isEmpty(), onOpenQueue = onOpenQueue)
            }
        }
        items(filtered, key = { it.id }, contentType = { "title" }) { title ->
            DownloadTitleCard(
                title = title,
                kind = kind,
                selected = title.id in selected,
                onClick = { open(title.id) },
                onLongClick = { onToggle(title.id) },
            )
        }
    }
}

@Composable
private fun DownloadedTitlesHeader(
    shownCount: Int,
    titleCount: Int,
    filtered: Boolean,
    membership: Boolean?,
    sources: List<DownloadTitle>,
    selectedSource: DownloadTitle?,
    sort: DownloadTitleSort,
    onMembership: (Boolean?) -> Unit,
    onSource: (Long?) -> Unit,
    onSort: (DownloadTitleSort) -> Unit,
    onReset: (() -> Unit)?,
) {
    val count = if (filtered) {
        stringResource(MR.strings.downloads_showing_titles, shownCount, titleCount)
    } else {
        downloadTitleCountText(titleCount)
    }
    DownloadsSectionHeader(
        title = stringResource(MR.strings.downloads_my_library),
        count = count,
        onReset = onReset,
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        val membershipLabel = when (membership) {
            true -> stringResource(MR.strings.downloads_in_library)
            false -> stringResource(MR.strings.downloads_outside_library)
            null -> null
        }
        val appliedFilters = listOfNotNull(membershipLabel, selectedSource?.sourceName)
        DownloadsFilterControl(
            label = if (appliedFilters.isEmpty()) {
                stringResource(MR.strings.action_filter)
            } else {
                appliedFilters.joinToString(" · ")
            },
            active = appliedFilters.isNotEmpty(),
            icon = Icons.Outlined.FilterList,
        ) { close ->
            DownloadsFilterMenuHeading(stringResource(MR.strings.label_library))
            DownloadsFilterOption(
                stringResource(MR.strings.downloads_all_titles),
                close,
                selected = membership == null,
            ) { onMembership(null) }
            DownloadsFilterOption(
                stringResource(MR.strings.downloads_in_library),
                close,
                selected = membership == true,
            ) { onMembership(true) }
            DownloadsFilterOption(
                stringResource(MR.strings.downloads_outside_library),
                close,
                selected = membership == false,
            ) { onMembership(false) }
            if (sources.size > 1 || selectedSource != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DownloadsFilterMenuHeading(stringResource(MR.strings.label_sources))
                DownloadsFilterOption(
                    stringResource(MR.strings.downloads_all_sources),
                    close,
                    selected = selectedSource == null,
                ) { onSource(null) }
                sources.forEach { title ->
                    DownloadsFilterOption(
                        title.sourceName,
                        close,
                        selected = selectedSource?.sourceId == title.sourceId,
                    ) { onSource(title.sourceId) }
                }
            }
        }
        DownloadsFilterControl(
            label = if (sort == DownloadTitleSort.TITLE) {
                stringResource(MR.strings.action_sort)
            } else {
                sort.label()
            },
            active = sort != DownloadTitleSort.TITLE,
            icon = Icons.AutoMirrored.Outlined.Sort,
        ) { close ->
            DownloadTitleSort.entries.forEach { choice ->
                DownloadsFilterOption(
                    choice.label(),
                    close,
                    selected = sort == choice,
                ) { onSort(choice) }
            }
        }
    }
}

@Composable
private fun DownloadedTitlesEmpty(noDownloads: Boolean, onOpenQueue: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            MaterialSymbols.Rounded.Download,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(
                if (noDownloads) MR.strings.downloads_library_empty else MR.strings.no_results_found,
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        if (noDownloads) {
            TextButton(onClick = onOpenQueue) { Text(stringResource(MR.strings.label_download_queue)) }
        }
    }
}

@Composable
private fun DownloadsLoadError(onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(MR.strings.downloads_load_error))
        TextButton(onClick = onRetry) { Text(stringResource(MR.strings.action_retry)) }
    }
}

@Composable
private fun DeleteDownloadTitlesDialog(
    targets: List<DownloadTitle>,
    deletingAll: Boolean,
    kind: DownloadMediaKind,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val summary = targets.singleOrNull()?.title ?: stringResource(
        MR.strings.downloads_delete_titles_summary,
        targets.size,
        downloadCountText(kind, targets.sumOf { it.count }),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (deletingAll) MR.strings.downloads_delete_all else MR.strings.downloads_delete_selected,
                ),
            )
        },
        text = { Text("$summary\n\n${stringResource(MR.strings.downloads_delete_message)}") },
        confirmButton = {
            TextButton(onClick = onDelete) { Text(stringResource(MR.strings.action_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

@Composable
private fun DownloadStorageSheet(
    kind: DownloadMediaKind,
    catalog: DownloadCatalog,
    onTitle: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val titles = catalog.titles[kind].orEmpty()
    val occupied = occupiedBytes(titles)
    val largest = remember(titles) { largestDownloads(titles) }
    val inLibrary = titles.count { it.inLibrary }
    val sources = titles.distinctBy { it.sourceId }.size
    val usage = storageUsage(catalog.volume, occupied)

    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(MR.strings.downloads_storage_details),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onDismiss) {
                    Icon(MaterialSymbols.Rounded.Close, contentDescription = stringResource(MR.strings.action_close))
                }
            }
            Column(
                Modifier.weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                StorageBreakdown(kind, catalog.volume, usage, occupied)
                if (titles.isNotEmpty()) {
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            LibraryMetric(
                                stringResource(MR.strings.downloads_in_library),
                                inLibrary,
                                Modifier.padding(end = 14.dp),
                            )
                            LibraryMetric(
                                stringResource(MR.strings.downloads_outside_library),
                                titles.size - inLibrary,
                                Modifier.padding(end = 14.dp),
                            )
                            LibraryMetric(stringResource(MR.strings.label_sources), sources)
                        }
                    }
                }
                if (largest.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(MR.strings.downloads_largest_titles),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        largest.forEach { title ->
                            LargestDownload(title) { onTitle(title.id) }
                        }
                    }
                }
                catalog.volume?.let { volume ->
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                MaterialSymbols.Rounded.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    stringResource(MR.strings.downloads_location),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                SelectionContainer {
                                    Text(volume.path, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageBreakdown(
    kind: DownloadMediaKind,
    volume: DownloadVolume?,
    usage: DownloadStorageUsage?,
    occupied: Long,
) {
    val accent = DownloadLibraryColors.storageAccent(kind)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = DownloadLibraryColors.storageInk,
        contentColor = DownloadLibraryColors.foreground,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BannerValue(
                label = stringResource(MR.strings.downloads_volume_total),
                value = downloadSizeText(volume?.totalBytes),
                color = DownloadLibraryColors.foreground,
                modifier = Modifier.fillMaxWidth(),
            )
            usage?.let { StorageBar(it, accent) }
            LegendRow(
                storageCategoryLabel(kind),
                downloadSizeText(occupied),
                accent,
            )
            if (usage?.downloads == null) {
                LegendRow(
                    stringResource(MR.strings.downloads_volume_used),
                    downloadSizeText(usage?.used),
                    DownloadLibraryColors.storageNeutral,
                )
            } else {
                LegendRow(
                    stringResource(MR.strings.downloads_other_used),
                    downloadSizeText(usage.otherUsed),
                    DownloadLibraryColors.storageNeutral,
                )
            }
            LegendRow(
                stringResource(MR.strings.downloads_volume_free),
                downloadSizeText(volume?.availableBytes),
                DownloadLibraryColors.storageFree,
            )
        }
    }
}

@Composable
private fun LegendRow(label: String, value: String, color: Color) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(9.dp).background(color, CircleShape))
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = DownloadLibraryColors.storageMuted,
        )
        Text(value, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun LibraryMetric(label: String, count: Int, modifier: Modifier = Modifier) {
    Column(modifier.heightIn(min = 46.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(count.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LargestDownload(title: DownloadTitle, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DownloadCover(
                title.cover,
                Modifier.size(width = 30.dp, height = 42.dp).clip(MaterialTheme.shapes.small),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    title.title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    title.sourceName,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                downloadSizeText(title.bytes),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

private object DownloadedTitleCells : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val minCellWidth = 200.dp.roundToPx()
        val count = ((availableSize + spacing) / (minCellWidth + spacing)).coerceAtLeast(2)
        return with(GridCells.Fixed(count)) { calculateCrossAxisCellSizes(availableSize, spacing) }
    }
}
