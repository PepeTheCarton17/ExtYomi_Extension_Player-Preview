package eu.kanade.presentation.history.components.hero

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import eu.kanade.domain.history.HistoryEntry
import eu.kanade.domain.history.HistoryMedia

/** Big cover cards of the "continue" section. */
@Composable
fun HistoryHero(
    entries: List<HistoryEntry>,
    media: HistoryMedia,
    pagerState: PagerState,
    onResume: (HistoryEntry) -> Unit,
    onLongClick: (HistoryEntry) -> Unit,
    maxCardHeight: Dp,
    modifier: Modifier = Modifier,
) {
    ContinueCardPager(
        entries = entries,
        media = media,
        pagerState = pagerState,
        onResume = onResume,
        onLongClick = onLongClick,
        maxCardHeight = maxCardHeight,
        modifier = modifier,
    )
}
