package mihon.core.migration.migrations

import android.app.Application
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.domain.library.service.LibraryPreferences

class MigrateSortingModeMigration : Migration {
    override val version = 64f

    // Switch to sort per category
    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        val context = migrationContext.get<Application>() ?: return false
        val libraryPreferences = migrationContext.get<LibraryPreferences>() ?: return false
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)

        val mangaKey = libraryPreferences.mangaSortingMode().key()
        val animeKey = libraryPreferences.animeSortingMode().key()
        val directionKey = "library_sorting_ascending"

        // Turning 0.1.64 on triggered this migration on devices that already stored strings (the
        // migration had run before, or a fork wrote the new values). Calling getInt/getBoolean on
        // those threw ClassCastException during App.onCreate, so the app never opened. Read the raw
        // values and keep whatever is already in the new format.
        val oldMangaSortingMode = prefs.all[mangaKey]
        val oldAnimeSortingMode = prefs.all[animeKey]
        val oldSortingDirection = prefs.all[directionKey]

        val newMangaSortingMode = when (oldMangaSortingMode) {
            is String -> oldMangaSortingMode.ifBlank { "ALPHABETICAL" }
            else -> when (oldMangaSortingMode.asInt()) {
                0 -> "ALPHABETICAL"
                1 -> "LAST_READ"
                2 -> "LAST_CHECKED"
                3 -> "UNREAD"
                4 -> "TOTAL_CHAPTERS"
                6 -> "LATEST_CHAPTER"
                8 -> "DATE_FETCHED"
                7 -> "DATE_ADDED"
                else -> "ALPHABETICAL"
            }
        }

        val newAnimeSortingMode = when (oldAnimeSortingMode) {
            is String -> oldAnimeSortingMode.ifBlank { "ALPHABETICAL" }
            else -> when (oldAnimeSortingMode.asInt()) {
                0 -> "ALPHABETICAL"
                1 -> "LAST_SEEN"
                2 -> "LAST_CHECKED"
                3 -> "UNSEEN"
                4 -> "TOTAL_EPISODES"
                6 -> "LATEST_EPISODE"
                8 -> "DATE_FETCHED"
                7 -> "DATE_ADDED"
                else -> "ALPHABETICAL"
            }
        }

        val newSortingDirection = when (oldSortingDirection) {
            is String -> oldSortingDirection.ifBlank { "ASCENDING" }
            is Boolean -> if (oldSortingDirection) "ASCENDING" else "DESCENDING"
            else -> "ASCENDING"
        }

        prefs.edit(commit = true) {
            remove(mangaKey)
            remove(animeKey)
            remove(directionKey)
        }

        prefs.edit {
            putString(mangaKey, newMangaSortingMode)
            putString(animeKey, newAnimeSortingMode)
            putString(directionKey, newSortingDirection)
        }

        return true
    }

    private fun Any?.asInt(): Int = when (this) {
        null -> 0
        is Int -> this
        is Number -> toInt()
        is String -> toIntOrNull() ?: 0
        is Boolean -> if (this) 1 else 0
        else -> 0
    }
}
