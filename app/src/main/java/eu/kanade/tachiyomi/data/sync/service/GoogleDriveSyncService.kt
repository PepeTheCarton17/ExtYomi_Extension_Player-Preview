package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import com.google.api.client.http.InputStreamContent
import com.google.api.services.drive.Drive
import eu.kanade.domain.sync.SyncPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.protobuf.ProtoBuf
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.ByteArrayInputStream
import java.io.IOException
import com.google.api.services.drive.model.File as DriveFile

/**
 * Google Drive backend. The backup lives in the hidden `appDataFolder`, gzip-compressed protobuf,
 * so it never appears in the user's normal Drive file list.
 *
 * The file stores the id of the device that wrote the last revision in its app properties. It is
 * metadata only: every sync still downloads and merges the remote copy, because the local database
 * may have been cleared since the last revision.
 */
class GoogleDriveSyncService(
    context: Context,
    syncPreferences: SyncPreferences,
    protoBuf: ProtoBuf,
) : SyncService(context, syncPreferences, protoBuf) {

    private val remoteFileName = "${context.stringResource(MR.strings.app_name)}_sync.proto.gz"

    override suspend fun doSync(syncData: SyncData): SyncService.Result {
        val googleDrive = GoogleDriveService(context, syncPreferences)
        googleDrive.refreshToken()
        val drive = googleDrive.driveService
            ?: throw IllegalStateException(context.stringResource(MR.strings.sync_google_not_signed_in))

        val files = listSyncFiles(drive)
        val remoteFile = files.firstOrNull()
        val remoteData = remoteFile?.let { readSyncData(drive, it) }?.takeIf { it.backup != null }

        if (remoteData != null) {
            // Always merge, even when the file was written by this device: the local database may
            // have been cleared or restored since the last sync, and overwriting the remote with an
            // empty backup would destroy it.
            val merged = mergeSyncData(syncData, remoteData)
            pushSyncData(drive, merged, remoteFile)
            return SyncService.Result.Restore(requireNotNull(merged.backup))
        }

        pushSyncData(drive, syncData, remoteFile)
        return SyncService.Result.Applied()
    }

    private fun readSyncData(drive: Drive, file: DriveFile): SyncData {
        val bytes = drive.files()
            .get(file.id)
            .executeMediaAsInputStream()
            .use { it.readBytes() }

        return try {
            SyncData(
                deviceId = file.appProperties?.get("deviceId").orEmpty(),
                backup = SyncCodec.decodeGzip(bytes, protoBuf),
            )
        } catch (_: SerializationException) {
            // Treat a corrupt/foreign file as missing so the next push replaces it instead of
            // blocking the sync forever.
            SyncData(deviceId = file.appProperties?.get("deviceId").orEmpty(), backup = null)
        } catch (_: IOException) {
            SyncData(deviceId = file.appProperties?.get("deviceId").orEmpty(), backup = null)
        }
    }

    private fun pushSyncData(drive: Drive, syncData: SyncData, existingFile: DriveFile?) {
        val backup = syncData.backup ?: return
        val bytes = SyncCodec.encodeGzip(backup, protoBuf)
        if (bytes.isEmpty()) {
            throw IllegalStateException(context.stringResource(MR.strings.empty_backup_error))
        }

        val media = InputStreamContent(MIME_TYPE, ByteArrayInputStream(bytes))
        val metadata = DriveFile().apply {
            name = remoteFileName
            mimeType = MIME_TYPE
            appProperties = mapOf("deviceId" to syncData.deviceId)
        }

        if (existingFile != null) {
            drive.files().update(existingFile.id, metadata, media).execute()
            return
        }

        metadata.parents = listOf(APP_DATA_FOLDER)
        drive.files().create(metadata, media)
            .setFields("id")
            .execute()
    }

    fun listSyncFiles(drive: Drive): List<DriveFile> {
        return drive.files()
            .list()
            .setSpaces(APP_DATA_FOLDER)
            .setQ("name = '$remoteFileName' and trashed = false")
            .setFields("files(id, name, appProperties)")
            .execute()
            .files
            .orEmpty()
    }

    suspend fun deleteSyncDataFromGoogleDrive(): DeleteSyncDataStatus {
        val googleDrive = GoogleDriveService(context, syncPreferences)
        if (!googleDrive.hasSession()) {
            return DeleteSyncDataStatus.NOT_INITIALIZED
        }

        return try {
            googleDrive.refreshToken()
            val drive = googleDrive.driveService ?: return DeleteSyncDataStatus.NOT_INITIALIZED
            val files = listSyncFiles(drive)
            if (files.isEmpty()) {
                DeleteSyncDataStatus.NO_FILES
            } else {
                files.forEach { drive.files().delete(it.id).execute() }
                DeleteSyncDataStatus.SUCCESS
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DeleteSyncDataStatus.ERROR
        }
    }

    enum class DeleteSyncDataStatus {
        NOT_INITIALIZED,
        NO_FILES,
        SUCCESS,
        ERROR,
    }

    companion object {
        private const val APP_DATA_FOLDER = "appDataFolder"
        private const val MIME_TYPE = "application/x-gzip"
    }
}
