package eu.kanade.tachiyomi.ui.library

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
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
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.UnifiedLibrarySectionStyle
import eu.kanade.domain.ui.model.UnifiedLibrarySwipeMode
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.ui.library.anime.AnimeLibraryTab
import eu.kanade.tachiyomi.ui.library.manga.MangaLibraryTab
import eu.kanade.tachiyomi.ui.library.manga.NovelLibraryTab
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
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

/**
 * False while the section itself owns the horizontal swipe, so the category pager does not fight
 * the outer pager for the same gesture.
 */
val LocalUnifiedLibraryCategorySwipe = compositionLocalOf { true }

/** True inside the unified library: category tabs are always shown so a swipe is never invisible. */
val LocalUnifiedLibraryCategoryTabsVisible = compositionLocalOf { false }

/** One entry of the section menu drawn on the library's own title. */
class UnifiedLibrarySectionOption(
    val label: String,
    val selected: Boolean,
    val onClick: () -> Unit,
)

/** Section menu supplied to [LibraryToolbar] when the user picks the dropdown style. */
class UnifiedLibrarySectionMenu(val options: List<UnifiedLibrarySectionOption>)

val LocalUnifiedLibrarySectionMenu = compositionLocalOf<UnifiedLibrarySectionMenu?> { null }

// Section ids, matching the order of the chips and the pages.
private const val SECTION_ANIME = 0
private const val SECTION_MANGA = 1
private const val SECTION_NOVEL = 2

// Drags that start in the app bar / category tab strip belong to those scrollers, not to the
// section switcher. 128dp covers both bars on phones and tablets.
private const val GESTURE_TOP_EXCLUSION_DP = 128
private const val SWIPE_THRESHOLD_DP = 56

/**
 * One library tab for anime, manga and novels, with a visible section switcher on top.
 *
 * The chips always switch the section, so the other libraries are reachable even when a gesture
 * would stay inside the categories. The swipe behaviour itself is configurable in Appearance.
 */
data object UnifiedLibraryTab : Tab {

    private val sections = listOf(SECTION_ANIME, SECTION_MANGA, SECTION_NOVEL)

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
        val swipeMode by uiPreferences.unifiedLibrarySwipeMode().collectPreferenceAsState()
        val sectionStyle by uiPreferences.unifiedLibrarySectionStyle().collectPreferenceAsState()
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        val layoutDirection = LocalLayoutDirection.current
        val threshold = with(LocalDensity.current) { SWIPE_THRESHOLD_DP.dp.toPx() }
        val topExclusion = with(LocalDensity.current) { GESTURE_TOP_EXCLUSION_DP.dp.toPx() }

        val pagerState = rememberPagerState(
            initialPage = sections.indexOf(uiPreferences.unifiedLibrarySection().get())
                .coerceAtLeast(0),
        ) { sections.size }

        LaunchedEffect(pagerState.currentPage) {
            sections.getOrNull(pagerState.currentPage)?.let {
                uiPreferences.unifiedLibrarySection().set(it)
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

        val edgeGesture = Modifier.pointerInput(invertSwipe, threshold, topExclusion, layoutDirection) {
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
                        change.consume()
                        if (!triggered && abs(totalX) >= threshold) {
                            triggered = true
                            goToSection(pagerState.currentPage, if (invertSwipe) !forward else forward)
                        }
                    }
                }
            }
        }

        val sectionMenu = UnifiedLibrarySectionMenu(
            options = sections.mapIndexed { index, section ->
                UnifiedLibrarySectionOption(
                    label = stringResource(sectionTitle(section)),
                    selected = index == pagerState.currentPage,
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                )
            },
        )

        Column(modifier = Modifier.fillMaxSize()) {
            if (sectionStyle != UnifiedLibrarySectionStyle.DROPDOWN) {
                SectionChips(
                    sections = sections,
                    selectedSection = sections.getOrNull(pagerState.currentPage) ?: SECTION_ANIME,
                    onSelect = { section ->
                        scope.launch { pagerState.animateScrollToPage(sections.indexOf(section)) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // With chips the status bar is already reserved; the dropdown lives in the
                    // library's own toolbar, which handles its insets.
                    .then(
                        if (sectionStyle != UnifiedLibrarySectionStyle.DROPDOWN) {
                            Modifier.consumeWindowInsets(WindowInsets.statusBars)
                        } else {
                            Modifier
                        },
                    )
                    .then(if (swipeMode == UnifiedLibrarySwipeMode.EDGE) edgeGesture else Modifier),
            ) {
                CompositionLocalProvider(
                    LocalUnifiedLibraryEdges provides edges,
                    LocalUnifiedLibraryCategorySwipe provides (swipeMode != UnifiedLibrarySwipeMode.SECTION),
                    LocalUnifiedLibraryCategoryTabsVisible provides true,
                    LocalUnifiedLibrarySectionMenu provides sectionMenu
                        .takeIf { sectionStyle == UnifiedLibrarySectionStyle.DROPDOWN },
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        userScrollEnabled = swipeMode == UnifiedLibrarySwipeMode.SECTION,
                    ) { page ->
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
}

/** Swallows horizontal drags so touching the selector never flips to another section by accident. */
private fun Modifier.consumeHorizontalDrags(): Modifier = pointerInput(Unit) {
    detectHorizontalDragGestures { change, _ -> change.consume() }
}

@Composable
private fun SectionChips(
    sections: List<Int>,
    selectedSection: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .consumeHorizontalDrags(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        sections.forEach { section ->
            FilterChip(
                modifier = Modifier.weight(1f),
                selected = section == selectedSection,
                onClick = { onSelect(section) },
                label = {
                    Text(
                        text = stringResource(sectionTitle(section)),
                        maxLines = 1,
                    )
                },
            )
        }
    }
}

private fun sectionTitle(section: Int): StringResource = when (section) {
    SECTION_MANGA -> AYMR.strings.label_manga
    SECTION_NOVEL -> AYMR.strings.label_novel
    else -> AYMR.strings.label_anime
}
