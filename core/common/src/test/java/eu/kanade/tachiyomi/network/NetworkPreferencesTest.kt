package eu.kanade.tachiyomi.network

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class NetworkPreferencesTest {

    private val preferences = NetworkPreferences(InMemoryPreferenceStore())

    @Test
    fun `FlareSolverr preferences use the expected defaults and keys`() {
        val enabled = preferences.enableFlareSolverr()
        assertFalse(enabled.get())
        assertFalse(enabled.defaultValue())
        assertEquals("enable_flare_solverr", enabled.key())

        val url = preferences.flareSolverrUrl()
        assertEquals("http://localhost:8191/v1", url.get())
        assertEquals("http://localhost:8191/v1", url.defaultValue())
        assertEquals("flare_solverr_url", url.key())

        val timeout = preferences.flareSolverrTimeout()
        assertEquals(30000, timeout.get())
        assertEquals(30000, timeout.defaultValue())
        assertEquals("flare_solverr_timeout", timeout.key())
    }

    @Test
    fun `FlareSolverr preferences keep updated values`() {
        val enabled = preferences.enableFlareSolverr()
        enabled.set(true)
        assertTrue(enabled.get())

        val url = preferences.flareSolverrUrl()
        url.set("http://192.168.1.202:8191/v1")
        assertEquals("http://192.168.1.202:8191/v1", url.get())

        val timeout = preferences.flareSolverrTimeout()
        timeout.set(60000)
        assertEquals(60000, timeout.get())
    }
}
