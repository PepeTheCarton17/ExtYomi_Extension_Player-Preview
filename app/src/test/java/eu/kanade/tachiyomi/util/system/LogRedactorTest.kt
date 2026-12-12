package eu.kanade.tachiyomi.util.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LogRedactorTest {

    @Test
    fun `authorization and cookie headers are masked`() {
        val line = "GET /video\nAuthorization: Bearer abc.def.ghi\nCookie: session=secret; other=value"

        val redacted = LogRedactor.redact(line)

        assertFalse(redacted.contains("abc.def.ghi"))
        assertFalse(redacted.contains("session=secret"))
        assertTrue(redacted.contains("Authorization: ***"))
        assertTrue(redacted.contains("Cookie: ***"))
    }

    @Test
    fun `tokens in query strings are masked but the rest of the url remains`() {
        val url = "https://cdn.example/video.m3u8?token=abc123&expires=99&api_key=key456"

        val redacted = LogRedactor.redact(url)

        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("key456"))
        assertTrue(redacted.contains("https://cdn.example/video.m3u8?"))
        assertTrue(redacted.contains("expires=99"))
    }

    @Test
    fun `json credentials are masked`() {
        val json = """{"password":"hunter2","access_token":"tok","name":"Pepe"}"""

        val redacted = LogRedactor.redact(json)

        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("\"tok\""))
        assertTrue(redacted.contains("\"password\":\"***\""))
        assertTrue(redacted.contains("\"access_token\":\"***\""))
        assertTrue(redacted.contains("\"name\":\"Pepe\""))
    }

    @Test
    fun `bare tokens and csrf headers are masked`() {
        val line = "token: abc123\nX-CSRF-Token: csrf456\napikey: key789"

        val redacted = LogRedactor.redact(line)

        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("csrf456"))
        assertFalse(redacted.contains("key789"))
    }

    @Test
    fun `json credentials with spaces are masked`() {
        val redacted = LogRedactor.redact("""{ "secret": "value", "name": "Pepe" }""")

        assertFalse(redacted.contains("value"))
        assertTrue(redacted.contains("\"name\""))
    }

    @Test
    fun `user info in urls is masked`() {
        val redacted = LogRedactor.redact("https://user:pass@example.com/path")

        assertEquals("https://***@example.com/path", redacted)
    }

    @Test
    fun `ordinary messages are left untouched`() {
        val message = "Loaded 12 hosters for episode 3 in 240 ms"

        assertEquals(message, LogRedactor.redact(message))
    }
}
