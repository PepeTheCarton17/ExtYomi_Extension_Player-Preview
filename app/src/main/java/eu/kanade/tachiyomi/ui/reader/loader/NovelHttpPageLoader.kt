package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.source.MangaSource
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException

/**
 * Loader for online novel chapters. The [source] is a manga source that also implements the
 * `NovelSource` contract (tsundoku / NovelSourcery APK extensions and the built-in JavaScript
 * plugin sources): it returns a normal page list, and each page's text is fetched on demand via
 * `fetchPageText`. Rendered by the text viewer.
 *
 * It takes [MangaSource] rather than `HttpSource` so JavaScript plugin sources, which are not
 * backed by an HTTP source class, use the same reader path.
 *
 * Detection + the text fetch go through [NovelSourceCompat] because third-party extensions bundle
 * their own `NovelSource` class (different class loader), so a direct cast/`is` would fail.
 */
internal class NovelHttpPageLoader(
    private val chapter: ReaderChapter,
    private val source: MangaSource,
) : PageLoader(), TextPageLoader {

    override var isLocal: Boolean = false

    override suspend fun getPages(): List<ReaderPage> {
        // Some novel sources expose a real page list (paginated chapters). Honour it so the reader
        // shows the correct page count and can move page by page; the text of each page is still
        // fetched through fetchPageText.
        //
        // The tsundoku / NovelSourcery contract instead short-circuits getPageList to a single stub
        // page (or may fail outright when the chapter redirects), so fall back to one page whose url
        // is the chapter when the source doesn't provide a usable list.
        val sourcePages = try {
            source.getPageList(chapter.chapter)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (!sourcePages.isNullOrEmpty()) {
            return sourcePages.mapIndexed { index, page ->
                ReaderPage(index, page.url, page.imageUrl).apply {
                    status = Page.State.READY
                }
            }
        }
        return listOf(
            ReaderPage(0, chapter.chapter.url).apply {
                status = Page.State.READY
            },
        )
    }

    override suspend fun getPageText(page: ReaderPage): String {
        // ReaderPage is-a Page, so it can be passed straight to the source.
        return NovelSourceCompat.fetchPageText(source, page)
    }

    override suspend fun loadPage(page: ReaderPage) {
        check(!isRecycled)
    }
}
