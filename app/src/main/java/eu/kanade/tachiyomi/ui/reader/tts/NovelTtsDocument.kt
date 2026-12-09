package eu.kanade.tachiyomi.ui.reader.tts

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale

/**
 * Normalised HTML for the novel WebView plus the list of paragraphs the TTS queue reads.
 *
 * Every readable block (`p`, `li`, `blockquote`, `h1`-`h6`) gets a contiguous `data-tts-index`
 * attribute so the JavaScript highlight can find the exact element that is being spoken. Documents
 * without any of those blocks (plain text or `<br>` separated lines) are split into paragraphs.
 * Executable elements, event-handler attributes and script URLs are removed before rendering, so
 * the WebView's JavaScript can never run content from the book.
 */
internal data class NovelTtsDocument(
    val html: String,
    val paragraphs: List<String>,
) {
    companion object {
        private const val INDEX_ATTRIBUTE = "data-tts-index"
        private const val BLOCK_SELECTOR = "p, div, li, blockquote, h1, h2, h3, h4, h5, h6"

        /**
         * Elements that must never reach the WebView. Scripts could read the reader's data, and
         * iframes/objects/embeds/forms give content a way to load or submit remote resources.
         */
        private const val BLOCKED_TAGS = "script, iframe, object, embed, base, meta, link, form"

        private val URL_ATTRIBUTES = setOf("href", "src", "action", "formaction", "xlink:href")

        fun prepare(html: String): NovelTtsDocument {
            if (html.isBlank()) return NovelTtsDocument("", emptyList())
            val document = Jsoup.parseBodyFragment(html)
            sanitize(document)
            val container = document.body()

            var blocks = leafBlocks(container)
            if (blocks.isEmpty()) blocks = splitIntoParagraphs(container)

            var index = 0
            blocks.forEach { block ->
                if (block.text().isBlank()) return@forEach
                block.attr(INDEX_ATTRIBUTE, index.toString())
                index++
            }

            val paragraphs = container.select("[$INDEX_ATTRIBUTE]")
                .map { it.text().trim() }
                .filter(String::isNotEmpty)
            return NovelTtsDocument(html = container.html(), paragraphs = paragraphs)
        }

        /**
         * The WebView has JavaScript enabled for the highlight helper, so chapter HTML is untrusted
         * input even when it was translated on device. Drop executable elements and attributes and
         * neutralise script URLs; `data:` is only kept for images.
         */
        private fun sanitize(document: Document) {
            document.select(BLOCKED_TAGS).remove()
            document.getAllElements().forEach { element ->
                val unsafeAttributes = element.attributes()
                    .mapNotNull { attribute ->
                        val name = attribute.key
                        when {
                            name.startsWith("on", ignoreCase = true) -> name
                            name.equals("srcdoc", ignoreCase = true) -> name
                            name.lowercase(Locale.ROOT) in URL_ATTRIBUTES &&
                                isUnsafeUrl(element, name) -> name
                            else -> null
                        }
                    }
                unsafeAttributes.forEach { element.removeAttr(it) }
            }
        }

        private fun isUnsafeUrl(element: Element, attribute: String): Boolean {
            val cleaned = element.attr(attribute)
                .filterNot { it.isWhitespace() || it.code < 0x20 }
                .lowercase(Locale.ROOT)
            if (cleaned.startsWith("javascript:") || cleaned.startsWith("vbscript:")) return true
            val dataImage = cleaned.startsWith("data:") &&
                element.normalName() == "img" &&
                attribute.equals("src", ignoreCase = true)
            return cleaned.startsWith("data:") && !dataImage
        }

        /** Blocks that don't contain another block, so nested `blockquote > p` text is read once. */
        private fun leafBlocks(container: Element): List<Element> =
            container.select(BLOCK_SELECTOR).filter { block ->
                // `select` includes the element itself, so compare by identity when looking for
                // nested blocks. Without this every block looked non-leaf and the whole chapter
                // collapsed into one paragraph.
                block.select(BLOCK_SELECTOR).none { it !== block }
            }

        /**
         * Fallback for documents without block elements: treats `<br>` (and the end of the body) as
         * paragraph separators, wrapping each line in a `<p>` that can carry the TTS index.
         */
        private fun splitIntoParagraphs(container: Element): List<Element> {
            val groups = mutableListOf<Element>()
            var current = Element("p")
            container.childNodes().toList().forEach { node ->
                if (node is Element && node.normalName() == "br") {
                    node.remove()
                    groups.add(current)
                    current = Element("p")
                } else {
                    current.appendChild(node)
                }
            }
            groups.add(current)
            container.empty()
            val usable = groups.filter { it.text().isNotBlank() }
            usable.forEach(container::appendChild)
            return usable
        }
    }
}
