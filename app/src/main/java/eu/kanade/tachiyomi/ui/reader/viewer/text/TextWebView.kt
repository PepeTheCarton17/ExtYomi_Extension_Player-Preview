package eu.kanade.tachiyomi.ui.reader.viewer.text

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.view.ActionMode
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.google.android.material.color.MaterialColors
import eu.kanade.tachiyomi.ui.reader.tts.NovelTtsDocument
import org.json.JSONTokener
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.aniyomi.AYMR

/** Typography options for the novel reader, applied as CSS. */
data class NovelStyle(
    val fontFamily: String,
    val lineHeight: Float,
    val marginDp: Int,
    val justify: Boolean,
    /** `@font-face` rule that declares a user-provided font; empty for the built-in families. */
    val fontFaceCss: String = "",
)

/**
 * A [WebView] that renders one section of a text (novel) epub. It applies theme-aware colors and the
 * user's typography ([NovelStyle]), and toggles the reader menu on a single tap while still allowing
 * normal vertical scrolling within the section. Text size is applied live via [setTextScale]; other
 * typography changes are applied with [applyStyle], which re-renders the current section.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class TextWebView(
    context: Context,
    private val onSingleTap: () -> Unit,
) : WebView(context) {

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap()
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                // First movement of a manual drag: suspend auto-scroll so the finger scrolls freely.
                if (!dragging) {
                    dragging = true
                    onUserDragStart?.invoke()
                }
                return false
            }
        },
    )

    /** Notified when the user starts / ends a manual drag, so auto-scroll can suspend and resume. */
    var onUserDragStart: (() -> Unit)? = null
    var onUserDragEnd: (() -> Unit)? = null
    private var dragging = false

    // Default to the theme colors; overridden by the reader-theme colors via [setColors].
    private var backgroundColor = MaterialColors.getColor(
        context,
        com.google.android.material.R.attr.colorSurface,
        Color.BLACK,
    )
    private var textColor = MaterialColors.getColor(
        context,
        com.google.android.material.R.attr.colorOnSurface,
        Color.WHITE,
    )

    /** Applies the reader-theme background/text colors (white/black/gray/automatic/beige) and re-renders. */
    fun setColors(background: Int, text: Int) {
        if (backgroundColor == background && textColor == text) return
        backgroundColor = background
        textColor = text
        setBackgroundColor(background)
        render()
    }

    private var body: String = ""
    private var style: NovelStyle = DEFAULT_STYLE

    /** Invoked once per loaded section when the reader reaches the end of its text. */
    var onReachedBottom: (() -> Unit)? = null
    private var bottomReported = false

    /**
     * Paragraphs of the section as shown on screen (after translation), in the same order as the
     * `data-tts-index` attributes added by [NovelTtsDocument]. Empty while a placeholder is shown.
     */
    var ttsParagraphs: List<String> = emptyList()
        private set

    /** Selection-menu callbacks: "read from here" receives the paragraph index of the anchor. */
    var onTtsReadFromHere: ((Int) -> Unit)? = null
    var onTtsReadSelection: ((String) -> Unit)? = null

    /**
     * True once the section's final text has finished rendering; false while a placeholder is shown or
     * the (recycled) view is being rebound. Lets auto-scroll wait for real content before scrolling or
     * deciding a section is at its end, so it never skips through chapters that are still loading.
     */
    var isContentLoaded: Boolean = false
        private set

    /** Identity of the page currently bound to this view (the adapter reuses views). */
    var boundPageKey: String = ""

    /** Uptime of the last finished real content load; autoscroll waits a moment before advancing. */
    var contentLoadedAtMs: Long = 0L
        private set
    private var finalContent = false

    // Off while a placeholder is showing so it doesn't count as "reached the end" before the real
    // text has loaded; armed once the section's actual text is rendered.
    private var trackReading = false
    private val bottomThresholdPx = (context.resources.displayMetrics.density * 24).toInt()

    init {
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = false
        // JavaScript is enabled only for our own inline highlight helper. Remote scripts are removed
        // from the book HTML by NovelTtsDocument before rendering, and file/content access stays off.
        settings.javaScriptEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        setBackgroundColor(backgroundColor)
        webViewClient = object : WebViewClient() {
            // The reader only ever shows loadDataWithBaseURL content. Block every navigation so a
            // chapter cannot open external pages, custom schemes or new windows.
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                request?.url?.toString() != "about:blank"

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                url != "about:blank"

            override fun onPageFinished(view: WebView?, url: String?) {
                // Real content is on screen only once a non-placeholder load finishes rendering.
                isContentLoaded = finalContent
                if (finalContent) contentLoadedAtMs = android.os.SystemClock.uptimeMillis()
                // A section shorter than the viewport can't be scrolled, so it's fully read on
                // display. Re-check after layout settles (delays let the content height measure so a
                // long chapter isn't briefly seen as non-scrollable and marked read on open).
                postDelayed({ reportBottomIfNotScrollable() }, 600)
                postDelayed({ reportBottomIfNotScrollable() }, 1400)
            }
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (!trackReading || !isShown) return
        val range = computeVerticalScrollRange()
        if (range <= 0) return
        if (t + computeVerticalScrollExtent() >= range - bottomThresholdPx) {
            reportBottom()
        }
    }

    private fun reportBottomIfNotScrollable() {
        if (!trackReading || !isContentLoaded) return
        // A section that isn't on screen (preloaded neighbour, recycled view, background) has a zero
        // scroll range and would otherwise count as "fully read" the moment the chapter opens.
        if (!isShown || width == 0 || height == 0) return
        val range = computeVerticalScrollRange()
        if (range <= 0) return
        if (range <= computeVerticalScrollExtent() + bottomThresholdPx) {
            reportBottom()
        }
    }

    private fun reportBottom() {
        if (bottomReported || !trackReading) return
        bottomReported = true
        onReachedBottom?.invoke()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (dragging) {
                dragging = false
                onUserDragEnd?.invoke()
            }
        }
        return super.onTouchEvent(event)
    }

    /** Sets the reading text size as a percentage (100 = default). Applies live, without re-rendering. */
    fun setTextScale(scale: Int) {
        settings.textZoom = scale
    }

    /**
     * Renders the given section [body] HTML with the given typography. [trackReading] arms the
     * end-of-text detection; pass false for placeholders so they don't count as reaching the end.
     * [isFinalContent] marks this as the section's real text (not a placeholder), which arms
     * [isContentLoaded] once it finishes rendering.
     */
    fun load(body: String, style: NovelStyle, trackReading: Boolean = true, isFinalContent: Boolean = true) {
        if (isFinalContent) {
            // Normalise the final HTML once: assign stable paragraph indexes for TTS/highlighting
            // and strip any scripts before the WebView sees the document.
            val prepared = NovelTtsDocument.prepare(body)
            this.body = prepared.html
            this.ttsParagraphs = prepared.paragraphs
        } else {
            this.body = body
            this.ttsParagraphs = emptyList()
        }
        this.style = style
        this.trackReading = trackReading
        this.finalContent = isFinalContent
        // A placeholder (or rebind) means the real content isn't on screen yet.
        if (!isFinalContent) isContentLoaded = false
        bottomReported = false
        render()
    }

    /** Re-renders the current section with new typography (font, spacing, margins, alignment). */
    fun applyStyle(style: NovelStyle) {
        this.style = style
        render()
    }

    /** Adds the TTS highlight to paragraph [index]; [scroll] centres it in the viewport. */
    fun highlightTtsParagraph(index: Int, scroll: Boolean = true) {
        if (index < 0) return
        evaluateJavascript("window.__extyomiTts && window.__extyomiTts.highlight($index, $scroll)", null)
    }

    fun clearTtsHighlight() {
        evaluateJavascript("window.__extyomiTts && window.__extyomiTts.clear()", null)
    }

    /** Paragraph currently at the top quarter of the viewport, used to start reading from sight. */
    fun viewportTtsParagraph(callback: (Int) -> Unit) {
        evaluateJavascript("(window.__extyomiTts ? window.__extyomiTts.viewportParagraph() : 0)") { value ->
            callback(value?.trim()?.toIntOrNull() ?: 0)
        }
    }

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? {
        return super.startActionMode(wrapSelectionCallback(callback))
    }

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? {
        return super.startActionMode(wrapSelectionCallback(callback), type)
    }

    /**
     * Wraps WebView's selection action mode so the two TTS actions are added without replacing the
     * default items (copy, share, web search...). Callback2 is preserved when the delegate uses it
     * so the floating toolbar keeps its content rect.
     */
    private fun wrapSelectionCallback(delegate: ActionMode.Callback?): ActionMode.Callback {
        val delegate2 = delegate as? ActionMode.Callback2
        return if (delegate2 != null) {
            object : ActionMode.Callback2() {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    if (!delegate2.onCreateActionMode(mode, menu)) return false
                    addTtsActions(menu)
                    return true
                }

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                    val changed = delegate2.onPrepareActionMode(mode, menu)
                    return addTtsActions(menu) || changed
                }

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean =
                    handleTtsAction(item) || delegate2.onActionItemClicked(mode, item)

                override fun onDestroyActionMode(mode: ActionMode) = delegate2.onDestroyActionMode(mode)

                override fun onGetContentRect(mode: ActionMode, view: android.view.View, outRect: Rect) =
                    delegate2.onGetContentRect(mode, view, outRect)
            }
        } else {
            object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    if (delegate?.onCreateActionMode(mode, menu) == false) return false
                    addTtsActions(menu)
                    return true
                }

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                    val changed = delegate?.onPrepareActionMode(mode, menu) == true
                    return addTtsActions(menu) || changed
                }

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean =
                    handleTtsAction(item) || delegate?.onActionItemClicked(mode, item) == true

                override fun onDestroyActionMode(mode: ActionMode) = delegate?.onDestroyActionMode(mode) ?: Unit
            }
        }
    }

    private fun addTtsActions(menu: Menu): Boolean {
        var changed = false
        if (menu.findItem(TTS_READ_FROM_HERE_ID) == null) {
            menu.add(
                Menu.NONE,
                TTS_READ_FROM_HERE_ID,
                TTS_MENU_ORDER,
                context.stringResource(AYMR.strings.novel_tts_read_from_here),
            ).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            changed = true
        }
        if (menu.findItem(TTS_READ_SELECTION_ID) == null) {
            menu.add(
                Menu.NONE,
                TTS_READ_SELECTION_ID,
                TTS_MENU_ORDER + 1,
                context.stringResource(AYMR.strings.novel_tts_read_selection),
            ).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            changed = true
        }
        return changed
    }

    private fun handleTtsAction(item: MenuItem): Boolean = when (item.itemId) {
        TTS_READ_FROM_HERE_ID -> {
            readSelectionAnchorParagraph()
            true
        }
        TTS_READ_SELECTION_ID -> {
            readSelectedText()
            true
        }
        else -> false
    }

    private fun readSelectionAnchorParagraph() {
        evaluateJavascript(SELECTION_ANCHOR_SCRIPT) { value ->
            val index = parseJsString(value).toIntOrNull()?.coerceAtLeast(0)
            if (index != null) onTtsReadFromHere?.invoke(index)
        }
    }

    private fun readSelectedText() {
        evaluateJavascript(SELECTION_TEXT_SCRIPT) { value ->
            onTtsReadSelection?.invoke(parseJsString(value))
        }
    }

    /** `evaluateJavascript` returns a JSON value; strings come quoted and escaped. */
    private fun parseJsString(value: String?): String {
        if (value.isNullOrBlank() || value == "null") return ""
        return runCatching { JSONTokener(value).nextValue() as? String }
            .getOrNull()
            .orEmpty()
    }

    private fun render() {
        val bg = cssColor(backgroundColor)
        val fg = cssColor(textColor)
        val align = if (style.justify) "justify" else "start"
        val document = buildString {
            append("<html><head>")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<style>")
            // The @font-face rule has to come before the rule that uses the family. It carries the
            // font bytes as base64 because the WebView runs with file access disabled.
            if (style.fontFaceCss.isNotBlank()) append(style.fontFaceCss)
            append("html,body{margin:0;padding:16px ").append(style.marginDp).append("px;")
            append("background:").append(bg).append(';')
            append("color:").append(fg).append(';')
            append("font-size:19px;")
            append("line-height:").append(style.lineHeight).append(';')
            append("font-family:").append(style.fontFamily).append(';')
            append("text-align:").append(align).append(';')
            append("word-wrap:break-word;overflow-wrap:break-word;}")
            append("img{max-width:100%;height:auto;}")
            append("a{color:").append(fg).append(";}")
            // Fixed translucent amber: CSS inside the WebView can't reference Compose/Material theme
            // colors, so a low-alpha fill is used to stay readable over light, dark and sepia themes.
            append(".extyomi-tts-active{background-color:rgba(255,193,7,0.35);border-radius:3px;}")
            append("</style></head><body>")
            append(body)
            append(TTS_SCRIPT)
            append("</body></html>")
        }
        loadDataWithBaseURL(null, document, "text/html", "utf-8", null)
    }

    private fun cssColor(color: Int): String = "#%06X".format(0xFFFFFF and color)

    companion object {
        val DEFAULT_STYLE = NovelStyle(fontFamily = "serif", lineHeight = 1.7f, marginDp = 20, justify = false)

        private const val TTS_READ_FROM_HERE_ID = 0x00E77001
        private const val TTS_READ_SELECTION_ID = 0x00E77002
        private const val TTS_MENU_ORDER = 100

        private const val SELECTION_ANCHOR_SCRIPT =
            "(window.__extyomiTts ? window.__extyomiTts.selectionParagraph() : 0)"

        private const val SELECTION_TEXT_SCRIPT =
            "(window.__extyomiTts ? window.__extyomiTts.selectionText() : (window.getSelection ? window.getSelection().toString() : ''))"

        private val TTS_SCRIPT = """
            <script>
            (function(){
              var lastSelection='';
              var lastParagraph=-1;
              function captureSelection(){
                var selection=window.getSelection();
                if(!selection)return;
                var text=selection.toString();
                if(text)lastSelection=text;
                var node=selection.anchorNode||selection.focusNode;
                var element=node?(node.nodeType===1?node:node.parentElement):null;
                while(element&&!element.hasAttribute('data-tts-index'))element=element.parentElement;
                if(element){
                  var value=parseInt(element.getAttribute('data-tts-index'),10);
                  if(!isNaN(value))lastParagraph=value;
                }
              }
              document.addEventListener('selectionchange',captureSelection);
              function clear(){
                var nodes=document.querySelectorAll('.extyomi-tts-active');
                for(var i=0;i<nodes.length;i++){nodes[i].classList.remove('extyomi-tts-active');}
              }
              window.__extyomiTts={
                selectionText:function(){
                  captureSelection();
                  var text=window.getSelection?window.getSelection().toString():'';
                  return text||lastSelection;
                },
                selectionParagraph:function(){
                  captureSelection();
                  return lastParagraph;
                },
                highlight:function(index,scroll){
                  clear();
                  var node=document.querySelector('[data-tts-index="'+index+'"]');
                  if(!node)return;
                  node.classList.add('extyomi-tts-active');
                  if(scroll){try{node.scrollIntoView({block:'center',behavior:'smooth'});}catch(e){node.scrollIntoView();}}
                },
                clear:clear,
                viewportParagraph:function(){
                  var nodes=document.querySelectorAll('[data-tts-index]');
                  if(!nodes.length)return 0;
                  var target=window.innerHeight*0.25,best=0,distance=Infinity;
                  for(var i=0;i<nodes.length;i++){
                    var rect=nodes[i].getBoundingClientRect();
                    if(rect.top<=target&&rect.bottom>=target){
                      var current=parseInt(nodes[i].getAttribute('data-tts-index'),10);
                      return isNaN(current)?0:current;
                    }
                    var d=Math.abs(rect.top-target);
                    if(d<distance){distance=d;best=i;}
                  }
                  var value=parseInt(nodes[best].getAttribute('data-tts-index'),10);
                  return isNaN(value)?0:value;
                }
              };
            })();
            </script>
        """.trimIndent()
    }
}
