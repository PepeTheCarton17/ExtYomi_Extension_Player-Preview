package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.tachiyomi.data.backup.models.Backup
import kotlinx.serialization.Serializable

/**
 * Payload exchanged with the cloud services.
 *
 * [deviceId] is only persisted by services that can store metadata next to the backup (Google
 * Drive app properties, SyncYomi ETag flow); [backup] is the actual protobuf backup.
 */
@Serializable
data class SyncData(
    val deviceId: String = "",
    val backup: Backup? = null,
)
