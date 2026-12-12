package eu.kanade.tachiyomi.data.sync

import android.content.Context
import android.net.Uri
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.sync.models.SyncServiceType
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreJob
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.sync.service.GoogleDriveSyncService
import eu.kanade.tachiyomi.data.sync.service.SyncCodec
import eu.kanade.tachiyomi.data.sync.service.SyncData
import eu.kanade.tachiyomi.data.sync.service.SyncMerge
import eu.kanade.tachiyomi.data.sync.service.SyncService
import eu.kanade.tachiyomi.data.sync.service.SyncYomiSyncService
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException

/**
 * Orchestrates a cloud sync:
 * 1. Build the local backup with the same creator used by manual backups.
 * 2. Let the configured backend download + merge + upload it.
 * 3. Restore the merged backup (when something changed) with options that are safe for novels:
 *    categories are restored so the novel category space is mapped, while extensions, extension
 *    repos and custom buttons are never touched by a sync.
 */
class SyncManager(
    private val context: Context,
    private val syncPreferences: SyncPreferences = Injekt.get<SyncPreferences>(),
    private val notifier: SyncNotifier = Injekt.get<SyncNotifier>(),
    private val protoBuf: ProtoBuf = Injekt.get<ProtoBuf>(),
) {
    private val backupCreator = BackupCreator(context, isAutoBackup = false)

    suspend fun syncData() {
        val serviceType = syncPreferences.syncServiceType()
        if (serviceType == SyncServiceType.NONE) {
            return
        }

        if (BackupRestoreJob.isRunning(context)) {
            notifier.showSyncError(context.stringResource(MR.strings.sync_restore_in_progress))
            return
        }

        val settings = syncPreferences.getSyncSettings()
        if (!settings.libraryEntries && !settings.categories && !settings.appSettings && !settings.sourceSettings) {
            notifier.showSyncError(context.stringResource(MR.strings.sync_nothing_selected))
            return
        }

        notifier.showSyncProgress(context.stringResource(MR.strings.sync_preparing))

        val localBackup = backupCreator.createBackup(settings.toBackupOptions())
        val syncData = SyncData(
            deviceId = syncPreferences.uniqueDeviceID(),
            backup = localBackup,
        )

        val service = createService(serviceType)
        val result = service.doSync(syncData)

        when (result) {
            is SyncService.Result.Applied -> {
                syncPreferences.lastSyncTimestamp().set(System.currentTimeMillis())
                notifier.showSyncSuccess(
                    result.message ?: context.stringResource(MR.strings.sync_complete),
                )
            }
            is SyncService.Result.Restore -> {
                val restoreBackup = result.backup.forRestore(settings)
                if (!SyncMerge.hasChanges(localBackup, restoreBackup)) {
                    syncPreferences.lastSyncTimestamp().set(System.currentTimeMillis())
                    notifier.showSyncSuccess(context.stringResource(MR.strings.sync_up_to_date))
                    return
                }

                val uri = writeSyncDataToCache(restoreBackup)
                    ?: throw IOException(context.stringResource(MR.strings.sync_cache_write_failed))
                BackupRestoreJob.start(
                    context = context,
                    uri = uri,
                    options = settings.toRestoreOptions(),
                    sync = true,
                )
                syncPreferences.lastSyncTimestamp().set(System.currentTimeMillis())
                notifier.showSyncSuccess(context.stringResource(MR.strings.sync_complete))
            }
        }
    }

    private fun createService(serviceType: SyncServiceType): SyncService {
        return when (serviceType) {
            SyncServiceType.SYNCYOMI -> SyncYomiSyncService(context, syncPreferences, protoBuf)
            SyncServiceType.GOOGLE_DRIVE -> GoogleDriveSyncService(context, syncPreferences, protoBuf)
            SyncServiceType.NONE -> error("Cloud sync is disabled")
        }
    }

    private fun writeSyncDataToCache(backup: Backup): Uri? {
        val cacheFile = File(context.cacheDir, CACHE_FILE_NAME)
        return try {
            cacheFile.outputStream().use { output ->
                output.write(SyncCodec.encodeGzip(backup, protoBuf))
            }
            Uri.fromFile(cacheFile)
        } catch (e: IOException) {
            logcat(LogPriority.ERROR, e) { "Failed to write cloud sync data to cache" }
            null
        }
    }

    /**
     * Strips the parts the user disabled (and the parts a sync never restores) before handing the
     * merged backup to [BackupRestoreJob]. Without this, a remote backup could restore chapters or
     * settings that this device has switched off.
     */
    private fun Backup.forRestore(settings: SyncSettings): Backup {
        return copy(
            backupManga = if (settings.libraryEntries) {
                backupManga.map { manga ->
                    manga.copy(
                        chapters = if (settings.chapters) manga.chapters else emptyList(),
                        history = if (settings.history) manga.history else emptyList(),
                        tracking = if (settings.tracking) manga.tracking else emptyList(),
                        categories = if (settings.categories) manga.categories else emptyList(),
                        novelCategories = if (settings.categories) manga.novelCategories else emptyList(),
                    )
                }
            } else {
                emptyList()
            },
            backupAnime = if (settings.libraryEntries) {
                backupAnime.map { anime ->
                    anime.copy(
                        episodes = if (settings.chapters) anime.episodes else emptyList(),
                        history = if (settings.history) anime.history else emptyList(),
                        tracking = if (settings.tracking) anime.tracking else emptyList(),
                        categories = if (settings.categories) anime.categories else emptyList(),
                    )
                }
            } else {
                emptyList()
            },
            backupCategories = if (settings.categories) backupCategories else emptyList(),
            backupNovelCategories = if (settings.categories) backupNovelCategories else emptyList(),
            backupAnimeCategories = if (settings.categories) backupAnimeCategories else emptyList(),
            backupSources = if (settings.libraryEntries) backupSources else emptyList(),
            backupAnimeSources = if (settings.libraryEntries) backupAnimeSources else emptyList(),
            backupPreferences = if (settings.appSettings) backupPreferences else emptyList(),
            backupSourcePreferences = if (settings.sourceSettings) backupSourcePreferences else emptyList(),
            // Sync never installs extensions, edits repos or restores custom buttons.
            backupMangaExtensionRepo = emptyList(),
            backupAnimeExtensionRepo = emptyList(),
            backupCustomButton = emptyList(),
            backupExtensions = emptyList(),
        )
    }

    private fun SyncSettings.toBackupOptions(): BackupOptions {
        return BackupOptions(
            libraryEntries = libraryEntries,
            categories = categories,
            chapters = chapters,
            tracking = tracking,
            history = history,
            // Only library entries are synced; read-but-not-in-library rows would multiply the
            // payload and could resurrect entries the user removed from the library.
            readEntries = false,
            appSettings = appSettings,
            extensionRepoSettings = false,
            customButton = false,
            sourceSettings = sourceSettings,
            privateSettings = privateSettings,
            extensions = false,
        )
    }

    private fun SyncSettings.toRestoreOptions(): RestoreOptions {
        return RestoreOptions(
            libraryEntries = libraryEntries,
            categories = categories,
            appSettings = appSettings,
            // Sync never installs extensions, changes repos or overwrites custom buttons.
            extensionRepoSettings = false,
            customButtons = false,
            sourceSettings = sourceSettings,
            extensions = false,
        )
    }

    companion object {
        private const val CACHE_FILE_NAME = "extyomi_cloud_sync.tmp"
    }
}
