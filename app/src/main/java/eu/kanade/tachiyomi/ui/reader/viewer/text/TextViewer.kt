package eu.kanade.tachiyomi.ui.reader.viewer.text

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.loader.TextPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.translation.NovelTranslationRuntime
import eu.kanade.tachiyomi.ui.reader.viewer.AutoScrollFrameClock
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.util.system.isNightMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.aniyomi.AYMR
import uy.kohesive.injekt.injectLazy
import kotlin.math.roundToInt

/**
 * A [Viewer] that renders a text (novel) epub. Each spine section is one full-screen page shown in a
 * [TextWebView]; a horizontally-snapping [RecyclerView] turns pages while each WebView scrolls
 * vertically to read within a section, and a single tap toggles the reader menu. Because sections
 * map one-to-one onto [ReaderPage]s, reading progress is tracked by the existing page machinery.
 */
class TextViewer(private val activity: ReaderActivity) : Viewer {

    private val readerPreferences: ReaderPreferences by injectLazy()

    private val fontStore = NovelFontStore(activity.applicationContext)

    private val scope = MainScope()

    private val adapter = TextViewerAdapter(readerPreferences.novelTextScale().get(), currentStyle())

    private val layoutManager = LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false)

    private val snapHelper = PagerSnapHelper()

    private val recyclerView = HorizontalReaderRecyclerView(activity).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        layoutManager = this@TextViewer.layoutManager
        adapter = this@TextViewer.adapter
        setHasFixedSize(true)
    }

    private var pages: List<ReaderPage> = emptyList()

    // The chapter after the current one, if any. Drives auto-scroll's carry-over into the next chapter
    // and the preload as the reader reaches the last section. Chapter navigation by swiping is left to
    // the reader's own prev/next buttons.
    private var nextChapter: ReaderChapter? = null

    /** Non-null while auto-scroll is running. */
    private var autoScrollJob: Job? = null

    // Guards the section/chapter advance: without it, auto-scroll would call smoothScrollToPosition
    // (or move to the next chapter) on every frame while the current section sits at the bottom,
    // skipping several sections or chapters in a row.
    private var isAdvancing = false

    private val autoScrollClock = AutoScrollFrameClock()

    // Whether the user turned auto-scroll on. A manual drag suspends the running job but keeps this
    // true so it resumes when the drag settles; a tap (menu hidden) or the toggle clears it.
    private var autoScrollEnabled = false

    init {
        snapHelper.attachToRecyclerView(recyclerView)
        recyclerView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        reportCurrentPage()
                    }
                }
            },
        )
        // Text size applies live (WebView textZoom), without re-rendering.
        readerPreferences.novelTextScale().changes()
            .onEach { scale ->
                adapter.textScale = scale
                recyclerView.children.filterIsInstance<TextWebView>().forEach { it.setTextScale(scale) }
            }
            .launchIn(scope)
        // Other typography changes re-render the visible sections with the new style.
        combine(
            readerPreferences.novelFontId().changes(),
            readerPreferences.novelFontFamily().changes(),
            readerPreferences.novelLineHeight().changes(),
            readerPreferences.novelMargin().changes(),
            readerPreferences.novelJustify().changes(),
        ) { _, _, _, _, _ -> currentStyle() }
            .onEach { style ->
                adapter.style = style
                recyclerView.children.filterIsInstance<TextWebView>().forEach { it.applyStyle(style) }
            }
            .launchIn(scope)
        // Background/text colors: the reader theme, unless the reader picked its own colors.
        combine(
            readerPreferences.novelBackgroundColor().changes(),
            readerPreferences.novelTextColor().changes(),
            readerPreferences.readerTheme().changes(),
        ) { _, _, _ -> readerColors() }
            .onEach { (background, text) ->
                recyclerView.children.filterIsInstance<TextWebView>().forEach {
                    it.setColors(background, text)
                }
            }
            .launchIn(scope)
    }

    override fun getView(): View = recyclerView

    override fun destroy() {
        super.destroy()
        scope.cancel()
    }

    /**
     * Novels are always rendered by this viewer, so the manga reading mode has to be applied here:
     * right-to-left reverses the horizontal page order (page 1 starts at the right).
     */
    private fun applyReadingDirection() {
        val rtl = ReadingMode.fromPreference(activity.viewModel.getMangaReadingMode()) ==
            ReadingMode.RIGHT_TO_LEFT
        if (layoutManager.reverseLayout != rtl) {
            layoutManager.reverseLayout = rtl
            adapter.notifyDataSetChanged()
        }
    }

    override fun setChapters(chapters: ViewerChapters) {
        applyReadingDirection()
        val newPages = chapters.currChapter.pages.orEmpty()
        pages = newPages
        nextChapter = chapters.nextChapter
        adapter.setPages(newPages)
        if (newPages.isEmpty()) return
        val target = chapters.currChapter.requestedPage.coerceIn(0, newPages.lastIndex)
        layoutManager.scrollToPosition(target)
        activity.onPageSelected(newPages[target])
    }

    override fun moveToPage(page: ReaderPage) {
        val index = pages.indexOf(page)
        if (index >= 0) {
            recyclerView.smoothScrollToPosition(index)
        }
    }

    /** Re-renders the visible pages, e.g. after turning the inline translation on or off. */
    fun reloadTranslation() {
        adapter.notifyDataSetChanged()
    }

    override fun handleKeyEvent(event: KeyEvent): Boolean {
        val isUp = event.action == KeyEvent.ACTION_UP
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN -> if (isUp) moveBy(1)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP -> if (isUp) moveBy(-1)
            KeyEvent.KEYCODE_MENU -> if (isUp) activity.toggleMenu()
            else -> return false
        }
        return true
    }

    override fun handleGenericMotionEvent(event: MotionEvent): Boolean = false

    private fun moveBy(delta: Int) {
        val next = layoutManager.findFirstVisibleItemPosition() + delta
        if (next in 0 until adapter.itemCount) {
            recyclerView.smoothScrollToPosition(next)
        }
    }

    /**
     * Toggles auto-scroll and returns whether it is now running. Scrolls the current section's text
     * vertically at the configured speed; when it reaches the bottom it advances to the next section,
     * carries on into the next chapter, and stops once the last chapter is fully scrolled.
     */
    fun toggleAutoScroll(): Boolean {
        if (autoScrollEnabled) stopAutoScroll() else startAutoScroll()
        return autoScrollEnabled
    }

    private fun startAutoScroll() {
        autoScrollEnabled = true
        launchAutoScroll()
    }

    private fun launchAutoScroll() {
        autoScrollJob?.cancel()
        autoScrollClock.reset()
        val density = recyclerView.resources.displayMetrics.density
        autoScrollJob = scope.launch {
            var remainder = 0f
            var cachedDpPerSecond = 0f
            var framesUntilSpeedRefresh = 0
            while (isActive) {
                val deltaMs = autoScrollClock.awaitFrameDeltaMs()
                if (framesUntilSpeedRefresh <= 0) {
                    val level = readerPreferences.webtoonAutoScrollSpeed().get()
                        .coerceIn(1, MAX_AUTO_SCROLL_LEVEL)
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
                if (dy != 0 && !isAdvancing) {
                    // Only act on a section whose real text has rendered; otherwise wait so a
                    // still-loading page isn't mistaken for a fully-read one (which would skip chapters).
                    val webView = snapHelper.findSnapView(layoutManager) as? TextWebView
                    val position = webView?.let(layoutManager::getPosition) ?: -1
                    val page = pages.getOrNull(position)
                    val settled = webView != null &&
                        SystemClock.uptimeMillis() - webView.contentLoadedAtMs >= CONTENT_DWELL_MS
                    if (webView != null &&
                        webView.isContentLoaded &&
                        page != null &&
                        webView.boundPageKey == pageIdentity(page)
                    ) {
                        if (webView.canScrollVertically(1)) {
                            webView.scrollBy(0, dy)
                        } else if (settled) {
                            advanceAfterSection(position)
                        }
                    }
                }
            }
        }
    }

    /** Auto-scroll reached the bottom of the section at [position]: move on, or stop at the very end. */
    private suspend fun advanceAfterSection(position: Int) {
        if (isAdvancing) return
        isAdvancing = true
        try {
            when {
                // More sections remain in this chapter: turn to the next one.
                position < pages.lastIndex -> {
                    recyclerView.smoothScrollToPosition(position + 1)
                    // Let the horizontal snap settle before scrolling the next section.
                    delay(SECTION_ADVANCE_DELAY_MS)
                }
                // Last section, but there's a next chapter: load it and keep auto-scrolling into it.
                nextChapter != null -> {
                    if (advanceToNextChapterAndWait()) {
                        // Give the new chapter a beat to lay out before trusting its bottom check.
                        delay(CHAPTER_SETTLE_DELAY_MS)
                    } else {
                        stopAutoScroll()
                        activity.viewModel.setAutoScrollActive(false)
                    }
                }
                // End of the last chapter: stop.
                else -> {
                    stopAutoScroll()
                    activity.viewModel.setAutoScrollActive(false)
                }
            }
        } finally {
            isAdvancing = false
        }
    }

    /**
     * Loads the next chapter and waits until [setChapters] has swapped it in, so auto-scroll can carry
     * straight on into it (the loop then waits for the new section to render before scrolling). Returns
     * false if there is no next chapter or it didn't load in time.
     */
    private suspend fun advanceToNextChapterAndWait(): Boolean {
        val target = nextChapter ?: return false
        activity.moveToNextChapterFromTextViewer()
        // The target's pages carry its ReaderChapter, so once they're on screen the swap is done.
        return withTimeoutOrNull(CHAPTER_LOAD_TIMEOUT_MS) {
            while (pages.firstOrNull()?.chapter !== target) {
                delay(CHAPTER_LOAD_POLL_MS)
            }
            true
        } ?: false
    }

    private fun stopAutoScroll() {
        autoScrollEnabled = false
        autoScrollJob?.cancel()
        autoScrollJob = null
    }

    /** A manual drag suspends the running scroll (kept enabled); it resumes when the drag settles. */
    private fun suspendAutoScroll() {
        autoScrollJob?.cancel()
    }

    private fun resumeAutoScroll() {
        if (autoScrollEnabled && autoScrollJob?.isActive != true) launchAutoScroll()
    }

    /**
     * Handles a tap on a section, mirroring the webtoon reader: while the menu is up a tap only
     * dismisses/uses it (e.g. right after pressing play) and doesn't stop the scroll; with the menu
     * hidden while scrolling, a tap pauses auto-scroll and reveals the menu; otherwise it toggles it.
     */
    private fun handleTap() {
        if (!activity.viewModel.state.value.menuVisible && autoScrollEnabled) {
            stopAutoScroll()
            activity.viewModel.setAutoScrollActive(false)
            activity.showMenu()
        } else {
            activity.toggleMenu()
        }
    }

    private fun reportCurrentPage() {
        val snapView = snapHelper.findSnapView(layoutManager) ?: return
        val position = layoutManager.getPosition(snapView)
        pages.getOrNull(position)?.let(activity::onPageSelected)
        // Preload the next chapter once the last section is reached so the switch feels instant.
        if (position == pages.lastIndex) {
            nextChapter?.let(activity::requestPreloadChapter)
        }
    }

    /**
     * Reports that the reader reached the end of a section's text. Guarded to the section actually
     * on screen because the RecyclerView may lay out neighbouring sections off-screen.
     */
    private fun onPageReachedEnd(page: ReaderPage) {
        val snapView = snapHelper.findSnapView(layoutManager) ?: return
        if (pages.getOrNull(layoutManager.getPosition(snapView)) == page) {
            activity.onTextPageReachedEnd(page)
        }
    }

    /**
     * Typography for the visible sections. The font chosen in the settings wins; when none is set
     * (or the font was deleted) the legacy family index applies, so old preferences keep working.
     */
    private fun currentStyle(): NovelStyle {
        val font = fontStore.resolve(readerPreferences.novelFontId().get()) ?: legacyFont()
        return NovelStyle(
            fontFamily = font.cssFamily,
            lineHeight = readerPreferences.novelLineHeight().get() / 100f,
            marginDp = readerPreferences.novelMargin().get(),
            justify = readerPreferences.novelJustify().get(),
            fontFaceCss = fontStore.fontFaceRule(font),
        )
    }

    /** The family index used before the font manager existed: 0 = serif, 1 = sans, 2 = mono. */
    private fun legacyFont(): NovelFont = when (readerPreferences.novelFontFamily().get()) {
        1 -> NovelFontStore.SANS
        2 -> NovelFontStore.MONO
        else -> NovelFontStore.SERIF
    }

    /** Background + text colors: the reader's own colors when set, otherwise the reader theme. */
    private fun readerColors(): Pair<Int, Int> {
        val (themeBackground, themeText) = novelThemeColors(
            theme = readerPreferences.readerTheme().get(),
            isNightMode = activity.isNightMode(),
        )
        val background = readerPreferences.novelBackgroundColor().get()
        val text = readerPreferences.novelTextColor().get()
        return (if (background != 0L) background.toInt() else themeBackground) to
            (if (text != 0L) text.toInt() else themeText)
    }

    private inner class TextViewerAdapter(
        var textScale: Int,
        var style: NovelStyle,
    ) : RecyclerView.Adapter<TextPageHolder>() {

        private var pages: List<ReaderPage> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun setPages(pages: List<ReaderPage>) {
            this.pages = pages
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TextPageHolder {
            val webView = TextWebView(activity, this@TextViewer::handleTap).apply {
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.MATCH_PARENT,
                )
                // Manual drag suspends auto-scroll; it resumes when the finger lifts.
                onUserDragStart = { suspendAutoScroll() }
                onUserDragEnd = { resumeAutoScroll() }
            }
            return TextPageHolder(webView)
        }

        override fun onBindViewHolder(holder: TextPageHolder, position: Int) {
            val (bgColor, textColor) = readerColors()
            holder.bind(
                page = pages[position],
                textScale = textScale,
                style = style,
                bgColor = bgColor,
                textColor = textColor,
                scope = scope,
                translatingLabel = activity.stringResource(AYMR.strings.novel_translate_working),
                onReachedEnd = ::onPageReachedEnd,
            )
        }

        override fun onViewRecycled(holder: TextPageHolder) {
            holder.cancel()
        }
    }
}

private class TextPageHolder(
    private val webView: TextWebView,
) : RecyclerView.ViewHolder(webView) {

    private var job: Job? = null

    fun bind(
        page: ReaderPage,
        textScale: Int,
        style: NovelStyle,
        bgColor: Int,
        textColor: Int,
        scope: CoroutineScope,
        translatingLabel: String,
        onReachedEnd: (ReaderPage) -> Unit,
    ) {
        job?.cancel()
        webView.boundPageKey = pageIdentity(page)
        webView.setTextScale(textScale)
        webView.setColors(bgColor, textColor)
        webView.onReachedBottom = { onReachedEnd(page) }
        val loader = page.chapter.pageLoader as? TextPageLoader
        if (loader == null) {
            webView.load("", style, trackReading = false)
            return
        }
        // Show a placeholder (not tracked, not final), then load the (possibly network-fetched) text
        // and only then arm end-of-text tracking — and only when there's actual text, so a failed or
        // empty fetch isn't counted as read.
        webView.load("<p style=\"opacity:0.5\">…</p>", style, trackReading = false, isFinalContent = false)
        job = scope.launch {
            val html = try {
                withIOContext { loader.getPageText(page) }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "TextViewer: failed to load page text" }
                ""
            }
            val hasText = html.isNotBlank()
            // Translation runs inside the page (not over the reader), so the title and the exit
            // button stay usable. While it runs, the page shows a small inline note.
            val shown = if (hasText && NovelTranslationRuntime.enabled) {
                webView.load(
                    "<p style=\"opacity:0.5\">$translatingLabel</p>",
                    style,
                    trackReading = false,
                    isFinalContent = false,
                )
                val chapterKey = page.chapter.chapter.id?.toString() ?: page.chapter.chapter.url
                runCatching {
                    NovelTranslationRuntime.controller.translatePage(
                        chapterKey = chapterKey,
                        pageIndex = page.index,
                        html = html,
                        target = NovelTranslationRuntime.language,
                    )
                }.getOrNull() ?: html
            } else {
                html
            }
            webView.load(
                shown.ifBlank { "<p style=\"opacity:0.5\">(empty)</p>" },
                style,
                trackReading = shown.isNotBlank(),
            )
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}

// Auto-scroll tuning (mirrors the webtoon viewer so the same speed slider drives both).
private const val MAX_AUTO_SCROLL_LEVEL = 10
private const val AUTO_SCROLL_MIN_DP_PER_SEC = 25f
private const val AUTO_SCROLL_MAX_DP_PER_SEC = 400f
private const val SPEED_REFRESH_FRAMES = 30
private const val SECTION_ADVANCE_DELAY_MS = 400L
private const val CHAPTER_SETTLE_DELAY_MS = 300L

// Autoscroll waits this long after a section's real text loads before treating its bottom as the
// page end. Without it a recycled view still showing the previous page advanced several chapters.
private const val CONTENT_DWELL_MS = 700L

// How long auto-scroll waits for the next chapter to load before giving up, and how often it polls.
private const val CHAPTER_LOAD_TIMEOUT_MS = 15_000L
private const val CHAPTER_LOAD_POLL_MS = 50L

// Reader-theme colors for the novel viewer (gray matches ReaderActivity; beige is a warm sepia).
private val READER_GRAY_BG = Color.rgb(0x20, 0x21, 0x25)
private val READER_BEIGE_BG = Color.rgb(0xF5, 0xEC, 0xD9)
private val READER_BEIGE_TEXT = Color.rgb(0x5B, 0x46, 0x36)
private val READER_TEXT_DARK = Color.rgb(0x1A, 0x1A, 0x1A)
private val READER_TEXT_LIGHT = Color.rgb(0xE0, 0xE0, 0xE0)

/**
 * Background + text colors of a reader theme (white/black/gray/automatic/beige), shared with the
 * reader settings so the color picker can show the theme colors as shortcuts.
 */
internal fun novelThemeColors(theme: Int, isNightMode: Boolean): Pair<Int, Int> = when (theme) {
    0 -> Color.WHITE to READER_TEXT_DARK
    2 -> READER_GRAY_BG to READER_TEXT_LIGHT
    3 -> if (isNightMode) READER_GRAY_BG to READER_TEXT_LIGHT else Color.WHITE to READER_TEXT_DARK
    4 -> READER_BEIGE_BG to READER_BEIGE_TEXT
    else -> Color.BLACK to READER_TEXT_LIGHT
}

private fun pageIdentity(page: ReaderPage): String = "${page.chapter.chapter.url}#${page.index}"
