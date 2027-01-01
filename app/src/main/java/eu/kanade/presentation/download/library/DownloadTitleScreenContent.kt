@file:OptIn(ExperimentalLayoutApi::class)

package eu.kanade.presentation.download.library

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.data.coil.useBackground
import eu.kanade.tachiyomi.data.download.anime.KeptVideo
import eu.kanade.tachiyomi.ui.download.library.domain.DownloadEntryFilter
import eu.kanade.tachiyomi.ui.download.library.domain.DownloadEntryOrder
import eu.kanade.tachiyomi.ui.download.library.domain.chapterProgress
import eu.kanade.tachiyomi.ui.download.library.domain.filterAndSortEntries
import eu.kanade.tachiyomi.ui.download.library.domain.inPlaybackOrder
import eu.kanade.tachiyomi.ui.download.library.domain.mediaCodecName
import eu.kanade.tachiyomi.ui.download.library.domain.nextEntry
import eu.kanade.tachiyomi.ui.download.library.domain.videoProgress
import eu.kanade.tachiyomi.ui.download.library.model.DownloadDetailsState
import eu.kanade.tachiyomi.ui.download.library.model.DownloadEntry
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.download.library.model.DownloadTitleDetails
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.icons.MaterialSymbols
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun DownloadTitleScreenContent(
    kind: DownloadMediaKind,
    state: DownloadDetailsState,
    metadataReader: DownloadEntryMetadataReader,
    onNavigateUp: () -> Unit,
    onOpenTitle: () -> Unit,
    onOpenEntry: (DownloadEntry) -> Unit,
    onOpenEntryExternally: (DownloadEntry) -> Unit,
    onOpenInternally: ((DownloadEntry) -> Unit)? = null,
    onDeleteEntries: (Set<Long>) -> Unit,
    onDeleteAll: () -> Unit,
    onSetFinished: (Set<Long>, Boolean) -> Unit,
    onSetBookmarked: (Set<Long>, Boolean) -> Unit,
    onKeepVideo: (Set<Long>, KeptVideo) -> Unit,
    onRetry: () -> Unit,
    onCastEntry: ((DownloadEntry) -> Unit)? = null,
    onCastAll: ((List<Long>) -> Unit)? = null,
    onCastSelected: ((List<Long>, () -> Unit) -> Unit)? = null,
    castMiniPlayer: (@Composable () -> Unit)? = null,
) {
    val details = (state as? DownloadDetailsState.Ready)?.details
    val entries = details?.entries.orEmpty()
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var filter by rememberSaveable { mutableStateOf(DownloadEntryFilter.ALL) }
    var order by rememberSaveable { mutableStateOf(DownloadEntryOrder.SOURCE) }
    var deleteTargets by remember { mutableStateOf<List<DownloadEntry>>(emptyList()) }
    var deletingAll by remember { mutableStateOf(false) }
    var detailEntryId by remember { mutableStateOf<Long?>(null) }

    val context = LocalContext.current
    val preferences = remember(context) { Injekt.get<DownloadPreferences>() }
    val layoutPreference = remember(preferences, kind) {
        if (kind == DownloadMediaKind.ANIME) {
            preferences.downloadedEpisodeColumns()
        } else {
            preferences.downloadedChapterColumns()
        }
    }
    val overlayPreference = remember(preferences, kind) {
        if (kind == DownloadMediaKind.ANIME) {
            preferences.downloadedEpisodeCardOverlay()
        } else {
            preferences.downloadedChapterCardOverlay()
        }
    }
    val preferredColumns by layoutPreference.collectAsState()
    val overlay by overlayPreference.collectAsState()

    val lazyGridState = rememberLazyGridState()
    val filtered = remember(entries, filter, order) { filterAndSortEntries(entries, filter, order) }
    val next = remember(entries) { nextEntry(entries) }
    val finishedCount = remember(entries) { entries.count { it.finished } }

    LaunchedEffect(entries) {
        val ids = entries.mapTo(mutableSetOf()) { it.id }
        if (selected.any { it !in ids }) {
            selected = selected.filterTo(mutableSetOf()) { it in ids }
        }
        detailEntryId = detailEntryId?.takeIf { it in ids }
    }

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) {
                AppBar(
                    title = selected.size.toString(),
                    actionModeCounter = selected.size,
                    onCancelActionMode = { selected = emptySet() },
                    actionModeActions = {
                        IconButton(onClick = { selected = entries.mapTo(mutableSetOf()) { it.id } }) {
                            Icon(
                                Icons.Outlined.SelectAll,
                                contentDescription = stringResource(MR.strings.action_select_all),
                            )
                        }
                        if (onCastSelected != null) {
                            IconButton(
                                onClick = {
                                    val ordered = entries.filter { it.id in selected }
                                        .inPlaybackOrder { it.sourceOrder }
                                        .map { it.id }
                                    onCastSelected(ordered) { selected = emptySet() }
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
                                deleteTargets = entries.filter { it.id in selected }
                                deletingAll = false
                            },
                        ) {
                            Icon(
                                MaterialSymbols.Rounded.Delete,
                                contentDescription = stringResource(MR.strings.action_delete),
                            )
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
                                DropdownMenuItem(
                                    text = { Text(stringResource(finishedActionLabel(kind, true))) },
                                    onClick = {
                                        expanded = false
                                        onSetFinished(selected, true)
                                        selected = emptySet()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(finishedActionLabel(kind, false))) },
                                    onClick = {
                                        expanded = false
                                        onSetFinished(selected, false)
                                        selected = emptySet()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(bookmarkActionLabel(kind, true))) },
                                    onClick = {
                                        expanded = false
                                        onSetBookmarked(selected, true)
                                        selected = emptySet()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(bookmarkActionLabel(kind, false))) },
                                    onClick = {
                                        expanded = false
                                        onSetBookmarked(selected, false)
                                        selected = emptySet()
                                    },
                                )
                                val selectedConverted = entries.filter {
                                    it.id in selected && it.keptOriginalBytes != null
                                }
                                if (kind == DownloadMediaKind.ANIME && selectedConverted.isNotEmpty()) {
                                    val convertedIds = selectedConverted.mapTo(mutableSetOf()) { it.id }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(TLMR.strings.downloads_delete_kept_originals)) },
                                        onClick = {
                                            expanded = false
                                            onKeepVideo(convertedIds, KeptVideo.CONVERTED)
                                            selected = emptySet()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(TLMR.strings.downloads_restore_kept_originals)) },
                                        onClick = {
                                            expanded = false
                                            onKeepVideo(convertedIds, KeptVideo.ORIGINAL)
                                            selected = emptySet()
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            } else {
                val currentDetails = details
                val surface = MaterialTheme.colorScheme.surface
                AppBar(
                    title = stringResource(MR.strings.downloads_library_title),
                    navigateUp = onNavigateUp,
                    modifier = if (currentDetails != null) {
                        Modifier.drawBehind {
                            drawRect(
                                Brush.verticalGradient(
                                    0f to surface.copy(alpha = 0.88f),
                                    0.72f to surface.copy(alpha = 0.58f),
                                    1f to surface.copy(alpha = 0.14f),
                                ),
                            )
                        }
                    } else {
                        Modifier
                    },
                    backgroundColor = if (currentDetails != null) Color.Transparent else null,
                    actions = {
                        if (entries.isNotEmpty()) {
                            IconButton(onClick = { selected = entries.mapTo(mutableSetOf()) { it.id } }) {
                                Icon(
                                    Icons.Outlined.SelectAll,
                                    contentDescription = stringResource(MR.strings.action_select_all),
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
        when (state) {
            DownloadDetailsState.Loading -> LoadingScreen(Modifier.padding(padding))

            DownloadDetailsState.Failed -> TitleLoadError(
                onRetry = onRetry,
                modifier = Modifier.padding(padding),
            )

            is DownloadDetailsState.Ready -> if (details == null) {
                EmptyScreen(
                    stringRes = MR.strings.downloads_library_empty,
                    modifier = Modifier.padding(padding),
                )
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val maxColumns = (maxWidth / (144.dp * LocalDensity.current.fontScale))
                        .toInt()
                        .coerceIn(1, 4)
                    val gallery = preferredColumns > 0
                    val columns = if (gallery) preferredColumns.coerceIn(1, maxColumns) else 1
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = lazyGridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
                    ) {
                        item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                            DownloadedTitleHero(
                                details = details,
                                kind = kind,
                                toolbarInset = padding.calculateTopPadding(),
                                next = next,
                                finishedCount = finishedCount,
                                onOpenEntry = onOpenEntry,
                                onOpenTitle = onOpenTitle,
                                onDeleteFinished = entries
                                    .filter { it.finished }
                                    .takeIf { it.isNotEmpty() }
                                    ?.let { finished ->
                                        {
                                            deleteTargets = finished
                                            deletingAll = false
                                        }
                                    },
                                onDeleteAll = {
                                    deleteTargets = entries
                                    deletingAll = true
                                },
                                onCastAll = onCastAll?.let { callback ->
                                    {
                                        callback(entries.inPlaybackOrder { it.sourceOrder }.map { it.id })
                                    }
                                },
                                onKeepVideos = entries
                                    .filter { it.keptOriginalBytes != null }
                                    .takeIf { it.isNotEmpty() }
                                    ?.let { converted ->
                                        { keep: KeptVideo ->
                                            onKeepVideo(converted.mapTo(mutableSetOf()) { it.id }, keep)
                                        }
                                    },
                            )
                        }
                        if (details.description?.isNotBlank() == true || details.genres.isNotEmpty()) {
                            item(key = "synopsis", span = { GridItemSpan(maxLineSpan) }) {
                                DownloadedTitleSynopsis(details)
                            }
                        }
                        if (entries.isNotEmpty()) {
                            item(key = "filter", span = { GridItemSpan(maxLineSpan) }) {
                                DownloadedItemsHeader(
                                    kind = kind,
                                    count = filtered.size,
                                    total = entries.size,
                                    filter = filter,
                                    order = order,
                                    preferredColumns = preferredColumns,
                                    visibleColumns = columns,
                                    maxColumns = maxColumns,
                                    onFilter = { filter = it },
                                    onOrder = { order = it },
                                    onLayout = layoutPreference::set,
                                    overlay = overlay,
                                    onOverlay = { overlayPreference.set(!overlay) },
                                    onReset = {
                                        filter = DownloadEntryFilter.ALL
                                        order = DownloadEntryOrder.SOURCE
                                    },
                                )
                            }
                        }
                        if (filtered.isEmpty()) {
                            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                DownloadedItemsEmpty(
                                    noItems = entries.isEmpty(),
                                    filtered = filter != DownloadEntryFilter.ALL,
                                    onShowAll = { filter = DownloadEntryFilter.ALL },
                                )
                            }
                        }
                        items(
                            items = filtered,
                            key = { it.id },
                            contentType = { "entry" },
                        ) { entry ->
                            val resuming = entry.id == next?.id && entry.started && !entry.finished
                            val selectedEntry = entry.id in selected
                            val selecting = selected.isNotEmpty()
                            val onToggleSelection: () -> Unit = {
                                selected = if (entry.id in selected) {
                                    selected - entry.id
                                } else {
                                    selected + entry.id
                                }
                            }
                            val onClick: () -> Unit = {
                                if (selecting) onToggleSelection() else onOpenEntry(entry)
                            }
                            val onDelete: () -> Unit = {
                                deleteTargets = listOf(entry)
                                deletingAll = false
                            }
                            if (gallery) {
                                DownloadedEntryCard(
                                    entry = entry,
                                    kind = kind,
                                    cover = details.title.cover,
                                    metadataReader = metadataReader,
                                    resuming = resuming,
                                    selected = selectedEntry,
                                    selecting = selecting,
                                    overlay = overlay,
                                    compact = columns > 1,
                                    onClick = onClick,
                                    onLongClick = onToggleSelection,
                                    onToggleSelection = onToggleSelection,
                                    onOpen = { (onOpenInternally ?: onOpenEntry)(entry) },
                                    onOpenExternally = { onOpenEntryExternally(entry) },
                                    onCast = onCastEntry?.let { callback -> { callback(entry) } },
                                    onToggleFinished = { onSetFinished(setOf(entry.id), !entry.finished) },
                                    onToggleBookmark = { onSetBookmarked(setOf(entry.id), !entry.bookmarked) },
                                    onKeepVideo = { keep -> onKeepVideo(setOf(entry.id), keep) },
                                    onDelete = onDelete,
                                    onShowDetails = { detailEntryId = entry.id },
                                )
                            } else {
                                DownloadedEntryRow(
                                    entry = entry,
                                    kind = kind,
                                    cover = details.title.cover,
                                    metadataReader = metadataReader,
                                    resuming = resuming,
                                    selected = selectedEntry,
                                    selecting = selecting,
                                    onClick = onClick,
                                    onLongClick = onToggleSelection,
                                    onToggleSelection = onToggleSelection,
                                    onOpen = { (onOpenInternally ?: onOpenEntry)(entry) },
                                    onOpenExternally = { onOpenEntryExternally(entry) },
                                    onCast = onCastEntry?.let { callback -> { callback(entry) } },
                                    onToggleFinished = { onSetFinished(setOf(entry.id), !entry.finished) },
                                    onToggleBookmark = { onSetBookmarked(setOf(entry.id), !entry.bookmarked) },
                                    onKeepVideo = { keep -> onKeepVideo(setOf(entry.id), keep) },
                                    onDelete = onDelete,
                                    onShowDetails = { detailEntryId = entry.id },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (deleteTargets.isNotEmpty()) {
        DeleteEntriesDialog(
            targets = deleteTargets,
            deletingAll = deletingAll,
            kind = kind,
            onDismiss = {
                deleteTargets = emptyList()
                deletingAll = false
            },
            onDelete = {
                if (deletingAll) {
                    onDeleteAll()
                } else {
                    onDeleteEntries(deleteTargets.mapTo(mutableSetOf()) { it.id })
                }
                selected = emptySet()
                deleteTargets = emptyList()
                deletingAll = false
            },
        )
    }

    details?.entries?.firstOrNull { it.id == detailEntryId }?.let { entry ->
        DownloadedEntryDetailsSheet(
            entry = entry,
            kind = kind,
            title = details.title.title,
            cover = details.title.cover,
            metadataReader = metadataReader,
            onDismiss = { detailEntryId = null },
        )
    }
}

@Composable
private fun TitleLoadError(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(MR.strings.downloads_load_error))
        TextButton(onClick = onRetry) { Text(stringResource(MR.strings.action_retry)) }
    }
}

@Composable
private fun DownloadedTitleHero(
    details: DownloadTitleDetails,
    kind: DownloadMediaKind,
    toolbarInset: Dp,
    next: DownloadEntry?,
    finishedCount: Int,
    onOpenEntry: (DownloadEntry) -> Unit,
    onOpenTitle: () -> Unit,
    onDeleteFinished: (() -> Unit)?,
    onDeleteAll: (() -> Unit)?,
    onKeepVideos: ((KeptVideo) -> Unit)?,
    onCastAll: (() -> Unit)?,
) {
    val ink = DownloadLibraryColors.ink(kind)
    val accent = DownloadLibraryColors.accent(kind)
    val surface = MaterialTheme.colorScheme.surface
    val context = LocalContext.current
    val backdrop = details.title.backdrop
    val request = remember(context, backdrop) {
        backdrop?.let { ImageRequest.Builder(context).data(it).useBackground(true).build() }
    }
    Box(Modifier.fillMaxWidth().background(ink), contentAlignment = Alignment.TopCenter) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            AsyncImage(
                model = details.title.cover,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to ink.copy(alpha = 0.10f),
                    0.26f to ink.copy(alpha = 0.28f),
                    0.54f to ink.copy(alpha = 0.93f),
                    0.94f to ink,
                    1f to surface,
                ),
            ),
        )
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .padding(top = toolbarInset, bottom = 14.dp)
                .padding(horizontal = 16.dp),
        ) {
            val artworkSpace = (maxWidth * 0.32f).coerceIn(76.dp, 152.dp)
            val coverWidth = (maxWidth * 0.24f).coerceIn(64.dp, 116.dp)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Spacer(Modifier.height(artworkSpace))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DownloadCover(
                        details.title.cover,
                        Modifier.width(coverWidth).height(coverWidth / 0.70f),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            details.title.title,
                            color = DownloadLibraryColors.foreground,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        val muted = DownloadLibraryColors.foreground.copy(alpha = 0.80f)
                        Text(details.title.sourceName, color = muted, style = MaterialTheme.typography.bodyMedium)
                        val count = downloadCountText(kind, details.title.count)
                        val size = downloadSizeText(details.title.bytes)
                        Text(
                            "$count · $size",
                            color = muted,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        if (details.entries.isEmpty()) {
                            OutlinedButton(
                                onClick = onOpenTitle,
                                modifier = Modifier.align(Alignment.Start).heightIn(min = 40.dp),
                                shape = MaterialTheme.shapes.medium,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(MR.strings.downloads_open_title),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
                if (details.entries.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(
                                if (kind == DownloadMediaKind.ANIME) {
                                    MR.strings.downloads_watched_count
                                } else {
                                    MR.strings.downloads_read_count
                                },
                                finishedCount,
                                details.entries.size,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                        )
                        LinearProgressIndicator(
                            progress = { finishedCount.toFloat() / details.entries.size },
                            modifier = Modifier.weight(1f).height(3.dp).clip(CircleShape),
                            gapSize = 0.dp,
                            color = accent,
                            trackColor = accent.copy(alpha = 0.18f),
                        )
                    }
                }
                if (details.entries.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        if (next != null) {
                            Button(
                                onClick = { onOpenEntry(next) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = ink),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                val action = if (next.started && !next.finished) {
                                    AYMR.strings.action_continue
                                } else if (kind == DownloadMediaKind.ANIME) {
                                    AYMR.strings.action_play
                                } else {
                                    MR.strings.downloads_read_now
                                }
                                Icon(
                                    if (kind == DownloadMediaKind.ANIME) {
                                        Icons.Outlined.PlayArrow
                                    } else {
                                        Icons.Outlined.Book
                                    },
                                    null,
                                )
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(stringResource(action), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        next.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (onCastAll != null) {
                            IconButton(
                                onClick = onCastAll,
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = accent.copy(alpha = 0.12f),
                                    contentColor = accent,
                                ),
                            ) {
                                Icon(
                                    Icons.Outlined.Cast,
                                    contentDescription = stringResource(TLMR.strings.downloads_cast_all),
                                )
                            }
                        }
                        IconButton(
                            onClick = onOpenTitle,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = accent.copy(alpha = 0.12f),
                                contentColor = accent,
                            ),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = stringResource(MR.strings.downloads_open_title),
                            )
                        }
                        if (onDeleteAll != null) {
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                IconButton(
                                    onClick = { expanded = true },
                                    colors = IconButtonDefaults.iconButtonColors(
                                        containerColor = accent.copy(alpha = 0.12f),
                                        contentColor = accent,
                                    ),
                                ) {
                                    Icon(
                                        Icons.Outlined.MoreVert,
                                        contentDescription = stringResource(MR.strings.downloads_more_actions),
                                    )
                                }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    if (onDeleteFinished != null) {
                                        DownloadsFilterOption(
                                            stringResource(TLMR.strings.downloads_delete_finished),
                                            { expanded = false },
                                            onClick = onDeleteFinished,
                                        )
                                    }
                                    DownloadsFilterOption(
                                        stringResource(MR.strings.downloads_delete_all),
                                        { expanded = false },
                                        onClick = onDeleteAll,
                                    )
                                    if (kind == DownloadMediaKind.ANIME && onKeepVideos != null) {
                                        DownloadsFilterOption(
                                            stringResource(TLMR.strings.downloads_delete_kept_originals),
                                            { expanded = false },
                                        ) { onKeepVideos(KeptVideo.CONVERTED) }
                                        DownloadsFilterOption(
                                            stringResource(TLMR.strings.downloads_restore_kept_originals),
                                            { expanded = false },
                                        ) { onKeepVideos(KeptVideo.ORIGINAL) }
                                    }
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
private fun DownloadedTitleSynopsis(details: DownloadTitleDetails) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var truncated by remember(details.description) { mutableStateOf(false) }
    val description = details.description?.takeIf(String::isNotBlank)
    val tagLimit = 6
    val canToggle = truncated || details.genres.size > tagLimit || expanded
    val toggleLabel = stringResource(if (expanded) MR.strings.manga_info_collapse else MR.strings.manga_info_expand)
    val toggleModifier = if (canToggle) {
        Modifier.clickable { expanded = !expanded }
    } else {
        Modifier
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(
            Modifier.fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .then(toggleModifier)
                .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.heightIn(min = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val heading = if (description != null) {
                    MR.strings.downloads_synopsis
                } else {
                    MR.strings.downloads_genres
                }
                Text(
                    stringResource(heading),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (canToggle) {
                    val accent = MaterialTheme.colorScheme.primary
                    Text(toggleLabel, color = accent, style = MaterialTheme.typography.labelLarge)
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = accent)
                }
            }
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 5,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow },
                )
            }
            if (details.genres.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val genres = if (expanded) details.genres else details.genres.take(tagLimit)
                    genres.forEach { genre -> DownloadDetailTag(genre) }
                }
            }
        }
    }
}

@Composable
private fun DownloadDetailTag(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun DownloadedItemsHeader(
    kind: DownloadMediaKind,
    count: Int,
    total: Int,
    filter: DownloadEntryFilter,
    order: DownloadEntryOrder,
    preferredColumns: Int,
    visibleColumns: Int,
    maxColumns: Int,
    onFilter: (DownloadEntryFilter) -> Unit,
    onOrder: (DownloadEntryOrder) -> Unit,
    onLayout: (Int) -> Unit,
    overlay: Boolean,
    onOverlay: () -> Unit,
    onReset: () -> Unit,
) {
    val filterActive = filter != DownloadEntryFilter.ALL
    val orderActive = order != DownloadEntryOrder.SOURCE
    val anime = kind == DownloadMediaKind.ANIME
    val countLabel = if (filterActive) {
        stringResource(MR.strings.downloads_showing_items, count, total)
    } else {
        downloadCountText(kind, count)
    }
    val viewLabel = if (anime) TLMR.strings.downloads_episode_view else TLMR.strings.downloads_chapter_view
    val perRowLabel = if (anime) TLMR.strings.downloads_episodes_per_row else TLMR.strings.downloads_chapters_per_row
    DownloadsSectionHeader(
        title = stringResource(
            if (anime) {
                AYMR.strings.downloaded_episodes
            } else {
                MR.strings.downloaded_chapters
            },
        ),
        count = countLabel,
        onReset = onReset.takeIf { orderActive || (filterActive && count > 0) },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        controlsPerRow = 3,
    ) {
        DownloadsFilterControl(
            label = if (filterActive) {
                stringResource(filter.label())
            } else {
                stringResource(MR.strings.downloads_item_status)
            },
            icon = Icons.Outlined.FilterList,
            active = filterActive,
            compact = anime,
        ) { close ->
            DownloadEntryFilter.entries.forEach { option ->
                DownloadsFilterOption(stringResource(option.label()), close, option == filter) {
                    onFilter(option)
                }
            }
        }
        DownloadsFilterControl(
            label = if (orderActive) {
                stringResource(order.label())
            } else {
                stringResource(MR.strings.action_sort)
            },
            icon = Icons.AutoMirrored.Outlined.Sort,
            active = orderActive,
            compact = anime,
        ) { close ->
            DownloadEntryOrder.entries.forEach { option ->
                DownloadsFilterOption(stringResource(option.label()), close, option == order) {
                    onOrder(option)
                }
            }
        }
        DownloadsFilterControl(
            label = stringResource(viewLabel),
            icon = if (preferredColumns > 0) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
            active = false,
            compact = true,
        ) { close ->
            DownloadsFilterOption(
                stringResource(MR.strings.action_display_list),
                close,
                selected = preferredColumns == 0,
                onClick = { onLayout(0) },
            )
            for (columns in 1..maxColumns) {
                DownloadsFilterOption(
                    stringResource(perRowLabel, columns),
                    close,
                    selected = preferredColumns > 0 && visibleColumns == columns,
                    onClick = { onLayout(columns) },
                )
            }
            if (preferredColumns > 0) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DownloadsFilterOption(
                    stringResource(TLMR.strings.downloads_episode_card_overlay),
                    close,
                    selected = overlay,
                    onClick = onOverlay,
                )
            }
        }
    }
}

private fun DownloadEntryFilter.label(): StringResource = when (this) {
    DownloadEntryFilter.ALL -> MR.strings.downloads_filter_all
    DownloadEntryFilter.UNFINISHED -> MR.strings.downloads_filter_unfinished
    DownloadEntryFilter.STARTED -> MR.strings.downloads_filter_started
    DownloadEntryFilter.FINISHED -> MR.strings.downloads_filter_finished
    DownloadEntryFilter.BOOKMARKED -> MR.strings.downloads_filter_bookmarked
}

private fun DownloadEntryOrder.label(): StringResource = when (this) {
    DownloadEntryOrder.SOURCE -> MR.strings.downloads_order_source
    DownloadEntryOrder.NUMBER_ASCENDING -> MR.strings.downloads_order_number_asc
    DownloadEntryOrder.NUMBER_DESCENDING -> MR.strings.downloads_order_number_desc
    DownloadEntryOrder.MODIFIED -> MR.strings.downloads_order_modified
    DownloadEntryOrder.SIZE -> MR.strings.downloads_order_size
}

private fun finishedActionLabel(kind: DownloadMediaKind, finished: Boolean): StringResource {
    return if (kind == DownloadMediaKind.ANIME) {
        if (finished) AYMR.strings.action_mark_as_seen else AYMR.strings.action_mark_as_unseen
    } else {
        if (finished) MR.strings.action_mark_as_read else MR.strings.action_mark_as_unread
    }
}

private fun bookmarkActionLabel(kind: DownloadMediaKind, bookmarked: Boolean): StringResource {
    return if (kind == DownloadMediaKind.ANIME) {
        if (bookmarked) AYMR.strings.action_bookmark_episode else AYMR.strings.action_remove_bookmark_episode
    } else {
        if (bookmarked) MR.strings.action_bookmark else MR.strings.action_remove_bookmark
    }
}

@Composable
private fun downloadedEntryStatus(entry: DownloadEntry, kind: DownloadMediaKind): String = when {
    entry.started && !entry.finished && kind == DownloadMediaKind.ANIME -> stringResource(
        MR.strings.downloads_resume_watch,
        DateUtils.formatElapsedTime(entry.position / 1000),
    )
    entry.started && !entry.finished -> stringResource(
        MR.strings.downloads_resume_read,
        entry.position + 1,
    )
    entry.finished -> stringResource(
        if (kind == DownloadMediaKind.ANIME) MR.strings.downloads_watched else MR.strings.downloads_read,
    )
    else -> stringResource(MR.strings.downloads_filter_unfinished)
}

@Composable
private fun downloadedEntryFileInfo(entry: DownloadEntry): String = listOfNotNull(
    downloadSizeText(entry.bytes),
    entry.scanlator?.takeIf(String::isNotBlank),
    entry.keptOriginalBytes?.let {
        stringResource(TLMR.strings.downloads_kept_original, downloadSizeText(it))
    },
).joinToString(" · ")

@Composable
private fun DownloadedEntryMenu(
    entry: DownloadEntry,
    kind: DownloadMediaKind,
    onShowDetails: () -> Unit,
    onOpen: () -> Unit,
    onOpenExternally: () -> Unit,
    onCast: (() -> Unit)?,
    onToggleFinished: () -> Unit,
    onToggleBookmark: () -> Unit,
    onKeepVideo: (KeptVideo) -> Unit,
    onDelete: () -> Unit,
    iconTint: Color = LocalContentColor.current,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Outlined.MoreVert,
                contentDescription = stringResource(MR.strings.downloads_more_actions),
                tint = iconTint,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val close = { expanded = false }
            EntryAction(
                stringResource(MR.strings.downloads_item_details),
                Icons.Outlined.Info,
                close,
                onShowDetails,
            )
            if (kind == DownloadMediaKind.ANIME) {
                if (onCast != null) {
                    EntryAction(
                        stringResource(TLMR.strings.action_cast),
                        Icons.Outlined.Cast,
                        close,
                        onCast,
                    )
                }
                EntryAction(
                    stringResource(AYMR.strings.action_play_internally),
                    Icons.Outlined.PlayArrow,
                    close,
                    onOpen,
                )
                EntryAction(
                    stringResource(AYMR.strings.action_play_externally),
                    Icons.Outlined.PlayArrow,
                    close,
                    onOpenExternally,
                )
            } else {
                EntryAction(
                    stringResource(MR.strings.downloads_read_now),
                    if (kind == DownloadMediaKind.NOVEL) {
                        Icons.Outlined.AutoStories
                    } else {
                        Icons.Outlined.Book
                    },
                    close,
                    onOpen,
                )
            }
            EntryAction(
                stringResource(finishedActionLabel(kind, !entry.finished)),
                Icons.Outlined.Check,
                close,
                onToggleFinished,
            )
            EntryAction(
                stringResource(bookmarkActionLabel(kind, !entry.bookmarked)),
                Icons.Outlined.Bookmark,
                close,
                onToggleBookmark,
            )
            if (kind == DownloadMediaKind.ANIME && entry.keptOriginalBytes != null) {
                EntryAction(
                    stringResource(TLMR.strings.downloads_delete_kept_original),
                    Icons.Outlined.DeleteSweep,
                    close,
                ) { onKeepVideo(KeptVideo.CONVERTED) }
                EntryAction(
                    stringResource(TLMR.strings.downloads_restore_kept_original),
                    Icons.Outlined.Restore,
                    close,
                ) { onKeepVideo(KeptVideo.ORIGINAL) }
            }
            EntryAction(
                stringResource(MR.strings.action_delete),
                MaterialSymbols.Rounded.Delete,
                close,
                onDelete,
            )
        }
    }
}

@Composable
private fun DownloadedEntryRow(
    entry: DownloadEntry,
    kind: DownloadMediaKind,
    cover: Any,
    metadataReader: DownloadEntryMetadataReader,
    resuming: Boolean,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelection: () -> Unit,
    onOpen: () -> Unit,
    onOpenExternally: () -> Unit,
    onCast: (() -> Unit)?,
    onToggleFinished: () -> Unit,
    onToggleBookmark: () -> Unit,
    onKeepVideo: (KeptVideo) -> Unit,
    onDelete: () -> Unit,
    onShowDetails: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val anime = kind == DownloadMediaKind.ANIME
    val rowColor = when {
        selected -> colors.secondaryContainer
        resuming -> colors.surfaceContainerHigh
        else -> colors.surfaceContainerLow
    }
    val status = downloadedEntryStatus(entry, kind)
    val fileInfo = downloadedEntryFileInfo(entry)
    val duration by rememberEntryDuration(entry, anime, metadataReader)
    val pageCount by rememberEntryChapterPageCount(entry, anime, metadataReader)
    val thumbnail by rememberEntryThumbnail(entry, metadataReader)
    val preview: Any? = thumbnail ?: entry.previewUrl?.takeIf(String::isNotBlank)
    val chapterProgress = if (anime) null else entry.chapterProgress(pageCount)
    val progress = if (anime) entry.videoProgress(duration) else chapterProgress

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            color = rowColor,
            shape = MaterialTheme.shapes.large,
            border = if (selected || resuming) {
                BorderStroke(1.dp, colors.primary.copy(alpha = if (selected) 1f else 0.45f))
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .semantics { this.selected = selected },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f)
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = onLongClick,
                            onLongClickLabel = stringResource(MR.strings.downloads_select),
                        )
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (anime) {
                        DownloadedEpisodeThumbnail(
                            cover = cover,
                            preview = preview,
                            duration = duration,
                            showPlay = !selecting,
                            progress = progress,
                        )
                    } else {
                        Box(Modifier.width(52.dp).aspectRatio(0.70f).clip(MaterialTheme.shapes.small)) {
                            DownloadedThumbnailImage(
                                fallback = cover,
                                thumbnail = preview,
                                modifier = Modifier.matchParentSize(),
                                contentScale = ContentScale.Crop,
                            )
                            chapterProgress?.let { value ->
                                LinearProgressIndicator(
                                    progress = { value },
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                                    drawStopIndicator = {},
                                    gapSize = 0.dp,
                                    color = DownloadLibraryColors.accent(kind),
                                    trackColor = DownloadLibraryColors.progressTrack,
                                )
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            entry.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (entry.finished) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    status,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (entry.started && !entry.finished) colors.primary else colors.onSurface,
                                )
                                if (entry.bookmarked) {
                                    Icon(
                                        Icons.Outlined.Bookmark,
                                        contentDescription = stringResource(MR.strings.action_filter_bookmarked),
                                        modifier = Modifier.size(14.dp),
                                        tint = colors.primary,
                                    )
                                }
                            }
                            if (fileInfo.isNotBlank()) {
                                Text(
                                    fileInfo,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (selecting) {
                    IconButton(onClick = onToggleSelection) {
                        Icon(
                            if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = stringResource(MR.strings.downloads_select),
                        )
                    }
                } else {
                    DownloadedEntryMenu(
                        entry = entry,
                        kind = kind,
                        onShowDetails = onShowDetails,
                        onOpen = onOpen,
                        onOpenExternally = onOpenExternally,
                        onCast = onCast,
                        onToggleFinished = onToggleFinished,
                        onToggleBookmark = onToggleBookmark,
                        onKeepVideo = onKeepVideo,
                        onDelete = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadedEntryCard(
    entry: DownloadEntry,
    kind: DownloadMediaKind,
    cover: Any,
    metadataReader: DownloadEntryMetadataReader,
    resuming: Boolean,
    selected: Boolean,
    selecting: Boolean,
    overlay: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelection: () -> Unit,
    onOpen: () -> Unit,
    onOpenExternally: () -> Unit,
    onCast: (() -> Unit)?,
    onToggleFinished: () -> Unit,
    onToggleBookmark: () -> Unit,
    onKeepVideo: (KeptVideo) -> Unit,
    onDelete: () -> Unit,
    onShowDetails: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val anime = kind == DownloadMediaKind.ANIME
    val rowColor = when {
        selected -> colors.secondaryContainer
        resuming -> colors.surfaceContainerHigh
        else -> colors.surfaceContainerLow
    }
    val accent = DownloadLibraryColors.accent(kind)
    val status = downloadedEntryStatus(entry, kind)
    val fileInfo = downloadedEntryFileInfo(entry)
    val selectLabel = stringResource(MR.strings.downloads_select)
    val duration by rememberEntryDuration(entry, anime, metadataReader)
    val pageCount by rememberEntryChapterPageCount(entry, anime, metadataReader)
    val thumbnail by rememberEntryThumbnail(entry, metadataReader)
    val preview: Any? = thumbnail ?: entry.previewUrl?.takeIf(String::isNotBlank)
    val progress = if (anime) entry.videoProgress(duration) else entry.chapterProgress(pageCount)
    val durationText = duration?.takeIf { anime }?.let { DateUtils.formatElapsedTime(it / 1000) }
    val actions: @Composable () -> Unit = {
        if (selecting) {
            IconButton(onClick = onToggleSelection) {
                Icon(
                    if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = selectLabel,
                    tint = DownloadLibraryColors.foreground,
                )
            }
        } else {
            DownloadedEntryMenu(
                entry = entry,
                kind = kind,
                onShowDetails = onShowDetails,
                onOpen = onOpen,
                onOpenExternally = onOpenExternally,
                onCast = onCast,
                onToggleFinished = onToggleFinished,
                onToggleBookmark = onToggleBookmark,
                onKeepVideo = onKeepVideo,
                onDelete = onDelete,
                iconTint = DownloadLibraryColors.foreground,
            )
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            color = rowColor,
            shape = MaterialTheme.shapes.large,
            border = if (selected || resuming) {
                BorderStroke(1.dp, colors.primary.copy(alpha = if (selected) 1f else 0.45f))
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .semantics { this.selected = selected },
        ) {
            Column(
                modifier = Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = selectLabel,
                ),
            ) {
                DownloadedEntryArtwork(
                    cover = cover,
                    preview = preview,
                    title = entry.name.takeIf { overlay },
                    duration = durationText.takeIf { overlay },
                    showPlay = anime && !selecting && overlay,
                    compact = compact,
                    kind = kind,
                    actions = actions.takeIf { overlay },
                )
                Box(Modifier.fillMaxWidth().background(DownloadLibraryColors.panel(kind))) {
                    Column(Modifier.fillMaxWidth()) {
                        if (progress != null) {
                            val bar = progress
                            LinearProgressIndicator(
                                progress = { bar },
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                gapSize = 0.dp,
                                color = accent,
                                trackColor = accent.copy(alpha = 0.16f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(
                                start = 14.dp,
                                top = 11.5.dp,
                                bottom = 11.5.dp,
                                end = if (overlay) 14.dp else 4.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (!overlay) {
                                    Text(
                                        entry.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DownloadLibraryColors.foreground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (durationText != null) {
                                        Text(
                                            durationText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = DownloadLibraryColors.foreground.copy(alpha = 0.78f),
                                        )
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (entry.finished) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = DownloadLibraryColors.foreground,
                                        )
                                    }
                                    Text(
                                        status,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (entry.started && !entry.finished) {
                                            accent
                                        } else {
                                            DownloadLibraryColors.foreground
                                        },
                                    )
                                    if (entry.bookmarked) {
                                        Icon(
                                            Icons.Outlined.Bookmark,
                                            contentDescription = stringResource(MR.strings.action_filter_bookmarked),
                                            modifier = Modifier.size(14.dp),
                                            tint = accent,
                                        )
                                    }
                                }
                                if (fileInfo.isNotBlank()) {
                                    Text(
                                        fileInfo,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = DownloadLibraryColors.foreground.copy(alpha = 0.78f),
                                    )
                                }
                            }
                            if (!overlay) actions()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntryAction(
    label: String,
    icon: ImageVector,
    close: () -> Unit,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = {
            close()
            onClick()
        },
    )
}

@Composable
private fun DownloadedItemsEmpty(
    noItems: Boolean,
    filtered: Boolean,
    onShowAll: () -> Unit,
) {
    val message = if (noItems) {
        TLMR.strings.downloads_no_playable_items
    } else {
        MR.strings.no_results_found
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(message), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (filtered) {
                    TextButton(onClick = onShowAll) {
                        Text(stringResource(MR.strings.downloads_show_all_items))
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteEntriesDialog(
    targets: List<DownloadEntry>,
    deletingAll: Boolean,
    kind: DownloadMediaKind,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val summary = targets.singleOrNull()?.name ?: downloadCountText(kind, targets.size)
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
private fun DownloadedEntryDetailsSheet(
    entry: DownloadEntry,
    kind: DownloadMediaKind,
    title: String,
    cover: Any,
    metadataReader: DownloadEntryMetadataReader,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val anime = kind == DownloadMediaKind.ANIME
    val duration by rememberEntryDuration(entry, anime, metadataReader)
    val videoMetadata by rememberEntryVideoMetadata(entry, anime, metadataReader)
    val pageCount by rememberEntryChapterPageCount(entry, anime, metadataReader)
    val modified = entry.modifiedAt.takeIf { it > 0 }?.let {
        DateUtils.formatDateTime(context, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
    }
    val edition = entry.scanlator?.takeIf(String::isNotBlank)
    val progress = if (anime) entry.videoProgress(duration) else entry.chapterProgress(pageCount)
    val preview = entry.previewUrl?.takeIf { anime && it.isNotBlank() }
    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(MR.strings.downloads_item_details),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = onDismiss) {
                    Icon(MaterialSymbols.Rounded.Close, contentDescription = stringResource(MR.strings.action_close))
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (preview == null) {
                    DownloadCover(
                        cover,
                        Modifier.width(56.dp).aspectRatio(0.70f).clip(MaterialTheme.shapes.small),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            if (preview != null) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large)) {
                    DownloadCover(cover, Modifier.matchParentSize())
                    AsyncImage(
                        model = preview,
                        contentDescription = null,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            val statusRes = when {
                entry.finished && anime -> MR.strings.downloads_watched
                entry.finished -> MR.strings.downloads_read
                entry.started -> MR.strings.downloads_in_progress
                else -> MR.strings.downloads_filter_unfinished
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainerHigh,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DownloadDetailTag(stringResource(statusRes))
                        if (entry.bookmarked) {
                            DownloadDetailTag(stringResource(MR.strings.action_filter_bookmarked))
                        }
                        DownloadDetailTag(downloadSizeText(entry.bytes))
                        duration?.let { DownloadDetailTag(DateUtils.formatElapsedTime(it / 1000)) }
                    }
                    edition?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (entry.started && !entry.finished) {
                        val resume = if (anime) {
                            stringResource(
                                MR.strings.downloads_resume_watch,
                                DateUtils.formatElapsedTime(entry.position / 1000),
                            )
                        } else {
                            stringResource(MR.strings.downloads_resume_read, entry.position + 1)
                        }
                        Text(resume, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    }
                    if (progress != null) {
                        val bar = progress
                        LinearProgressIndicator(
                            progress = { bar },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            drawStopIndicator = {},
                            gapSize = 0.dp,
                        )
                    }
                }
            }
            DownloadDetailsSection(
                title = stringResource(MR.strings.downloads_file_section),
                rows = buildList {
                    add(stringResource(MR.strings.downloads_file_name) to entry.fileName)
                    add(stringResource(MR.strings.downloads_file_size) to downloadSizeText(entry.bytes))
                    add(stringResource(MR.strings.downloads_file_path) to entry.filePath)
                    entry.fileName.substringAfterLast('.', "").takeIf(String::isNotBlank)?.let {
                        add(stringResource(TLMR.strings.downloads_file_format) to it.uppercase())
                    }
                    modified?.let { add(stringResource(MR.strings.downloads_file_modified) to it) }
                    edition?.let { add(stringResource(TLMR.strings.downloads_item_release) to it) }
                    if (!anime) {
                        pageCount?.let {
                            add(
                                stringResource(TLMR.strings.downloads_page_count) to
                                    stringResource(TLMR.strings.downloads_page_count_value, it),
                            )
                        }
                    }
                },
            )
            val videoRows = buildList {
                videoMetadata?.let { metadata ->
                    val width = metadata.width
                    val height = metadata.height
                    if (width != null && height != null) {
                        add(
                            stringResource(TLMR.strings.downloads_video_resolution) to
                                stringResource(
                                    TLMR.strings.downloads_video_resolution_value,
                                    width,
                                    height,
                                    videoQualityText(height),
                                ),
                        )
                    }
                    metadata.videoMime?.let {
                        add(stringResource(TLMR.strings.downloads_video_codec) to mediaCodecName(it))
                    }
                    metadata.videoBitrate?.let {
                        add(stringResource(TLMR.strings.downloads_video_bitrate) to mediaBitrateText(it))
                    }
                    metadata.frameRate?.let {
                        add(stringResource(TLMR.strings.downloads_video_frame_rate) to frameRateText(it))
                    }
                    metadata.audioMime?.let {
                        add(stringResource(TLMR.strings.downloads_audio_codec) to mediaCodecName(it))
                    }
                    metadata.audioBitrate?.let {
                        add(stringResource(TLMR.strings.downloads_audio_bitrate) to mediaBitrateText(it))
                    }
                    metadata.audioSampleRate?.let {
                        add(stringResource(TLMR.strings.downloads_audio_sample_rate) to sampleRateText(it))
                    }
                    metadata.audioChannels?.let {
                        add(stringResource(TLMR.strings.downloads_audio_channels) to audioChannelsText(it))
                    }
                    add(stringResource(TLMR.strings.downloads_video_tracks) to metadata.videoTrackCount.toString())
                    add(stringResource(TLMR.strings.downloads_audio_tracks) to metadata.audioTrackCount.toString())
                    add(
                        stringResource(TLMR.strings.downloads_subtitle_tracks) to
                            metadata.subtitleTrackCount.toString(),
                    )
                }
                duration?.let {
                    add(
                        stringResource(TLMR.strings.downloads_item_duration) to
                            DateUtils.formatElapsedTime(it / 1000),
                    )
                }
            }
            if (anime && videoRows.isNotEmpty()) {
                DownloadDetailsSection(stringResource(TLMR.strings.downloads_video_section), videoRows)
            }
        }
    }
}

@Composable
private fun DownloadDetailsSection(title: String, rows: List<Pair<String, String>>) {
    if (rows.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.primary,
        )
        rows.forEachIndexed { index, (label, value) ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    label,
                    modifier = Modifier.weight(0.9f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Text(
                    value,
                    modifier = Modifier.weight(1.25f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (index < rows.lastIndex) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
        }
    }
}
