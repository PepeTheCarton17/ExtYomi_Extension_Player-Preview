package eu.kanade.tachiyomi.ui.reader.tts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelTtsQueueTest {

    @Test
    fun `expands paragraphs into engine sized chunks and keeps the paragraph index`() {
        val queue = NovelTtsQueue()

        queue.update("chapter", listOf("short", "a longer paragraph"), maxLength = 12)

        assertEquals(listOf(0, 1, 1), queue.chunks.map { it.paragraphIndex })
        assertEquals("short", queue.current?.text)
    }

    @Test
    fun `advance walks chunks and stops past the end`() {
        val queue = NovelTtsQueue()
        queue.update("chapter", listOf("one", "two"), maxLength = 100)

        queue.advance()
        assertEquals(1, queue.paragraphIndex)
        queue.advance()
        assertNull(queue.current)

        queue.restartIfCompleted()
        assertEquals(0, queue.paragraphIndex)
    }

    @Test
    fun `seek jumps to the requested paragraph and returns it`() {
        val queue = NovelTtsQueue()
        queue.update("chapter", listOf("one", "two", "three"), maxLength = 100)

        assertEquals(1, queue.seekParagraph(1))
        assertEquals(1, queue.paragraphIndex)
        assertEquals(0, queue.seekParagraph(-5))
    }

    @Test
    fun `starting at a paragraph selects its first chunk`() {
        val queue = NovelTtsQueue()
        queue.update("chapter", listOf("one", "two", "three"), maxLength = 100, startParagraph = 2)

        assertTrue(queue.update("chapter", listOf("one", "two", "three"), 100, startParagraph = 1))
        assertEquals(1, queue.paragraphIndex)
    }

    @Test
    fun `identical update without a start paragraph is a no-op`() {
        val queue = NovelTtsQueue()
        assertTrue(queue.update("chapter", listOf("one"), 100))
        assertTrue(!queue.update("chapter", listOf("one"), 100))
    }
}
