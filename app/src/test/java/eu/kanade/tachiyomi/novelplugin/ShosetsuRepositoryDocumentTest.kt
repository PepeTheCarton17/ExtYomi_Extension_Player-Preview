package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ShosetsuRepositoryDocumentTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val repository = "https://example.com/extensions/index.json"

    @Test
    fun `maps a Shosetsu script and resolves the lua file`() {
        val body = """
            {
              "libraries": [{"name":"Madara","ver":"2.9.2"}],
              "scripts": [{
                "name":"Fans Translations","fileName":"FansTranslations","id":40159,
                "lang":"en","ver":"0.1.2","libVer":"1.0.0",
                "imageURL":"https://example.com/icons/FansTranslations.png"
              }]
            }
        """.trimIndent()

        val plugin = ShosetsuRepositoryDocument.decode(json, body, repository).single()

        assertEquals("shosetsu-40159", plugin.id)
        assertEquals(NovelPluginRuntimeKind.SHOSETSU, plugin.runtime)
        assertEquals("https://example.com/extensions/src/en/FansTranslations.lua", plugin.resolvedCodeUrl(repository))
        assertEquals("https://example.com/extensions/", plugin.metadata["repoBase"])
        assertEquals("src/en/FansTranslations.lua", plugin.url)
    }

    @Test
    fun `keeps valid scripts when another entry is broken`() {
        val body = """
            {"scripts":[
              {"name":"No id","fileName":"Broken","lang":"en","ver":"1"},
              {"name":"Missing file","id":1,"lang":"en","ver":"1"},
              {"name":"Working","fileName":"Working","id":2,"lang":"en","ver":"1"}
            ]}
        """.trimIndent()

        val plugins = ShosetsuRepositoryDocument.decode(json, body, repository)

        assertEquals(1, plugins.size)
        assertEquals("shosetsu-2", plugins.single().id)
    }

    @Test
    fun `rejects a document without scripts`() {
        assertEquals(0, ShosetsuRepositoryDocument.decode(json, "{\"libraries\":[]}", repository).size)
    }
}
