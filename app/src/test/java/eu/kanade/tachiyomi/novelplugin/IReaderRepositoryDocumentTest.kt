package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class IReaderRepositoryDocumentTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val repository = "https://example.com/repov2/js/js-index.min.json"

    @Test
    fun `maps an IReader index entry and resolves the bundle`() {
        val body = """
            [{"pkg":"ireader.freewebnovel.en","name":"FreeWebNovel","id":3970612267773145070,
              "lang":"en","version":"2.20","file":"sources-bundle.js",
              "initFunction":"initFreeWebNovel","iconUrl":"https://example.com/icon.png"}]
        """.trimIndent()

        val plugin = IReaderRepositoryDocument.decode(json, body, repository).single()

        assertEquals("ireader-ireader.freewebnovel.en", plugin.id)
        assertEquals(NovelPluginRuntimeKind.IREADER, plugin.runtime)
        assertEquals("freewebnovel", plugin.metadata["bridgeId"])
        assertEquals(
            "https://example.com/repov2/js/sources-bundle.js",
            plugin.resolvedCodeUrl(repository),
        )
    }

    @Test
    fun `rejects entries without init function or insecure code`() {
        val body = """
            [{"pkg":"missing","name":"Missing","lang":"en","version":"1","file":"a.js"},
             {"pkg":"insecure","name":"Insecure","lang":"en","version":"1","initFunction":"initX",
              "file":"http://example.com/x.js"}]
        """.trimIndent()

        assertEquals(0, IReaderRepositoryDocument.decode(json, body, repository).size)
    }
}
