package eu.kanade.tachiyomi.ui.reader.tts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelTtsDocumentTest {

    @Test
    fun `assigns contiguous indices to readable blocks and drops empty ones`() {
        val document = NovelTtsDocument.prepare(
            "<p>First paragraph.</p><p> </p><blockquote><p>Second paragraph.</p></blockquote>",
        )

        assertEquals(listOf("First paragraph.", "Second paragraph."), document.paragraphs)
        assertTrue(document.html.contains("data-tts-index=\"0\""))
        assertTrue(document.html.contains("data-tts-index=\"1\""))
    }

    @Test
    fun `removes scripts before the chapter reaches the webview`() {
        val document = NovelTtsDocument.prepare("<p>Safe.</p><script>alert(1)</script>")

        assertFalse(document.html.contains("<script"))
        assertFalse(document.html.contains("alert(1)"))
    }

    @Test
    fun `splits plain text lines separated by br into paragraphs`() {
        val document = NovelTtsDocument.prepare("Line one<br>Line two<br><br>Line three")

        assertEquals(listOf("Line one", "Line two", "Line three"), document.paragraphs)
    }

    @Test
    fun `blank html produces no paragraphs`() {
        val document = NovelTtsDocument.prepare("   ")

        assertTrue(document.paragraphs.isEmpty())
        assertEquals("", document.html)
    }

    @Test
    fun `strips executable elements, handlers and script urls`() {
        val document = NovelTtsDocument.prepare(
            """
            <p onclick="alert(1)">Text <a href="javascript:alert(1)">link</a></p>
            <iframe src="https://example.com"></iframe>
            <object data="x"></object><embed src="x">
            <form action="https://example.com"><input onfocus="alert(1)"></form>
            <base href="https://example.com"><meta http-equiv="refresh" content="0">
            <link rel="stylesheet" href="x"><div srcdoc="x">safe</div>
            <img src="data:image/png;base64,AAAA" onerror="alert(1)">
            <img src="javascript:alert(1)">
            """.trimIndent(),
        )

        val html = document.html
        assertFalse(html.contains("<iframe", ignoreCase = true))
        assertFalse(html.contains("<object", ignoreCase = true))
        assertFalse(html.contains("<embed", ignoreCase = true))
        assertFalse(html.contains("<form", ignoreCase = true))
        assertFalse(html.contains("<base", ignoreCase = true))
        assertFalse(html.contains("<meta", ignoreCase = true))
        assertFalse(html.contains("<link", ignoreCase = true))
        assertFalse(html.contains("onclick", ignoreCase = true))
        assertFalse(html.contains("onfocus", ignoreCase = true))
        assertFalse(html.contains("onerror", ignoreCase = true))
        assertFalse(html.contains("srcdoc", ignoreCase = true))
        assertFalse(html.contains("javascript:", ignoreCase = true))
        assertTrue(html.contains("src=\"data:image/png;base64,AAAA\""))
        assertEquals(listOf("Text link", "safe"), document.paragraphs)
    }
}
