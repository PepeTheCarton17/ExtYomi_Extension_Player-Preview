package mihon.core.migration.migrations

import android.app.Application
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.domain.library.service.LibraryPreferences

class ResetSortPreferenceRemovedMigration : Migration {
    override val version = 44f

    // Reset sorting preference if using removed sort by source
    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        val context = migrationContext.get<Application>() ?: return false
        val libraryPreferences = migrationContext.get<LibraryPreferences>() ?: return false
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)

        resetLegacySourceSort(prefs, libraryPreferences.mangaSortingMode().key())
        resetLegacySourceSort(prefs, libraryPreferences.animeSortingMode().key())

        return true
    }
}

/**
 * This migration predates the enum-based sort preference. Newer builds (and device sync) store
 * the same keys as Strings, so a blind getInt() crashes startup on devices that still have this
 * migration pending. Only the original numeric SOURCE value is reset; modern strings are left
 * for the migrations that own them.
 */
internal fun legacySourceSortValue(raw: Any?): Int? = when (raw) {
    is Int -> raw.takeIf { it == LEGACY_SOURCE_SORT }
    is Long -> raw.takeIf { it == LEGACY_SOURCE_SORT.toLong() }?.toInt()
    is String -> raw.trim().toIntOrNull()?.takeIf { it == LEGACY_SOURCE_SORT }
    else -> null
}

private const val LEGACY_SOURCE_SORT = 5

internal fun resetLegacySourceSort(prefs: SharedPreferences, key: String) {
    if (legacySourceSortValue(prefs.all[key]) == null) return
    val editor = prefs.edit()
    editor.putInt(key, 0) // ALPHABETICAL = 0
    editor.apply()
}
