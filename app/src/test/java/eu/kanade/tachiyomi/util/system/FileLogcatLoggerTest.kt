package eu.kanade.tachiyomi.util.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Locale

class FileLogcatLoggerTest {

    private fun timestamp(text: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).parse(text)!!.time

    private fun tempDir(): File = Files.createTempDirectory("file-logcat-test").toFile()

    @Test
    fun `shared log keeps only recent whole entries`() {
        val dir = tempDir()
        try {
            val rotated = File(dir, "app.log.1")
            rotated.writeText(
                listOf(
                    "2026-12-24 01:00:00.000 -0600 1 worker E/Old: old entry",
                    "\tat old.Stack",
                    "2026-12-27 19:00:00.000 -0600 1 worker E/Recent: recent entry",
                    "\tat recent.Stack",
                ).joinToString("\n", postfix = "\n"),
            )
            val current = File(dir, "app.log")
            current.writeText("2026-12-27 19:30:00.000 -0600 1 main I/Current: newest\n")

            val out = ByteArrayOutputStream()
            FileLogcatLogger.copyRecent(
                files = listOf(rotated, current),
                maxBytes = 10_000,
                maxAgeMillis = FileLogcatLogger.SHARED_MAX_AGE_MILLIS,
                nowMillis = timestamp("2026-12-27 19:52:00.000 -0600"),
                out = out,
            )

            val text = out.toByteArray().toString(Charsets.UTF_8)
            assertFalse(text.contains("old entry"))
            assertFalse(text.contains("old.Stack"))
            assertTrue(text.contains("recent entry"))
            assertTrue(text.contains("recent.Stack"))
            assertTrue(text.contains("newest"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `shared log trims oldest entries to fit max bytes without cutting entries`() {
        val dir = tempDir()
        try {
            val current = File(dir, "app.log")
            val first = "2026-12-27 19:20:00.000 -0600 1 main E/First: first entry\n\tat first.Stack\n"
            val second = "2026-12-27 19:30:00.000 -0600 1 main I/Second: second entry\n\tat second.Stack\n"
            current.writeText(first + second)

            val out = ByteArrayOutputStream()
            FileLogcatLogger.copyRecent(
                files = listOf(current),
                maxBytes = second.toByteArray(Charsets.UTF_8).size.toLong(),
                maxAgeMillis = FileLogcatLogger.SHARED_MAX_AGE_MILLIS,
                nowMillis = timestamp("2026-12-27 19:52:00.000 -0600"),
                out = out,
            )

            assertEquals(second, out.toByteArray().toString(Charsets.UTF_8))
        } finally {
            dir.deleteRecursively()
        }
    }
}
