package eu.kanade.presentation.history.components.hero

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.domain.history.ContinueCardShape
import eu.kanade.domain.history.HistoryEntry
import eu.kanade.domain.history.HistoryMedia
import eu.kanade.domain.history.continueCardSize
import eu.kanade.presentation.history.components.ArtworkPill
import eu.kanade.presentation.history.continueTitle
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.padding

private val WideHeroMinWidth = 720.dp
private const val POSTER_ASPECT_RATIO = 2f / 3f

/**
 * Big cover cards of the "continue" section. Phones get the centered pager with its neighbors
 * peeking; wide screens get a horizontally scrollable row that uses the whole width.
 */
@Composable
fun ContinueCardPager(
    entries: List<HistoryEntry>,
    media: HistoryMedia,
    pagerState: PagerState,
    onResume: (HistoryEntry) -> Unit,
    onLongClick: (HistoryEntry) -> Unit,
    maxCardHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val sectionLabel = "${media.continueTitle()}, ${entries.size}"
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                heading()
                contentDescription = sectionLabel
            },
    ) {
        if (maxWidth >= WideHeroMinWidth) {
            WideContinueRow(
                entries = entries,
                media = media,
                onResume = onResume,
                onLongClick = onLongClick,
                maxCardHeight = maxCardHeight,
            )
        } else {
            CenteredContinuePager(
                entries = entries,
                media = media,
                pagerState = pagerState,
                onResume = onResume,
                onLongClick = onLongClick,
                maxWidth = maxWidth,
                maxCardHeight = maxCardHeight,
            )
        }
    }
}

@Composable
private fun WideContinueRow(
    entries: List<HistoryEntry>,
    media: HistoryMedia,
    onResume: (HistoryEntry) -> Unit,
    onLongClick: (HistoryEntry) -> Unit,
    maxCardHeight: Dp,
) {
    val cardHeight = maxCardHeight.coerceIn(180.dp, 300.dp)
    // Keep the same minimum width as the phone poster so the resume button never clips.
    val cardWidth = (cardHeight * POSTER_ASPECT_RATIO).coerceAtLeast(210.dp)
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .nestedScroll(CarouselOverscrollLock),
        contentPadding = PaddingValues(
            horizontal = MaterialTheme.padding.medium,
            vertical = MaterialTheme.padding.mediumSmall,
        ),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        itemsIndexed(entries, key = { _, entry -> entry.historyId }) { _, entry ->
            Box(
                modifier = Modifier
                    .size(width = cardWidth, height = cardHeight)
                    .clip(ContinueCardCornerShape),
            ) {
                ContinueCard(
                    entry = entry,
                    media = media,
                    shape = ContinueCardShape.Poster,
                    isCentered = true,
                    onClick = { onResume(entry) },
                    onLongClick = { onLongClick(entry) },
                    modifier = Modifier.fillMaxSize(),
                )
                if (entry.sourceName.isNotEmpty()) {
                    ArtworkPill(
                        text = entry.sourceName,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(MaterialTheme.padding.small)
                            .widthIn(max = cardWidth * 0.6f)
                            .clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

@Composable
private fun CenteredContinuePager(
    entries: List<HistoryEntry>,
    media: HistoryMedia,
    pagerState: PagerState,
    onResume: (HistoryEntry) -> Unit,
    onLongClick: (HistoryEntry) -> Unit,
    maxWidth: Dp,
    maxCardHeight: Dp,
) {
    val scope = rememberCoroutineScope()
    val cardSize = continueCardSize(maxWidth.value, maxCardHeight.value)
    val cardWidth = cardSize.widthDp.dp
    val sidePadding = ((maxWidth - cardWidth) / 2).coerceAtLeast(0.dp)
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.nestedScroll(CarouselOverscrollLock),
        contentPadding = PaddingValues(horizontal = sidePadding, vertical = 12.dp),
        pageSize = PageSize.Fixed(cardWidth),
        pageSpacing = 12.dp,
        beyondViewportPageCount = 1,
        key = { entries[it].historyId },
    ) { page ->
        val entry = entries[page]
        val isCentered = page == pagerState.currentPage
        Box(
            Modifier
                .height(cardSize.heightDp.dp)
                .coverFlowEffect(pagerState, page),
        ) {
            ContinueCard(
                entry = entry,
                media = media,
                shape = cardSize.shape,
                isCentered = isCentered,
                onClick = {
                    if (isCentered) onResume(entry) else scope.launch { pagerState.animateScrollToPage(page) }
                },
                onLongClick = { onLongClick(entry) },
                modifier = Modifier.fillMaxSize(),
            )
            // The card's description and the section heading already say what the pills do.
            if (entry.sourceName.isNotEmpty()) {
                ArtworkPill(
                    text = entry.sourceName,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .widthIn(max = cardWidth * 0.6f)
                        .clearAndSetSemantics {},
                )
            }
            if (isCentered) {
                ArtworkPill(
                    text = "${page + 1} / ${entries.size}",
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clearAndSetSemantics {},
                )
            }
        }
    }
}
