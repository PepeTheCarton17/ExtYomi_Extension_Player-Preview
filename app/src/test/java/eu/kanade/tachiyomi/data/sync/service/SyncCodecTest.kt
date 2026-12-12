package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncCodecTest {

    @Test
    fun `gzip protobuf round trip keeps library and novel categories`() {
        val backup = Backup(
            backupManga = listOf(
                BackupManga(
                    source = 1,
                    url = "/novel",
                    title = "Novel",
                    novelCategories = listOf(0),
                    chapters = listOf(
                        BackupChapter(url = "/chapter", name = "1", read = true, lastPageRead = 42),
                    ),
                ),
            ),
            backupCategories = listOf(BackupCategory(name = "Manga", order = 0)),
            backupNovelCategories = listOf(BackupCategory(name = "Novels", order = 0)),
            isLegacy = false,
        )

        val encoded = SyncCodec.encodeGzip(backup)
        val decoded = SyncCodec.decodeGzip(encoded)

        assertTrue(encoded.size > 2)
        assertArrayEquals(byteArrayOf(0x1f.toByte(), 0x8b.toByte()), encoded.copyOfRange(0, 2))
        assertEquals(backup.backupManga, decoded.backupManga)
        assertEquals("Novels", decoded.backupNovelCategories.single().name)
    }

    @Test
    fun `raw protobuf round trip is what SyncYomi uploads`() {
        val backup = Backup(
            backupManga = listOf(BackupManga(source = 2, url = "/manga", title = "Manga")),
            isLegacy = false,
        )

        val decoded = SyncCodec.decodeRaw(SyncCodec.encodeRaw(backup))

        assertEquals(backup.backupManga, decoded.backupManga)
    }
}
