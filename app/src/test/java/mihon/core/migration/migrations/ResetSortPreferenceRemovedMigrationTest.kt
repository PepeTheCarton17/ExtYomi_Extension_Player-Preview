package mihon.core.migration.migrations

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ResetSortPreferenceRemovedMigrationTest {

    private val key = "library_sorting_mode"

    @Test
    fun `legacy integer source sort is reset`() {
        val (prefs, editor) = preferencesWith(key to 5)

        resetLegacySourceSort(prefs, key)

        verify { editor.putInt(key, 0) }
        verify { editor.apply() }
    }

    @Test
    fun `legacy source sort stored as a numeric string is reset`() {
        val (prefs, editor) = preferencesWith(key to "5")

        resetLegacySourceSort(prefs, key)

        verify { editor.putInt(key, 0) }
    }

    @Test
    fun `modern string sorting is left untouched instead of crashing`() {
        val (prefs, editor) = preferencesWith(key to "SOURCE,ASCENDING")

        resetLegacySourceSort(prefs, key)

        verify(exactly = 0) { editor.putInt(any(), any()) }
    }

    @Test
    fun `missing and unrelated values are ignored`() {
        assertNull(legacySourceSortValue(null))
        assertNull(legacySourceSortValue(true))
        assertNull(legacySourceSortValue(4))
        assertEquals(5, legacySourceSortValue(5L))
    }

    private fun preferencesWith(vararg values: Pair<String, Any?>): Pair<SharedPreferences, SharedPreferences.Editor> {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<SharedPreferences>()
        every { prefs.all } returns values.toMap()
        every { prefs.edit() } returns editor
        return prefs to editor
    }
}
