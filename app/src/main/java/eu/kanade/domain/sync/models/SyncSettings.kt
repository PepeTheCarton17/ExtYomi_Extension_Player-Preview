package eu.kanade.domain.sync.models

/**
 * What the cloud sync is allowed to read from the local database and send to the remote service.
 *
 * The flags map to [eu.kanade.tachiyomi.data.backup.create.BackupOptions]. Keeping them in a small
 * value object makes it hard for a caller to forget one of the fields when saving the preferences.
 */
data class SyncSettings(
    val libraryEntries: Boolean = true,
    val categories: Boolean = true,
    val chapters: Boolean = true,
    val tracking: Boolean = true,
    val history: Boolean = true,
    val appSettings: Boolean = true,
    val sourceSettings: Boolean = false,
    val privateSettings: Boolean = false,
)

enum class SyncServiceType(val value: Int) {
    NONE(0),
    SYNCYOMI(1),
    GOOGLE_DRIVE(2),
    ;

    companion object {
        fun fromInt(value: Int): SyncServiceType = entries.firstOrNull { it.value == value } ?: NONE
    }
}
