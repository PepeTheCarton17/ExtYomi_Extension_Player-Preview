package eu.kanade.tachiyomi.ui.main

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
        val pending = AppChangelog.changesSince(199)
        assertEquals(listOf("0.4.16", "0.4.15"), pending.map { it.versionName })
    }

    @Test
    fun `current installed version has no pending changelog`() {
        assertTrue(AppChangelog.changesSince(201).isEmpty())
    }
}
