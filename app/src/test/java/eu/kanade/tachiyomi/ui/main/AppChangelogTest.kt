package eu.kanade.tachiyomi.ui.main

import eu.kanade.tachiyomi.BuildConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppChangelogTest {

    @Test
    fun `fresh install has no pending changelog`() {
        assertTrue(AppChangelog.changesSince(0).isEmpty())
    }

    @Test
    fun `update only includes entries between previous and installed version`() {
        val previous = BuildConfig.VERSION_CODE - 1
        val expected = AppChangelog.entries
            .filter { it.versionCode > previous && it.versionCode <= BuildConfig.VERSION_CODE }
            .sortedByDescending { it.versionCode }
            .map { it.versionName }
        assertTrue(expected.isNotEmpty(), "the installed version needs a changelog entry")
        val installedVersionName = BuildConfig.VERSION_NAME.removeSuffix("-${BuildConfig.COMMIT_COUNT}")
        assertTrue(installedVersionName in expected, "changelog versionName must match the build")
        assertEquals(expected, AppChangelog.changesSince(previous).map { it.versionName })
    }

    @Test
    fun `current installed version has no pending changelog`() {
        assertTrue(AppChangelog.changesSince(BuildConfig.VERSION_CODE).isEmpty())
    }
}
