package eu.kanade.tachiyomi.ui.browse.standalone

import eu.kanade.domain.ui.GeneratedStandaloneApp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StandaloneAppsRegistryTest {

    @Test
    fun `drops generated apps whose apk is no longer available`() {
        val existing = app(packageName = "pkg-existing", generatedVersionCode = 10)
        val missing = app(packageName = "pkg-missing", generatedVersionCode = 11)
        val result = normalizeGeneratedStandaloneApps(listOf(existing, missing)) { it.packageName != "pkg-missing" }
        assertEquals(listOf(existing), result)
    }

    @Test
    fun `collapses old versions of the same extension source keeping the newest`() {
        val old = app(
            packageName = "pkg-old",
            generatedVersionCode = 202,
            generatedVersionName = "0.4.17",
        )
        val new = app(
            packageName = "pkg-new",
            generatedVersionCode = 203,
            generatedVersionName = "0.4.18",
        )
        val result = normalizeGeneratedStandaloneApps(listOf(old, new)) { true }
        assertEquals(listOf(new), result)
    }

    @Test
    fun `keeps different sources from the same extension package`() {
        val first = app(packageName = "pkg-first", sourceId = 1, sourceName = "NovelCool")
        val second = app(packageName = "pkg-second", sourceId = 2, sourceName = "NovelCool")
        val result = normalizeGeneratedStandaloneApps(listOf(first, second)) { true }
        assertEquals(listOf(first, second), result)
    }

    @Test
    fun `collapses renamed versions of the same source id`() {
        val old = app(
            packageName = "pkg-old",
            sourceId = 10,
            sourceName = "Old name",
            generatedVersionCode = 202,
        )
        val renamed = app(
            packageName = "pkg-new",
            sourceId = 10,
            sourceName = "NovelCool",
            generatedVersionCode = 203,
        )
        val result = normalizeGeneratedStandaloneApps(listOf(old, renamed)) { true }
        assertEquals(listOf(renamed), result)
    }

    @Test
    fun `keeps an older app when the newest apk is unavailable`() {
        val old = app(packageName = "pkg-old", generatedVersionCode = 202)
        val missing = app(packageName = "pkg-missing", generatedVersionCode = 203)
        val result = normalizeGeneratedStandaloneApps(listOf(old, missing)) {
            it.packageName != "pkg-missing"
        }
        assertEquals(listOf(old), result)
    }

    @Test
    fun `keeps entries when the provider could not be queried`() {
        val app = app(packageName = "pkg-unknown")
        val result = normalizeGeneratedStandaloneApps(listOf(app)) { null }
        assertEquals(listOf(app), result)
    }

    private fun app(
        packageName: String,
        sourceId: Long = 10,
        sourceName: String = "NovelCool",
        generatedVersionCode: Long = 203,
        generatedVersionName: String = "0.4.18",
    ) = GeneratedStandaloneApp(
        packageName = packageName,
        instanceId = "instance-$packageName",
        label = "Tsundoku: NovelCool",
        sourceId = sourceId,
        kind = "novel",
        extensionPkg = "eu.kanade.tachiyomi.novelextension.en.novelcool",
        extensionVersionName = "1.0.0",
        sourceName = sourceName,
        outputUri = "content://tree/output",
        apkUri = "content://document/$packageName.apk",
        fileName = "$packageName.apk",
        generatedVersionCode = generatedVersionCode,
        generatedVersionName = generatedVersionName,
    )
}
