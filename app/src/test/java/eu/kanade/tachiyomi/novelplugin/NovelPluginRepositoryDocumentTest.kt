package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelPluginRepositoryDocumentTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    @Test
    fun `decodes the LNReader root array`() {
        val document = NovelPluginRepositoryDocument.decode(
            json,
            """
            [
              {"id":"alpha","name":"Alpha","site":"https://alpha.example","lang":"English","version":"1.2.3","url":"alpha.js"},
              {"id":"beta","name":"Beta","lang":"Spanish","version":"0.1.0","url":"beta.js"}
            ]
            """.trimIndent(),
        )

        assertEquals(2, document.plugins.size)
        assertEquals("alpha", document.plugins[0].id)
        assertEquals("beta", document.plugins[1].id)
    }

    @Test
    fun `decodes plugins and sources envelopes`() {
        val plugins = NovelPluginRepositoryDocument.decode(
            json,
            """{"plugins":[{"id":"alpha","name":"Alpha","lang":"en","version":"1","url":"a.js"}]}""",
        )
        val sources = NovelPluginRepositoryDocument.decode(
            json,
            """{"sources":[{"id":"beta","name":"Beta","lang":"es","version":"1","url":"b.js"}]}""",
        )

        assertEquals(listOf("alpha"), plugins.plugins.map { it.id })
        assertEquals(listOf("beta"), sources.plugins.map { it.id })
    }

    @Test
    fun `a broken entry does not hide the rest`() {
        val document = NovelPluginRepositoryDocument.decode(
            json,
            """
            [
              {"name":"no id","lang":"en","version":"1","url":"a.js"},
              {"id":"good","name":"Good","lang":"en","version":"1","url":"good.js"}
            ]
            """.trimIndent(),
        )

        assertEquals(listOf("good"), document.plugins.map { it.id })
        assertEquals(1, document.invalidEntries)
    }

    @Test
    fun `invalid optional site does not invalidate the plugin`() {
        val document = NovelPluginRepositoryDocument.decode(
            json,
            """[{"id":"alpha","name":"Alpha","site":"not a url","lang":"en","version":"1","url":"a.js"}]""",
        )

        assertEquals(1, document.plugins.size)
        assertTrue(document.plugins.single().site.isBlank())
    }

    @Test
    fun `rejects a document without a plugin array`() {
        val error = runCatching {
            NovelPluginRepositoryDocument.decode(json, """{"unexpected":true}""")
        }.exceptionOrNull()

        assertTrue(error is NovelPluginException)
    }
}
