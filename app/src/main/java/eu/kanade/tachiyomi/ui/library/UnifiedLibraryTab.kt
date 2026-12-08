package eu.kanade.tachiyomi.ui.library

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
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
 * Bounds of the category pager of the section that is currently visible. The unified library reads
 * them to know when a horizontal drag has nowhere left to scroll inside the section.
 */
class UnifiedLibraryEdges {
    var canScrollBack by mutableStateOf(true)
    var canScrollForward by mutableStateOf(true)

    fun update(canScrollBack: Boolean, canScrollForward: Boolean) {
        this.canScrollBack = canScrollBack
        this.canScrollForward = canScrollForward
    }
}

val LocalUnifiedLibraryEdges = compositionLocalOf<UnifiedLibraryEdges?> { null }

/**
 * One library tab for anime, manga and novels.
 *
 * Each section keeps its own toolbar, category tabs and category pager. A horizontal swipe moves
 * through the categories; once the section's category pager reaches its first or last category, the
 * same drag switches to the previous/next section (wrapping from novels back to anime).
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
        val layoutDirection = LocalLayoutDirection.current
        val threshold = with(LocalDensity.current) { SWIPE_THRESHOLD_DP.dp.toPx() }

        val pagerState = rememberPagerState(
            initialPage = uiPreferences.unifiedLibrarySection().get().coerceIn(0, SECTION_COUNT - 1),
        ) { SECTION_COUNT }

        LaunchedEffect(pagerState.currentPage) {
            uiPreferences.unifiedLibrarySection().set(pagerState.currentPage)
        }

        val edges = remember { UnifiedLibraryEdges() }
        var switching by remember { mutableStateOf(false) }

        fun goToSection(fromPage: Int, forward: Boolean) {
            if (switching) return
            val raw = if (forward) fromPage + 1 else fromPage - 1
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

        val gestureModifier = Modifier.pointerInput(invertSwipe, threshold, layoutDirection) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var totalX = 0f
                var horizontal = false
                var decided = false
                var consuming = false
                var triggered = false
                var forward = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed()) break
                    totalX += change.positionChange().x
                    if (!horizontal && abs(totalX) > viewConfiguration.touchSlop) {
                        horizontal = true
                    }
                    if (!horizontal) continue
                    if (!decided) {
                        decided = true
                        // A gesture towards the next page is a left drag in LTR and a right drag in RTL.
                        forward = if (layoutDirection == LayoutDirection.Rtl) {
                            totalX < 0f
                        } else {
                            totalX > 0f
                        }
                        val hasRoom = if (forward) edges.canScrollForward else edges.canScrollBack
                        consuming = !hasRoom
                    }
                    if (consuming) {
                        // The whole gesture belongs to the section switcher; the category pager
                        // must not start moving from the remaining movement.
                        change.consume()
                        if (!triggered && abs(totalX) >= threshold) {
                            triggered = true
                            // Inverting swaps which gesture advances to the next section.
                            goToSection(pagerState.currentPage, if (invertSwipe) !forward else forward)
                        }
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize().then(gestureModifier)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                // Only the edge gesture above moves between sections; the pages host their own
                // horizontal category pagers.
                userScrollEnabled = false,
            ) { page ->
                CompositionLocalProvider(LocalUnifiedLibraryEdges provides edges) {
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
