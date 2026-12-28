package eu.kanade.presentation.history

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import eu.kanade.domain.history.HistoryContent
import eu.kanade.domain.history.HistoryEntry
import eu.kanade.domain.history.HistoryLayout
import eu.kanade.domain.history.HistoryMedia
import eu.kanade.domain.history.HistoryRow
import eu.kanade.domain.history.SegmentPosition
import eu.kanade.domain.history.segmentPosition
import eu.kanade.presentation.history.components.HistoryRowSheet
import eu.kanade.presentation.history.components.card.HistoryTitleCard
import eu.kanade.presentation.history.components.card.segmentShape
import eu.kanade.presentation.history.components.compact.HistoryCompactTitle
import eu.kanade.presentation.history.components.hero.HistoryHero
import eu.kanade.presentation.history.components.timeline.HistoryDayHeader
import eu.kanade.presentation.history.components.timeline.TimelineInsets
import eu.kanade.presentation.history.components.timeline.timelineRail
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.padding
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MaxContentWidth = 720.dp
private val MinWidthForRail = 360.dp
private val WideLayoutMinWidth = 720.dp
private val ThreeColumnMinWidth = 1120.dp

@Composable
fun HistoryList(
    content: HistoryContent,
    media: HistoryMedia,
    layout: HistoryLayout,
    showContinue: Boolean,
    actions: HistoryActions,
    selection: HistorySelectionState,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val layoutDirection = LocalLayoutDirection.current
    val timeFormatter = remember(locale) {
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
        DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    }

    var sheetRow by remember { mutableStateOf<HistoryRow?>(null) }
    val heroEntries = content.continueEntries.takeIf {
        layout == HistoryLayout.Detailed && showContinue && it.isNotEmpty()
    }
    val listState = rememberLazyListState()
    val heroPager = rememberPagerState(pageCount = { heroEntries?.size ?: 0 })

    val listPadding = PaddingValues(
        start = contentPadding.calculateStartPadding(layoutDirection),
        end = contentPadding.calculateEndPadding(layoutDirection),
        top = 8.dp,
        bottom = contentPadding.calculateBottomPadding() + 16.dp,
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val columns = when {
            maxWidth >= ThreeColumnMinWidth -> 3
            maxWidth >= WideLayoutMinWidth -> 2
            else -> 1
        }
        val useGrid = columns > 1
        val insets = TimelineInsets(showRail = !useGrid && maxWidth >= MinWidthForRail)
        // Leave more room for the Continue cards on wide layouts where they sit in a horizontal row.
        val maxCardHeight = if (useGrid) {
            (maxHeight * 0.42f).coerceIn(220.dp, 300.dp)
        } else {
            (maxHeight * 0.42f).coerceIn(160.dp, 260.dp)
        }
        val railColor = MaterialTheme.colorScheme.outlineVariant
        FastScrollLazyColumn(
            modifier = if (useGrid) Modifier.fillMaxWidth() else Modifier.widthIn(max = MaxContentWidth),
            state = listState,
            contentPadding = listPadding,
        ) {
            heroEntries?.let { entries ->
                item(key = "continue", contentType = "continue") {
                    HistoryHero(
                        entries = entries,
                        media = media,
                        pagerState = heroPager,
                        onResume = actions.onClickResume,
                        onLongClick = { sheetRow = HistoryRow(listOf(it)) },
                        maxCardHeight = maxCardHeight,
                    )
                }
            }

            content.days.forEachIndexed { index, day ->
                stickyHeader(key = "day-${day.date}", contentType = "header") {
                    HistoryDayHeader(
                        date = day.date,
                        titleCount = day.rows.size,
                        insets = insets,
                        isFirstDay = index == 0,
                        singleLine = layout == HistoryLayout.Compact && !useGrid,
                    )
                }
                if (useGrid) {
                    val chunks = day.rows.chunked(columns)
                    if (layout == HistoryLayout.Compact) {
                        itemsIndexed(
                            items = chunks,
                            key = { chunkIndex, _ -> "compact-${day.date}-$chunkIndex" },
                            contentType = { _, _ -> "compactRowChunk" },
                        ) { chunkIndex, chunk ->
                            CompactRowChunk(
                                chunk = chunk,
                                columns = columns,
                                media = media,
                                timeFormatter = timeFormatter,
                                actions = actions,
                                selection = selection,
                                onOpenMenu = { sheetRow = it },
                                modifier = Modifier
                                    .animateItem()
                                    .padding(insets.horizontal)
                                    .padding(
                                        top = 1.dp,
                                        bottom = if (chunkIndex == chunks.lastIndex) 12.dp else 1.dp,
                                    ),
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = chunks,
                            key = { chunkIndex, _ -> "cards-${day.date}-$chunkIndex" },
                            contentType = { _, _ -> "cardRowChunk" },
                        ) { chunkIndex, chunk ->
                            CardRowChunk(
                                chunk = chunk,
                                columns = columns,
                                media = media,
                                timeFormatter = timeFormatter,
                                actions = actions,
                                selection = selection,
                                onOpenTitleMenu = { sheetRow = it },
                                onOpenEntryMenu = { sheetRow = HistoryRow(listOf(it)) },
                                modifier = Modifier
                                    .animateItem()
                                    .padding(insets.horizontal)
                                    .padding(
                                        top = 6.dp,
                                        bottom = if (chunkIndex == chunks.lastIndex) 12.dp else 6.dp,
                                    ),
                            )
                        }
                    }
                    return@forEachIndexed
                }
                if (layout == HistoryLayout.Compact) {
                    itemsIndexed(
                        items = day.rows,
                        key = { _, row -> "row-${day.date}-${row.latest.titleId}" },
                        contentType = { _, _ -> "compactRow" },
                    ) { rowIndex, row ->
                        HistoryCompactTitle(
                            modifier = Modifier
                                .animateItem()
                                .timelineRail(insets, railColor)
                                .padding(insets.horizontal)
                                .padding(top = 1.dp, bottom = if (rowIndex == day.rows.lastIndex) 12.dp else 1.dp),
                            row = row,
                            media = media,
                            shape = segmentShape(segmentPosition(rowIndex, day.rows.size)),
                            timeFormatter = timeFormatter,
                            actions = actions,
                            selection = selection,
                            onOpenMenu = { sheetRow = row },
                        )
                    }
                    return@forEachIndexed
                }
                items(
                    items = day.rows,
                    key = { "row-${day.date}-${it.latest.titleId}" },
                    contentType = { "row" },
                ) { row ->
                    HistoryTitleCard(
                        modifier = Modifier
                            .animateItem()
                            .timelineRail(insets, railColor)
                            .padding(insets.horizontal)
                            .padding(vertical = 6.dp),
                        row = row,
                        media = media,
                        timeFormatter = timeFormatter,
                        actions = actions,
                        selection = selection,
                        onOpenTitleMenu = { sheetRow = row },
                        onOpenEntryMenu = { sheetRow = HistoryRow(listOf(it)) },
                    )
                }
            }
        }
    }

    sheetRow?.let { row ->
        HistoryRowSheet(
            row = row,
            media = media,
            timeFormatter = timeFormatter,
            actions = actions,
            onSelect = { selection.toggle(row.entryIds) },
            onDismissRequest = { sheetRow = null },
        )
    }
}

@Composable
private fun CompactRowChunk(
    chunk: List<HistoryRow>,
    columns: Int,
    media: HistoryMedia,
    timeFormatter: DateTimeFormatter,
    actions: HistoryActions,
    selection: HistorySelectionState,
    onOpenMenu: (HistoryRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
        verticalAlignment = Alignment.Top,
    ) {
        chunk.forEach { row ->
            key(row.latest.titleId) {
                HistoryCompactTitle(
                    modifier = Modifier.weight(1f),
                    row = row,
                    media = media,
                    shape = segmentShape(SegmentPosition.Single),
                    timeFormatter = timeFormatter,
                    actions = actions,
                    selection = selection,
                    onOpenMenu = { onOpenMenu(row) },
                )
            }
        }
        repeat(columns - chunk.size) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CardRowChunk(
    chunk: List<HistoryRow>,
    columns: Int,
    media: HistoryMedia,
    timeFormatter: DateTimeFormatter,
    actions: HistoryActions,
    selection: HistorySelectionState,
    onOpenTitleMenu: (HistoryRow) -> Unit,
    onOpenEntryMenu: (HistoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
        verticalAlignment = Alignment.Top,
    ) {
        chunk.forEach { row ->
            key(row.latest.titleId) {
                HistoryTitleCard(
                    modifier = Modifier.weight(1f),
                    row = row,
                    media = media,
                    timeFormatter = timeFormatter,
                    actions = actions,
                    selection = selection,
                    onOpenTitleMenu = { onOpenTitleMenu(row) },
                    onOpenEntryMenu = onOpenEntryMenu,
                )
            }
        }
        repeat(columns - chunk.size) {
            Spacer(Modifier.weight(1f))
        }
    }
}
