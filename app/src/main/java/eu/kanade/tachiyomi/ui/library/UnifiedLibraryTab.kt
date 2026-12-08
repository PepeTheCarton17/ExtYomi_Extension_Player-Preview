package eu.kanade.tachiyomi.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.ui.library.anime.AnimeLibraryTab
import eu.kanade.tachiyomi.ui.library.manga.MangaLibraryTab
import eu.kanade.tachiyomi.ui.library.manga.NovelLibraryTab
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.injectLazy
import kotlin.math.abs

/**
 * True while a library tab renders inside the unified pager. It turns off the inner category
 * pager's overscroll so a drag that reaches the first/last category is handed to the section
 * switcher instead of being eaten by the edge glow.
 */
val LocalUnifiedLibraryActive = compositionLocalOf { false }

/**
 * One library tab for anime, manga and novels.
 *
 * Each section keeps its own toolbar, category tabs and category pager. A horizontal swipe moves
 * through the categories; once the section's category pager reaches its first or last category, the
 * leftover drag switches to the previous/next section (wrapping from novels back to anime).
 */
data object UnifiedLibraryTab : Tab {

    private const val SECTION_COUNT = 3
    private const val SWIPE_THRESHOLD_DP = 56

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current.key == key
            return TabOptions(
                index = 0u,
                title = stringResource(MR.strings.label_library),
                icon = rememberVectorPainter(Icons.Outlined.CollectionsBookmark),
            )
        }

    override suspend fun onReselect(navigator: Navigator) {
        // Nothing to do: each section keeps its own state while the tab is open.
    }

    @Composable
    override fun Content() {
        val uiPreferences: UiPreferences by injectLazy()
        val invertSwipe by uiPreferences.unifiedLibraryInvertSwipe().collectAsState()
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        val threshold = with(LocalDensity.current) { SWIPE_THRESHOLD_DP.dp.toPx() }

        val pagerState = rememberPagerState(
            initialPage = uiPreferences.unifiedLibrarySection().get().coerceIn(0, SECTION_COUNT - 1),
        ) { SECTION_COUNT }

        LaunchedEffect(pagerState.currentPage) {
            uiPreferences.unifiedLibrarySection().set(pagerState.currentPage)
        }

        var accumulated by remember { mutableFloatStateOf(0f) }
        var switching by remember { mutableStateOf(false) }

        val connection = remember(invertSwipe, threshold) {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    if (available.x == 0f) return Offset.Zero
                    // A change of direction means the user dragged back: start counting again.
                    if (accumulated != 0f && (accumulated > 0f) != (available.x > 0f)) {
                        accumulated = 0f
                    }
                    accumulated += available.x
                    if (!switching && abs(accumulated) >= threshold) {
                        // Positive x means the finger moved right, i.e. towards the previous page.
                        val towardsPrevious = accumulated > 0f
                        accumulated = 0f
                        val forward = if (invertSwipe) towardsPrevious else !towardsPrevious
                        val current = pagerState.currentPage
                        val raw = if (forward) current + 1 else current - 1
                        val wrapped = raw !in 0 until SECTION_COUNT
                        val target = when {
                            raw >= SECTION_COUNT -> 0
                            raw < 0 -> SECTION_COUNT - 1
                            else -> raw
                        }
                        switching = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch {
                            try {
                                if (wrapped) {
                                    pagerState.scrollToPage(target)
                                } else {
                                    pagerState.animateScrollToPage(target)
                                }
                            } finally {
                                switching = false
                            }
                        }
                    }
                    return Offset.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    accumulated = 0f
                    return Velocity.Zero
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(connection),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                // Only the section switcher above moves the pages; the pages themselves host their
                // own horizontal category pagers.
                userScrollEnabled = false,
            ) { page ->
                CompositionLocalProvider(
                    LocalUnifiedLibraryActive provides true,
                ) {
                    when (page) {
                        0 -> AnimeLibraryTab.Content()
                        1 -> MangaLibraryTab.Content()
                        else -> NovelLibraryTab.Content()
                    }
                }
            }
        }
    }
}
