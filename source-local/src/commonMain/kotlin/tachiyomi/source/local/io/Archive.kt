package tachiyomi.source.local.io

import com.hippo.unifile.UniFile
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.storage.nameWithoutExtension

object ArchiveAnime {

    private val SUPPORTED_ARCHIVE_TYPES = listOf("avi", "flv", "mkv", "mov", "mp4", "webm", "wmv", "torrent", "avif")

    // These names are used for the anime cover/backdrop/thumbnail, not for episodes.
    private val NON_EPISODE_AVIF_NAMES = setOf("cover", "background", "thumbnail")

    fun isSupported(file: UniFile): Boolean = with(file) {
        val extension = file.extension?.lowercase() ?: return false
        if (extension == "avif") {
            return file.nameWithoutExtension?.lowercase()?.let { it !in NON_EPISODE_AVIF_NAMES } ?: true
        }
        return extension in SUPPORTED_ARCHIVE_TYPES
    }
}

object ArchiveManga {

    private val SUPPORTED_ARCHIVE_TYPES = listOf("zip", "cbz", "rar", "cbr", "7z", "cb7", "tar", "cbt")

    fun isSupported(file: UniFile): Boolean {
        return file.extension?.lowercase() in SUPPORTED_ARCHIVE_TYPES
    }
}
