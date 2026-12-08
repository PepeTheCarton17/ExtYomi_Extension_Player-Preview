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
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.ui.library.anime.AnimeLibraryTab
import eu.kanade.tachiyomi.ui.library.manga.MangaLibraryTab
import eu.kanade.tachiyomi.ui.library.manga.NovelLibraryTab
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.injectLazy
import kotlin.math.abs
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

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

// Section ids, matching the order used by the saved preference and the library content below.
private const val SECTION_ANIME = 0
private const val SECTION_MANGA = 1
private const val SECTION_NOVEL = 2

// Drags that start in the app bar / category tab strip belong to those scrollers, not to the
// section switcher. 128dp covers both bars on phones and tablets.
private const val GESTURE_TOP_EXCLUSION_DP = 128
private const val SWIPE_THRESHOLD_DP = 56

/**
 * One library tab for anime, manga and novels.
 *
 * Each section keeps its own toolbar, category tabs and category pager. A horizontal swipe moves
 * through the categories; once the section's category pager reaches its first or last category, the
 * same drag switches to the previous/next section (wrapping from the last to the first).
 */
data object UnifiedLibraryTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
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
        val invertSwipe by uiPreferences.unifiedLibraryInvertSwipe().collectPreferenceAsState()
        val enabledTabs by uiPreferences.bottomNavTabs().collectPreferenceAsState()
        // Only the libraries the user enabled take part, so no ghost sections appear.
        val sections = remember(enabledTabs) {
            buildList {
                if (NavTab.Anime.prefKey in enabledTabs) add(SECTION_ANIME)
                if (NavTab.Manga.prefKey in enabledTabs) add(SECTION_MANGA)
                if (NavTab.Novel.prefKey in enabledTabs) add(SECTION_NOVEL)
            }.ifEmpty { listOf(SECTION_ANIME) }
        }

        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        val layoutDirection = LocalLayoutDirection.current
        val threshold = with(LocalDensity.current) { SWIPE_THRESHOLD_DP.dp.toPx() }
        val topExclusion = with(LocalDensity.current) { GESTURE_TOP_EXCLUSION_DP.dp.toPx() }

        val pagerState = rememberPagerState(
            initialPage = sections.indexOf(uiPreferences.unifiedLibrarySection().get())
                .coerceAtLeast(0),
        ) { sections.size }

        LaunchedEffect(pagerState.currentPage, sections) {
            sections.getOrNull(pagerState.currentPage)?.let {
                uiPreferences.unifiedLibrarySection().set(it)
            }
        }
        // Disabling a library while it is open leaves the page index past the new end.
        LaunchedEffect(sections.size) {
            if (pagerState.currentPage > sections.lastIndex) {
                pagerState.scrollToPage(sections.lastIndex.coerceAtLeast(0))
            }
        }

        val edges = remember { UnifiedLibraryEdges() }
        var switching by remember { mutableStateOf(false) }

        fun goToSection(fromPage: Int, forward: Boolean) {
            if (switching || sections.size <= 1) return
            val raw = if (forward) fromPage + 1 else fromPage - 1
            val wrapped = raw !in sections.indices
            val target = when {
                raw >= sections.size -> 0
                raw < 0 -> sections.size - 1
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

        val gestureModifier = Modifier.pointerInput(invertSwipe, threshold, topExclusion, layoutDirection) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // The app bar and the category tabs sit above this line and scroll horizontally
                // on their own; stealing their drags made the strip impossible to scroll.
                if (down.position.y < topExclusion) return@awaitEachGesture
                var totalX = 0f
                var totalY = 0f
                var horizontal = false
                var decided = false
                var consuming = false
                var triggered = false
                var forward = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed()) break
                    val delta = change.positionChange()
                    totalX += delta.x
                    totalY += delta.y
                    if (!horizontal && abs(totalX) > viewConfiguration.touchSlop) {
                        // A mostly vertical drag belongs to the list, not to the section switcher.
                        horizontal = abs(totalX) > abs(totalY)
                        if (!horizontal) break
                    }
                    if (!horizontal) continue
                    if (!decided) {
                        decided = true
                        // Dragging towards the next page is a left drag in LTR and a right drag in RTL.
                        forward = if (layoutDirection == LayoutDirection.Rtl) {
                            totalX > 0f
                        } else {
                            totalX < 0f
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
                    when (sections.getOrNull(page) ?: SECTION_ANIME) {
                        SECTION_ANIME -> AnimeLibraryTab.Content()
                        SECTION_MANGA -> MangaLibraryTab.Content()
                        else -> NovelLibraryTab.Content()
                    }
                }
            }
        }
    }
}
