package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import android.graphics.PointF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.core.app.ActivityCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.WebtoonLayoutManager
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Implementation of a [Viewer] to display pages with a [RecyclerView].
 */
class WebtoonViewer(val activity: ReaderActivity, val isContinuous: Boolean = true) : Viewer {

    val downloadManager: MangaDownloadManager by injectLazy()

    private val scope = MainScope()

    /**
     * Recycler view used by this viewer.
     */
    val recycler = WebtoonRecyclerView(activity)

    /**
     * Frame containing the recycler view.
     */
    private val frame = WebtoonFrame(activity)

    /**
     * Distance to scroll when the user taps on one side of the recycler view.
     */
    private val scrollDistance = activity.resources.displayMetrics.heightPixels * 3 / 4

    /**
     * Layout manager of the recycler view.
     */
    private val layoutManager = WebtoonLayoutManager(activity, scrollDistance)

    /**
     * Configuration used by this viewer, like allow taps, or crop image borders.
     */
    val config = WebtoonConfig(scope)

    /**
     * Adapter of the recycler view.
     */
    private val adapter = WebtoonAdapter(this)

    /**
     * Currently active item. It can be a chapter page or a chapter transition.
     */
    private var currentPage: Any? = null

    private val readerPreferences = Injekt.get<ReaderPreferences>()

    private val threshold: Int = readerPreferences.readerHideThreshold().get().threshold

    // Autoscroll driven straight by the view's animation callbacks: one scroll per rendered frame,
    // without going through a coroutine resume each vsync.
    private var autoScrollRunnable: Runnable? = null
    private var autoScrollLastNs = 0L
    private val autoScrollRunning: Boolean get() = autoScrollRunnable != null

    // Whether the user has auto-scroll turned on. A manual drag suspends the running job but keeps
    // this true so auto-scroll resumes when the drag ends; a tap or the toggle clears it.
    private var autoScrollEnabled = false

    init {
        recycler.setItemViewCacheSize(RECYCLER_VIEW_CACHE_SIZE)
        recycler.isVisible = false // Don't let the recycler layout yet
        recycler.layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        recycler.isFocusable = false
        recycler.itemAnimator = null
        recycler.layoutManager = layoutManager
        recycler.adapter = adapter
        recycler.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    when (newState) {
                        // A manual drag only suspends the running job (so the finger scrolls
                        // smoothly); auto-scroll stays "enabled" and resumes when the drag settles,
                        // so swiping to reposition doesn't stop it.
                        RecyclerView.SCROLL_STATE_DRAGGING -> suspendAutoScroll()
                        RecyclerView.SCROLL_STATE_IDLE -> {
                            if (autoScrollEnabled && !autoScrollRunning) {
                                startAutoScroll()
                            }
                        }
                    }
                }

                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    onScrolled()

                    if ((dy > threshold || dy < -threshold) && activity.viewModel.state.value.menuVisible) {
                        activity.hideMenu()
                    }

                    if (dy < 0) {
                        val firstIndex = layoutManager.findFirstVisibleItemPosition()
                        val firstItem = adapter.items.getOrNull(firstIndex)
                        if (firstItem is ChapterTransition.Prev && firstItem.to != null) {
                            activity.requestPreloadChapter(firstItem.to)
                        }
                    }

                    val lastIndex = layoutManager.findLastEndVisibleItemPosition()
                    val lastItem = adapter.items.getOrNull(lastIndex)
                    if (lastItem is ChapterTransition.Next && lastItem.to == null) {
                        activity.showMenu()
                    }
                }
            },
        )
        recycler.tapListener = { event ->
            // Only pause on a tap when the menu is hidden; while the menu is up, a tap is meant to
            // dismiss/use it (e.g. right after pressing play) and shouldn't stop the scroll.
            if (!activity.viewModel.state.value.menuVisible && pauseAutoScroll()) {
                // A tap pauses auto-scroll and reveals the menu so it can be resumed or adjusted.
                activity.showMenu()
            } else {
                val viewPosition = IntArray(2)
                recycler.getLocationOnScreen(viewPosition)
                val viewPositionRelativeToWindow = IntArray(2)
                recycler.getLocationInWindow(viewPositionRelativeToWindow)
                val pos = PointF(
                    (event.rawX - viewPosition[0] + viewPositionRelativeToWindow[0]) / recycler.width,
                    (event.rawY - viewPosition[1] + viewPositionRelativeToWindow[1]) / recycler.originalHeight,
                )
                when (config.navigator.getAction(pos)) {
                    NavigationRegion.MENU -> activity.toggleMenu()
                    NavigationRegion.NEXT, NavigationRegion.RIGHT -> scrollDown()
                    NavigationRegion.PREV, NavigationRegion.LEFT -> scrollUp()
                }
            }
        }
        recycler.longTapListener = f@{ event ->
            if (activity.viewModel.state.value.menuVisible || config.longTapEnabled) {
                val child = recycler.findChildViewUnder(event.x, event.y)
                if (child != null) {
                    val position = recycler.getChildAdapterPosition(child)
                    val item = adapter.items.getOrNull(position)
                    if (item is ReaderPage) {
                        activity.onPageLongTap(item)
                        return@f true
                    }
                }
            }
            false
        }

        config.imagePropertyChangedListener = {
            refreshAdapter()
        }

        config.themeChangedListener = {
            ActivityCompat.recreate(activity)
        }

        config.doubleTapZoomChangedListener = {
            frame.doubleTapZoom = it
        }

        config.zoomPropertyChangedListener = {
            frame.zoomOutDisabled = it
        }

        config.navigationModeChangedListener = {
            val showOnStart = config.navigationOverlayOnStart || config.forceNavigationOverlay
            activity.binding.navigationOverlay.setNavigation(config.navigator, showOnStart)
        }

        frame.layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        frame.addView(recycler)
    }

    private fun checkAllowPreload(page: ReaderPage?): Boolean {
        // Page is transition page - preload allowed
        page ?: return true

        // Initial opening - preload allowed
        currentPage ?: return true

        val nextItem = adapter.items.getOrNull(adapter.items.size - 1)
        val nextChapter = (nextItem as? ChapterTransition.Next)?.to ?: (nextItem as? ReaderPage)?.chapter

        // Allow preload for
        // 1. Going between pages of same chapter
        // 2. Next chapter page
        return when (page.chapter) {
            (currentPage as? ReaderPage)?.chapter -> true
            nextChapter -> true
            else -> false
        }
    }

    /**
     * Returns the view this viewer uses.
     */
    override fun getView(): View {
        return frame
    }

    /**
     * Destroys this viewer. Called when leaving the reader or swapping viewers.
     */
    override fun destroy() {
        super.destroy()
        scope.cancel()
    }

    /**
     * Called from the RecyclerView listener when a [page] is marked as active. It notifies the
     * activity of the change and requests the preload of the next chapter if this is the last page.
     */
    private fun onPageSelected(page: ReaderPage, allowPreload: Boolean) {
        val pages = page.chapter.pages ?: return
        logcat { "onPageSelected: ${page.number}/${pages.size}" }
        activity.onPageSelected(page)

        // Preload next chapter once we're within the last 5 pages of the current chapter
        val inPreloadRange = pages.size - page.number < 5
        if (inPreloadRange && allowPreload && page.chapter == adapter.currentChapter) {
            logcat { "Request preload next chapter because we're at page ${page.number} of ${pages.size}" }
            val nextItem = adapter.items.getOrNull(adapter.items.size - 1)
            val transitionChapter = (nextItem as? ChapterTransition.Next)?.to ?: (nextItem as?ReaderPage)?.chapter
            if (transitionChapter != null) {
                logcat { "Requesting to preload chapter ${transitionChapter.chapter.chapter_number}" }
                activity.requestPreloadChapter(transitionChapter)
            }
        }
    }

    /**
     * Called from the RecyclerView listener when a [transition] is marked as active. It request the
     * preload of the destination chapter of the transition.
     */
    private fun onTransitionSelected(transition: ChapterTransition) {
        logcat { "onTransitionSelected: $transition" }
        val toChapter = transition.to
        if (toChapter != null) {
            logcat { "Request preload destination chapter because we're on the transition" }
            activity.requestPreloadChapter(toChapter)
        }
    }

    /**
     * Tells this viewer to set the given [chapters] as active.
     */
    override fun setChapters(chapters: ViewerChapters) {
        val forceTransition = config.alwaysShowChapterTransition || currentPage is ChapterTransition
        adapter.setChapters(chapters, forceTransition)

        if (recycler.isGone) {
            logcat { "Recycler first layout" }
            val pages = chapters.currChapter.pages ?: return
            moveToPage(pages[min(chapters.currChapter.requestedPage, pages.lastIndex)])
            recycler.isVisible = true
        }
    }

    /**
     * Tells this viewer to move to the given [page].
     */
    override fun moveToPage(page: ReaderPage) {
        val position = adapter.items.indexOf(page)
        if (position != -1) {
            layoutManager.scrollToPositionWithOffset(position, 0)
            if (layoutManager.findLastEndVisibleItemPosition() == -1) {
                onScrolled(pos = position)
            }
        } else {
            logcat { "Page $page not found in adapter" }
        }
    }

    fun onScrolled(pos: Int? = null) {
        val position = pos ?: layoutManager.findLastEndVisibleItemPosition()
        val item = adapter.items.getOrNull(position)
        val allowPreload = checkAllowPreload(item as? ReaderPage)
        if (item != null && currentPage != item) {
            currentPage = item
            when (item) {
                is ReaderPage -> onPageSelected(item, allowPreload)
                is ChapterTransition -> onTransitionSelected(item)
            }
        }
    }

    /**
     * Scrolls up by [scrollDistance].
     */
    private fun scrollUp() {
        if (config.usePageTransitions) {
            recycler.smoothScrollBy(0, -scrollDistance)
        } else {
            recycler.scrollBy(0, -scrollDistance)
        }
    }

    /**
     * Scrolls down by [scrollDistance].
     */
    private fun scrollDown() {
        if (config.usePageTransitions) {
            recycler.smoothScrollBy(0, scrollDistance)
        } else {
            recycler.scrollBy(0, scrollDistance)
        }
    }

    /**
     * Toggles webtoon auto-scroll and returns whether it is now running. The scroll speed follows the
     * [ReaderPreferences.webtoonAutoScrollSpeed] preference, refreshed a few times per second so the
     * slider still responds live without reading SharedPreferences on every frame.
     */
    fun toggleAutoScroll(): Boolean {
        if (autoScrollRunning) stopAutoScroll() else startAutoScroll()
        return autoScrollRunning
    }

    private fun startAutoScroll() {
        autoScrollEnabled = true
        suspendAutoScroll()
        autoScrollLastNs = 0L
        val density = recycler.resources.displayMetrics.density
        var remainder = 0f
        var cachedDpPerSecond = 0f
        var framesUntilSpeedRefresh = 0
        val runnable = object : Runnable {
            override fun run() {
                if (!autoScrollEnabled || autoScrollRunnable !== this) return
                val now = System.nanoTime()
                val deltaMs = if (autoScrollLastNs == 0L) {
                    DEFAULT_FRAME_MS
                } else {
                    ((now - autoScrollLastNs) / 1_000_000f).coerceIn(0f, MAX_FRAME_MS)
                }
                autoScrollLastNs = now
                if (framesUntilSpeedRefresh <= 0) {
                    val level = readerPreferences.webtoonAutoScrollSpeed().get().coerceIn(1, MAX_AUTO_SCROLL_LEVEL)
                    cachedDpPerSecond = AUTO_SCROLL_MIN_DP_PER_SEC +
                        (level - 1) * (AUTO_SCROLL_MAX_DP_PER_SEC - AUTO_SCROLL_MIN_DP_PER_SEC) /
                        (MAX_AUTO_SCROLL_LEVEL - 1)
                    framesUntilSpeedRefresh = SPEED_REFRESH_FRAMES
                }
                framesUntilSpeedRefresh--
                val distance = remainder + cachedDpPerSecond * density * deltaMs / 1000f
                // Round instead of truncating: at slow speeds truncation alternates 0/1 px steps,
                // which reads as micro-stutter instead of a constant drift.
                val dy = distance.roundToInt()
                remainder = distance - dy
                if (dy != 0 && recycler.scrollState != RecyclerView.SCROLL_STATE_SETTLING) {
                    recycler.scrollBy(0, dy)
                }
                recycler.postOnAnimation(this)
            }
        }
        autoScrollRunnable = runnable
        recycler.postOnAnimation(runnable)
    }

    /** Removes the pending frame callback but keeps auto-scroll "enabled" (e.g. during a drag). */
    private fun suspendAutoScroll() {
        autoScrollRunnable?.let { recycler.removeCallbacks(it) }
        autoScrollRunnable = null
    }

    private fun stopAutoScroll() {
        autoScrollEnabled = false
        suspendAutoScroll()
    }

    /**
     * Stops auto-scroll if it's running and reflects it in the reader menu state. Returns true if it
     * was running (so callers can, e.g., reveal the menu on the tap that paused it).
     */
    private fun pauseAutoScroll(): Boolean {
        if (!autoScrollRunning) return false
        stopAutoScroll()
        activity.viewModel.setAutoScrollActive(false)
        return true
    }

    /**
     * Called from the containing activity when a key [event] is received. It should return true
     * if the event was handled, false otherwise.
     */
    override fun handleKeyEvent(event: KeyEvent): Boolean {
        val isUp = event.action == KeyEvent.ACTION_UP

        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (!config.volumeKeysEnabled || activity.viewModel.state.value.menuVisible) {
                    return false
                } else if (isUp) {
                    if (!config.volumeKeysInverted) scrollDown() else scrollUp()
                }
            }
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (!config.volumeKeysEnabled || activity.viewModel.state.value.menuVisible) {
                    return false
                } else if (isUp) {
                    if (!config.volumeKeysInverted) scrollUp() else scrollDown()
                }
            }
            KeyEvent.KEYCODE_MENU -> if (isUp) activity.toggleMenu()

            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_PAGE_UP,
            -> if (isUp) scrollUp()

            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_PAGE_DOWN,
            -> if (isUp) scrollDown()
            else -> return false
        }
        return true
    }

    /**
     * Called from the containing activity when a generic motion [event] is received. It should
     * return true if the event was handled, false otherwise.
     */
    override fun handleGenericMotionEvent(event: MotionEvent): Boolean {
        return false
    }

    /**
     * Notifies adapter of changes around the current page to trigger a relayout in the recycler.
     * Used when an image configuration is changed.
     */
    private fun refreshAdapter() {
        val position = layoutManager.findLastEndVisibleItemPosition()
        adapter.refresh()
        adapter.notifyItemRangeChanged(
            max(0, position - 3),
            min(position + 3, adapter.itemCount - 1),
        )
    }
}

// Double the cache size to reduce rebinds/recycles incurred by the extra layout space on scroll direction changes
private const val RECYCLER_VIEW_CACHE_SIZE = 4

// Auto-scroll speed: level 1 (slowest) = 25 dp/s … level 10 (fastest) = 400 dp/s, interpolated linearly.
private const val MAX_AUTO_SCROLL_LEVEL = 10
private const val AUTO_SCROLL_MIN_DP_PER_SEC = 25f
private const val AUTO_SCROLL_MAX_DP_PER_SEC = 400f
private const val SPEED_REFRESH_FRAMES = 30

private const val DEFAULT_FRAME_MS = 16f
private const val MAX_FRAME_MS = 50f
