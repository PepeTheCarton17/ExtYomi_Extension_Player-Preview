package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MangayomiRepositoryDocumentTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val repository = "https://example.com/novel_index.json"

    @Test
    fun `keeps only novel entries and maps the source url`() {
        val body = """
            [
              {"name":"Wordrain69","id":422341482,"baseUrl":"https://wordrain69.com","lang":"en",
               "sourceCodeUrl":"https://example.com/wordrain69.js","version":"0.0.4","itemType":2},
              {"name":"Some Manga","id":1,"baseUrl":"https://manga.example","lang":"en",
               "sourceCodeUrl":"https://example.com/manga.js","version":"1","itemType":1}
            ]
        """.trimIndent()

        val plugins = MangayomiRepositoryDocument.decode(json, body, repository)

        assertEquals(1, plugins.size)
        val plugin = plugins.single()
        assertEquals("mangayomi-422341482", plugin.id)
        assertEquals("Wordrain69", plugin.name)
        assertEquals("https://wordrain69.com", plugin.site)
        assertEquals(NovelPluginRuntimeKind.MANGAYOMI, plugin.runtime)
        assertEquals("https://example.com/wordrain69.js", plugin.url)
    }

    @Test
    fun `decodes an envelope and rejects insecure code urls`() {
        val body = """
            {"novels":[
              {"name":"Secure","id":2,"baseUrl":"https://secure.example","lang":"all",
               "sourceCodeUrl":"https://example.com/secure.js","version":"2","itemType":2},
              {"name":"Insecure","id":3,"baseUrl":"https://insecure.example","lang":"en",
               "sourceCodeUrl":"http://example.com/insecure.js","version":"2","itemType":2}
            ]}
        """.trimIndent()

        val plugins = MangayomiRepositoryDocument.decode(json, body, repository)

        assertTrue(plugins.any { it.name == "Secure" })
        assertTrue(plugins.none { it.name == "Insecure" })
    }

    @Test
    fun `uses a stable slug when the descriptor has no numeric id`() {
        val body = """
            [{"name":"No Id Source","baseUrl":"https://noid.example","lang":"es",
              "sourceCodeUrl":"https://example.com/noid.js","version":"1","isManga":false}]
        """.trimIndent()

        val plugin = MangayomiRepositoryDocument.decode(json, body, repository).single()

        assertEquals("mangayomi-no-id-source", plugin.id)
    }
}
