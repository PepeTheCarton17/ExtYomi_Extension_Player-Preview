package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.tachiyomi.data.backup.models.Backup
import kotlinx.serialization.protobuf.ProtoBuf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Protobuf codec used by the cloud sync services.
 *
 * SyncYomi transfers the raw protobuf body, while Google Drive stores a gzip-compressed file and
 * the restore worker receives a gzip file too. Keeping both variants here avoids the services
 * re-implementing the compression and makes the format unit-testable without Android.
 */
object SyncCodec {

    fun encodeRaw(backup: Backup, parser: ProtoBuf = ProtoBuf): ByteArray {
        return parser.encodeToByteArray(Backup.serializer(), backup)
    }

    fun decodeRaw(bytes: ByteArray, parser: ProtoBuf = ProtoBuf): Backup {
        return parser.decodeFromByteArray(Backup.serializer(), bytes)
    }

    fun encodeGzip(backup: Backup, parser: ProtoBuf = ProtoBuf): ByteArray {
        val raw = encodeRaw(backup, parser)
        val output = ByteArrayOutputStream(raw.size / 2)
        GZIPOutputStream(output).use { it.write(raw) }
        return output.toByteArray()
    }

    fun decodeGzip(bytes: ByteArray, parser: ProtoBuf = ProtoBuf): Backup {
        val raw = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        return decodeRaw(raw, parser)
    }
}
