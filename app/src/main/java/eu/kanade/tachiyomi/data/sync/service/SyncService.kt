package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.models.Backup
import kotlinx.serialization.protobuf.ProtoBuf

/**
 * Common contract for the remote sync backends.
 *
 * Implementations download the remote backup, merge it with the local one, upload the result and
 * return what the caller should restore. They throw on network/protocol errors; the worker owns
 * the user-facing error notification so every backend behaves the same.
 */
abstract class SyncService(
    protected val context: Context,
    protected val syncPreferences: SyncPreferences,
    protected val protoBuf: ProtoBuf,
) {
    abstract suspend fun doSync(syncData: SyncData): SyncService.Result

    protected fun mergeSyncData(local: SyncData, remote: SyncData): SyncData {
        val merged = SyncMerge.merge(
            local = local.backup ?: Backup(),
            remote = remote.backup ?: Backup(),
        )
        return SyncData(
            deviceId = syncPreferences.uniqueDeviceID(),
            backup = merged,
        )
    }

    sealed interface Result {
        /**
         * A merged backup is available and restoring it may change local data.
         */
        data class Restore(val backup: Backup) : Result

        /**
         * The remote copy was updated (or was already up to date) and there is nothing to restore.
         */
        data class Applied(val message: String? = null) : Result
    }
}
