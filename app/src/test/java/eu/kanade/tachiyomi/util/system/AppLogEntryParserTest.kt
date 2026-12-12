package eu.kanade.tachiyomi.util.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AppLogEntryParserTest {

    @Test
    fun `header lines become entries and continuations stay with them`() {
        val parser = AppLogEntryParser()

        parser.append(
            sequenceOf(
                "2026-12-11 10:00:00.000 -0500 123 main E/Player: first line",
                "second line",
                "2026-12-11 10:00:01.000 -0500 123 main I/Player: next entry",
            ),
        )

        val entries = parser.entries()
        assertEquals(2, entries.size)
        assertEquals('E', entries[0].priority)
        assertEquals("Player", entries[0].tag)
        assertEquals("2026-12-11 10:00:00.000 -0500 123 main E/Player: first line\nsecond line", entries[0].text)
        assertEquals('I', entries[1].priority)
    }

    @Test
    fun `dropped-message notices are kept as entries without priority`() {
        val parser = AppLogEntryParser()

        parser.appendLine("--- 7 log messages dropped (queue full)")

        val entry = parser.entries().single()
        assertNull(entry.priority)
        assertNull(entry.tag)
    }

    @Test
    fun `only the newest entries are kept`() {
        val parser = AppLogEntryParser(maxEntries = 2)

        parser.append(
            sequenceOf(
                "2026-12-11 10:00:00.000 -0500 123 main I/A: one",
                "2026-12-11 10:00:01.000 -0500 123 main I/A: two",
                "2026-12-11 10:00:02.000 -0500 123 main I/A: three",
            ),
        )

        assertEquals(listOf("two", "three"), parser.entries().map { it.text.substringAfter(": ") })
    }
}
