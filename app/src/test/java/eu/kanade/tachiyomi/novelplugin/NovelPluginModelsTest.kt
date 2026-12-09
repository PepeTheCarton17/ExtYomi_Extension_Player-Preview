package eu.kanade.tachiyomi.novelplugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelPluginModelsTest {

    private val descriptor = NovelPluginDescriptor(
        id = "alpha",
        name = "Alpha",
        site = "https://alpha.example",
        lang = "English",
        version = "1.2.3",
        url = "alpha.js",
    )

    @Test
    fun `source id is stable and positive`() {
        val first = descriptor.sourceId()
        val second = descriptor.copy(version = "9.9.9", name = "Renamed").sourceId()

        assertEquals(first, second)
        assertTrue(first > 0)
        assertNotEquals(0L, first)
    }

    @Test
    fun `language aliases normalize to ISO codes`() {
        assertEquals("en", descriptor.normalizedLanguage())
        assertEquals("es", descriptor.copy(lang = "Spanish").normalizedLanguage())
        assertEquals("zh", descriptor.copy(lang = "中文").normalizedLanguage())
        assertEquals("all", descriptor.copy(lang = "Multi").normalizedLanguage())
    }

    @Test
    fun `version comparison handles numeric and prerelease segments`() {
        assertTrue(NovelPluginVersions.compare("1.10.0", "1.9.9") > 0)
        assertTrue(NovelPluginVersions.compare("2.0.0", "2.0.0-beta.1") > 0)
        assertTrue(NovelPluginVersions.compare("2.0.0-beta.2", "2.0.0-beta.1") > 0)
        assertEquals(0, NovelPluginVersions.compare("v1.0.0", "1.0.0"))
    }

    @Test
    fun `private hosts and credentials are rejected`() {
        assertTrue(isPrivateHost("localhost"))
        assertTrue(isPrivateHost("127.0.0.1"))
        assertTrue(isPrivateHost("192.168.1.10"))
        assertTrue(isPrivateHost("::1"))
        assertTrue(!isPrivateHost("example.com"))

        val credentialError = runCatching {
            NovelPluginDescriptor(
                id = "alpha",
                name = "Alpha",
                lang = "en",
                version = "1",
                url = "https://user:pass@example.com/a.js",
            ).validate("https://example.com/index.json")
        }.exceptionOrNull()
        assertTrue(credentialError is NovelPluginException)
    }

    @Test
    fun `relative plugin and icon urls resolve against the repository`() {
        val resolved = descriptor.copy(iconUrl = "icons/alpha.png")

        assertEquals(
            "https://example.com/plugins/alpha.js",
            resolved.resolvedCodeUrl("https://example.com/plugins/index.json"),
        )
        assertEquals(
            "https://example.com/plugins/icons/alpha.png",
            resolved.resolvedIconUrl("https://example.com/plugins/index.json"),
        )
    }

    @Test
    fun `javascript repositories and code require https`() {
        val httpRepo = runCatching {
            descriptor.validate("http://example.com/index.json")
        }.exceptionOrNull()
        assertTrue(httpRepo is NovelPluginException)

        val httpCode = runCatching {
            descriptor.copy(url = "http://example.com/alpha.js")
                .validate("https://example.com/index.json")
        }.exceptionOrNull()
        assertTrue(httpCode is NovelPluginException)
    }

    @Test
    fun `broken icon does not invalidate a plugin`() {
        val broken = descriptor.copy(iconUrl = "https://user:pass@example.com/icon.png")

        assertEquals(broken.id, broken.validate("https://example.com/index.json").id)
        assertEquals(null, broken.resolvedIconUrl("https://example.com/index.json"))
    }

    @Test
    fun `invalid plugin ids are rejected`() {
        val error = runCatching {
            descriptor.copy(id = "../alpha").validate("https://example.com/index.json")
        }.exceptionOrNull()

        assertTrue(error is NovelPluginException)
    }
}
