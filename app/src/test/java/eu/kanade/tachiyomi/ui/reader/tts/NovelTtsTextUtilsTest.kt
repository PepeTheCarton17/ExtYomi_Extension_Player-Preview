package eu.kanade.tachiyomi.ui.reader.tts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelTtsTextUtilsTest {

    @Test
    fun `short text is one chunk`() {
        assertEquals(listOf("Hello."), NovelTtsTextUtils.splitTextForTts("Hello.", 100))
    }

    @Test
    fun `long text is split under the limit without dropping words`() {
        val text = "This is a sentence. This is another sentence. And a third one with more words."

        val chunks = NovelTtsTextUtils.splitTextForTts(text, 30)

        assertTrue(chunks.all { it.length <= 30 })
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test
    fun `blank text produces no chunks`() {
        assertTrue(NovelTtsTextUtils.splitTextForTts("  \n ", 100).isEmpty())
    }

    @Test
    fun `cjk sentence punctuation is a valid break point`() {
        val text = "这是一个很长的句子。它应该在这里断开。"

        val chunks = NovelTtsTextUtils.splitTextForTts(text, 10)

        assertTrue(chunks.all { it.length <= 10 })
        assertEquals(text, chunks.joinToString(""))
    }
}
