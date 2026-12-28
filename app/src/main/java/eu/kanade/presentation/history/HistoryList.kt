package eu.kanade.presentation.history

import android.text.format.DateFormat
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import eu.kanade.domain.history.HistoryLayout
import eu.kanade.domain.history.HistoryMedia
import eu.kanade.domain.history.HistoryRow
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
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MaxContentWidth = 720.dp
private val MinWidthForRail = 360.dp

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
        val insets = TimelineInsets(showRail = maxWidth >= MinWidthForRail)
        val maxCardHeight = (maxHeight * 0.42f).coerceIn(160.dp, 260.dp)
        val railColor = MaterialTheme.colorScheme.outlineVariant
        FastScrollLazyColumn(
            modifier = Modifier.widthIn(max = MaxContentWidth),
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
                        singleLine = layout == HistoryLayout.Compact,
                    )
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
