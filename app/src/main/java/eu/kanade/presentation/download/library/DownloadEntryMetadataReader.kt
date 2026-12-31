package eu.kanade.presentation.download.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import eu.kanade.tachiyomi.ui.download.library.data.DownloadedVideoMetadata
import eu.kanade.tachiyomi.ui.download.library.model.DownloadEntry

/** Reads what the disk knows about a downloaded file. The reads are slow and cached by whoever provides them. */
class DownloadEntryMetadataReader(
    val readDuration: suspend (DownloadEntry) -> Long?,
    val readVideoMetadata: suspend (DownloadEntry) -> DownloadedVideoMetadata?,
    val readChapterPageCount: suspend (DownloadEntry) -> Int?,
    val readThumbnail: suspend (DownloadEntry) -> String?,
    val getCachedThumbnail: (DownloadEntry) -> String?,
)

@Composable
internal fun rememberEntryDuration(
    entry: DownloadEntry,
    anime: Boolean,
    reader: DownloadEntryMetadataReader,
): State<Long?> {
    val fallback = entry.total.takeIf { anime && it > 0L }
    val key = remember(entry.id, entry.videoUri, entry.modifiedAt, anime, fallback) {
        Triple(entry.id, entry.videoUri, entry.modifiedAt) to fallback
    }
    return produceState(fallback, key) {
        value = if (anime) entry.videoUri?.let { reader.readDuration(entry) } ?: fallback else null
    }
}

@Composable
internal fun rememberEntryVideoMetadata(
    entry: DownloadEntry,
    anime: Boolean,
    reader: DownloadEntryMetadataReader,
): State<DownloadedVideoMetadata?> {
    val key = remember(entry.id, entry.videoUri, entry.modifiedAt, anime) {
        Triple(entry.id, entry.videoUri, entry.modifiedAt)
    }
    return produceState(null, key) {
        value = if (anime) entry.videoUri?.let { reader.readVideoMetadata(entry) } else null
    }
}

@Composable
internal fun rememberEntryChapterPageCount(
    entry: DownloadEntry,
    anime: Boolean,
    reader: DownloadEntryMetadataReader,
): State<Int?> {
    val key = remember(entry.id, entry.archiveUri, entry.pageCount, anime) {
        Triple(entry.id, entry.archiveUri, entry.pageCount)
    }
    return produceState(entry.pageCount, key) {
        value = entry.pageCount ?: if (!anime) entry.archiveUri?.let { reader.readChapterPageCount(entry) } else null
    }
}

@Composable
internal fun rememberEntryThumbnail(
    entry: DownloadEntry,
    reader: DownloadEntryMetadataReader,
): State<String?> {
    val cached = remember(
        entry.id,
        entry.firstPageUri,
        entry.videoUri,
        entry.archiveUri,
        entry.modifiedAt,
    ) {
        reader.getCachedThumbnail(entry)
    }
    val key = remember(entry.id, entry.videoUri, entry.archiveUri, entry.modifiedAt, cached) {
        Triple(entry.id, entry.videoUri ?: entry.archiveUri, entry.modifiedAt) to cached
    }
    return produceState(cached, key) {
        value = cached ?: reader.readThumbnail(entry)
    }
}
