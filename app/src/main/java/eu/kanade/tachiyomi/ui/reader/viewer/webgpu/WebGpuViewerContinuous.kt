package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuous
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.AutoScrollFrameClock
import eu.kanade.tachiyomi.ui.reader.viewer.mouseWheelPaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max

class WebGpuViewerContinuous(activity: ReaderActivity, val useGap: Boolean = false) :
    WebGpuViewer(activity, isReversed = false, isVertical = true, viewerState = ImageViewerContinuousState()) {

    override val isContinuous: Boolean get() = true

    // How many pages the viewport shows depends on the zoom, and a page on screen has to be
    // decoded rather than merely reserved - so the window follows what the last frame reached.
    override val preloadAhead get() = max(3, state.pagesBelow)
    override val preloadBehind get() = max(2, state.pagesAbove)

    override val cacheSize get() = 2 + 2 * max(4, state.pagesAbove + state.pagesBelow)

    private val state get() = viewerState as ImageViewerContinuousState

    @Composable
    override fun Content(modifier: Modifier) {
        ImageViewerContinuous(modifier = modifier.mouseWheelPaging(this), state = state)
    }

    private var autoScrollJob: Job? = null
    private val autoScrollClock = AutoScrollFrameClock()

    init {
        state.backgroundColor = readerBackgroundColor()

        viewerState.onTap = { offset ->
            // Only pause on a tap when the menu is hidden; while the menu is up, a tap is meant to
            // dismiss/use it and shouldn't stop the scroll.
            if (!activity.viewModel.state.value.menuVisible && pauseAutoScroll()) {
                scope.launch { activity.showMenu() }
            } else {
                activity.onViewerTap(offset)
            }
        }

        state.onViewport = { readThrough ->
            val pageChanged = readThrough !== lastReadThrough
            if (pageChanged) {
                lastReadThrough = readThrough
                readThrough?.let { select(it) }
            }

            val page0 = state.getPage(0)
            val edge = (page0 is TransitionPage && page0.prevChapter == null) ||
                (readThrough is TransitionPage && readThrough.nextChapter == null)

            val first = wasAtEdge == null
            val edgeChanged = edge != wasAtEdge
            wasAtEdge = edge
            if (edge) {
                if (edgeChanged) scope.launch { activity.showMenu() }
            } else if (!first && (edgeChanged || pageChanged) && !activity.isScrollingThroughPages) {
                scope.launch { activity.hideMenu() }
            }
        }
    }

    /** Null until the first frame, so opening mid-document neither shows nor hides. */
    @Volatile
    private var wasAtEdge: Boolean? = null

    @Volatile
    private var lastReadThrough: ImagePage? = null

    /**
     * Mark [imagePage] read - its bottom has cleared the viewport, which is later than
     * onPageChange's "top arrived" and the reason this mode selects from here: scrolling up to
     * reveal the page above would otherwise walk progress back past pages still on screen.
     */
    private fun select(imagePage: ImagePage) {
        val page = readerPageFor(imagePage) ?: return
        scope.launch { activity.onPageSelected(page) }
    }

    private fun readerPageFor(imagePage: ImagePage): ReaderPage? {
        // Off the page itself: a transition page is never currentPage (the scroll walk stops
        // before it), so it is the first thing a preload evicts.
        if (imagePage is TransitionPage) return imagePage.prevChapter?.pages?.lastOrNull()

        // Only an image page needs the lookup - nothing on it names its ReaderPage. Evicted
        // means scrolled well clear of, so there is no progress left to report.
        return (viewerPageFor(imagePage) as? ViewerReaderPage)?.page
    }

    /**
     * Toggles webtoon auto-scroll and returns whether it is now running. Speed follows
     * [eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.webtoonAutoScrollSpeed], refreshed
     * a few times per second so the slider still responds live.
     */
    fun toggleAutoScroll(): Boolean {
        if (autoScrollJob?.isActive == true) stopAutoScroll() else startAutoScroll()
        return autoScrollJob?.isActive == true
    }

    private fun startAutoScroll() {
        autoScrollJob?.cancel()
        autoScrollClock.reset()
        val density = activity.resources.displayMetrics.density
        // The frame clock resumes from Choreographer's callback. With Dispatchers.Main the
        // continuation is posted through a Handler message for the next frame, which adds
        // visible stutter to the scroll; Main.immediate resumes inline, before the frame draw.
        autoScrollJob = scope.launch(Dispatchers.Main.immediate) {
            var cachedDpPerSecond = 0f
            var framesUntilSpeedRefresh = 0
            while (isActive) {
                val deltaMs = autoScrollClock.awaitFrameDeltaMs()
                if (framesUntilSpeedRefresh <= 0) {
                    val level = readerPreferences.webtoonAutoScrollSpeed().get().coerceIn(1, MAX_AUTO_SCROLL_LEVEL)
                    cachedDpPerSecond = AUTO_SCROLL_MIN_DP_PER_SEC +
                        (level - 1) * (AUTO_SCROLL_MAX_DP_PER_SEC - AUTO_SCROLL_MIN_DP_PER_SEC) /
                        (MAX_AUTO_SCROLL_LEVEL - 1)
                    framesUntilSpeedRefresh = SPEED_REFRESH_FRAMES
                }
                framesUntilSpeedRefresh--
                // Don't fight a drag, fling or pinch; resume automatically when it settles.
                if (!state.isPanning && !state.isFlinging && !state.isScaleAnimating) {
                    val before = state.documentYDouble
                    state.scrollBy(cachedDpPerSecond * density * deltaMs / 1000f)
                    if (state.documentYDouble != before) {
                        // scrollBy moves the camera, but the WebGPU surface only captures a new
                        // frame when invalidated; without this it jumped in steps on the next
                        // decode or input event.
                        reportAutoScrollViewport()
                        state.invalidate()
                    }
                }
            }
        }
    }

    /**
     * Reports where the continuous viewport read through while auto-scroll moves it directly.
     * The viewer only calls [ImageViewerContinuousState.onViewport] during its own drags and
     * flings, so auto-scroll has to do the same before marking a page as read.
     */
    private fun reportAutoScrollViewport() {
        val screenH = state.height
        if (screenH <= 0) return
        val scale = state.scale.takeIf { it > 0f } ?: 1f
        val screenBottom = screenH / scale
        var y = -state.scrollY
        var readThrough: ImagePage? = null
        var index = 0
        while (index <= ImageViewerContinuousState.MAX_VISIBLE_PAGES && y < screenBottom) {
            val page = state.getPage(index) ?: break
            val contentHeight = state.getPageHeight(page)
            if (contentHeight > 0f && y + contentHeight <= screenBottom + 0.5f) {
                readThrough = page
            }
            val slotHeight = state.getPageSlotHeight(page)
            if (slotHeight <= 0f) break
            y += slotHeight
            index++
        }
        if (readThrough == null) {
            readThrough = state.getPage(-1)?.takeIf { state.getPageHeight(it) > 0f }
        }
        state.onViewport?.runCatching { invoke(readThrough) }
    }

    private fun stopAutoScroll() {
        autoScrollJob?.cancel()
        autoScrollJob = null
    }

    private fun pauseAutoScroll(): Boolean {
        if (autoScrollJob?.isActive != true) return false
        stopAutoScroll()
        activity.viewModel.setAutoScrollActive(false)
        return true
    }

    override fun destroy() {
        stopAutoScroll()
        state.onViewport = null
        lastReadThrough = null
        wasAtEdge = null
        super.destroy()
    }

    private fun scrollByHalfPage(direction: Int) {
        state.animateScroll(direction * state.height / 2f)
    }

    override fun moveRight() = scrollByHalfPage(1)

    override fun moveLeft() = scrollByHalfPage(-1)

    override fun moveToPage(page: ReaderPage) {
        super.moveToPage(page)
        wasAtEdge = null
        lastReadThrough = null
        // Also for a jump to the page already showing, which turns nothing to slide in.
        state.resetScroll()
    }

    override fun animateTurn(direction: Int, fromSpread: ImagePage) {
        state.animateSlideIn(direction)
    }
}

// Auto-scroll speed: level 1 (slowest) = 25 dp/s ... level 10 (fastest) = 400 dp/s, interpolated linearly.
private const val MAX_AUTO_SCROLL_LEVEL = 10
private const val AUTO_SCROLL_MIN_DP_PER_SEC = 25f
private const val AUTO_SCROLL_MAX_DP_PER_SEC = 400f
private const val SPEED_REFRESH_FRAMES = 30
