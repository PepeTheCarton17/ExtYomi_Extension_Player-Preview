package eu.kanade.domain.sync

import eu.kanade.domain.sync.models.SyncServiceType
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.sync.models.SyncTriggerOptions
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import java.util.UUID

/**
 * Device-local settings and credentials for the cloud sync services.
 *
 * Everything is stored as an app-state preference so a backup/restore (including a cloud sync
 * restore) never overwrites the tokens, the API key or the selected service of another device.
 * Only the "what to sync" flags are ordinary preferences, since they describe the user's intent
 * rather than device state.
 */
@Suppress("TooManyFunctions")
class SyncPreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun syncService() = preferenceStore.getInt(appState("sync_service"), SyncServiceType.NONE.value)

    fun syncServiceType(): SyncServiceType = SyncServiceType.fromInt(syncService().get())

    fun clientHost() = preferenceStore.getString(appState("sync_client_host"), DEFAULT_HOST)

    fun clientAPIKey() = preferenceStore.getString(appState("sync_client_api_key"), "")

    fun syncInterval() = preferenceStore.getInt(appState("sync_interval"), 0)

    fun lastSyncTimestamp() = preferenceStore.getLong(appState("sync_last_timestamp"), 0L)

    fun lastSyncEtag() = preferenceStore.getString(appState("sync_etag"), "")

    fun googleDriveAccessToken() = preferenceStore.getString(appState("sync_google_access_token"), "")

    fun googleDriveRefreshToken() = preferenceStore.getString(appState("sync_google_refresh_token"), "")

    fun googleDriveClientSecretsJson() = preferenceStore.getString(
        appState("sync_google_client_secrets_json"),
        "",
    )

    /**
     * A UUID that identifies this installation when the remote service stores which device wrote
     * the last revision. It is generated once and kept across restarts.
     */
    fun uniqueDeviceID(): String = synchronized(deviceIdLock) {
        val preference = preferenceStore.getString(appState("sync_unique_device_id"), "")
        val existing = preference.get()
        if (existing.isNotBlank()) {
            return@synchronized existing
        }

        val generated = UUID.randomUUID().toString()
        preference.set(generated)
        generated
    }

    fun isSyncEnabled(): Boolean = syncServiceType() != SyncServiceType.NONE

    fun libraryEntries() = bool("sync_library_entries", true)
    fun categories() = bool("sync_categories", true)
    fun chapters() = bool("sync_chapters", true)
    fun tracking() = bool("sync_tracking", true)
    fun history() = bool("sync_history", true)
    fun appSettings() = bool("sync_app_settings", true)
    fun sourceSettings() = bool("sync_source_settings", false)
    fun privateSettings() = bool("sync_private_settings", false)

    fun getSyncSettings(): SyncSettings {
        return SyncSettings(
            libraryEntries = libraryEntries().get(),
            categories = categories().get(),
            chapters = chapters().get(),
            tracking = tracking().get(),
            history = history().get(),
            appSettings = appSettings().get(),
            sourceSettings = sourceSettings().get(),
            privateSettings = privateSettings().get(),
        )
    }

    fun setSyncSettings(settings: SyncSettings) {
        libraryEntries().set(settings.libraryEntries)
        categories().set(settings.categories)
        chapters().set(settings.chapters)
        tracking().set(settings.tracking)
        history().set(settings.history)
        appSettings().set(settings.appSettings)
        sourceSettings().set(settings.sourceSettings)
        privateSettings().set(settings.privateSettings)
    }

    fun syncOnChapterRead() = bool("sync_on_chapter_read", false)
    fun syncOnChapterOpen() = bool("sync_on_chapter_open", false)
    fun syncOnAppStart() = bool("sync_on_app_start", false)
    fun syncOnAppResume() = bool("sync_on_app_resume", false)
    fun syncOnEpisodeSeen() = bool("sync_on_episode_seen", false)
    fun syncOnEpisodeOpen() = bool("sync_on_episode_open", false)

    fun getSyncTriggerOptions(): SyncTriggerOptions {
        return SyncTriggerOptions(
            syncOnChapterRead = syncOnChapterRead().get(),
            syncOnChapterOpen = syncOnChapterOpen().get(),
            syncOnAppStart = syncOnAppStart().get(),
            syncOnAppResume = syncOnAppResume().get(),
            syncOnEpisodeSeen = syncOnEpisodeSeen().get(),
            syncOnEpisodeOpen = syncOnEpisodeOpen().get(),
        )
    }

    fun setSyncTriggerOptions(options: SyncTriggerOptions) {
        // Each flag has its own key: the old implementation reused the chapter keys for the
        // anime flags, which made it impossible to enable episode triggers without chapter ones.
        syncOnChapterRead().set(options.syncOnChapterRead)
        syncOnChapterOpen().set(options.syncOnChapterOpen)
        syncOnAppStart().set(options.syncOnAppStart)
        syncOnAppResume().set(options.syncOnAppResume)
        syncOnEpisodeSeen().set(options.syncOnEpisodeSeen)
        syncOnEpisodeOpen().set(options.syncOnEpisodeOpen)
    }

    private fun bool(name: String, default: Boolean) = preferenceStore.getBoolean(name, default)

    private fun appState(name: String) = Preference.appStateKey(name)

    companion object {
        const val DEFAULT_HOST = "https://sync.tachiyomi.org"

        private val deviceIdLock = Any()
    }
}
