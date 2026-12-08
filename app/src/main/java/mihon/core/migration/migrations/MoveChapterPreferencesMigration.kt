package mihon.core.migration.migrations

import android.app.Application
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.domain.library.service.LibraryPreferences

class MoveChapterPreferencesMigration : Migration {
    override val version = 85f

    // Move chapter preferences from PreferencesHelper to LibraryPrefrences
    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        val context = migrationContext.get<Application>() ?: return false
        val libraryPreferences = migrationContext.get<LibraryPreferences>() ?: return false
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)

        val preferences = listOf(
            libraryPreferences.filterChapterByRead(),
            libraryPreferences.filterChapterByDownloaded(),
            libraryPreferences.filterChapterByBookmarked(),
            libraryPreferences.sortChapterBySourceOrNumber(),
            libraryPreferences.displayChapterByNameOrNumber(),
            libraryPreferences.sortChapterByAscendingOrDescending(),
            libraryPreferences.filterEpisodeBySeen(),
            libraryPreferences.filterEpisodeByDownloaded(),
            libraryPreferences.filterEpisodeByBookmarked(),
            libraryPreferences.sortEpisodeBySourceOrNumber(),
            libraryPreferences.displayEpisodeByNameOrNumber(),
            libraryPreferences.sortEpisodeByAscendingOrDescending(),
        )

        val snapshot = prefs.all
        prefs.edit {
            preferences.forEach { preference ->
                val key = preference.key()
                // Older builds stored these as Int, newer ones as Long; some users even have
                // strings. A plain getInt() crashed the app on launch (Long -> Integer cast).
                val stored = snapshot[key] ?: return@forEach
                val value = when (stored) {
                    is Int -> stored
                    is Long -> stored.toInt()
                    is String -> stored.toIntOrNull() ?: return@forEach
                    else -> return@forEach
                }
                remove(key)
                putLong(key, value.toLong())
            }
        }

        return true
    }
}
