package eu.kanade.tachiyomi.ui.download.library.data

import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.anime.KeptOriginalVideo
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.system.ImageUtil
import java.io.InputStream

/** The file inside an episode or chapter directory that the library shows and reads metadata from. */
internal data class DownloadedMediaFile(
    val videoUri: Uri?,
    val archiveUri: Uri?,
    val fileName: String,
    val filePath: String,
    val pageCount: Int?,
    val firstPageUri: Uri?,
)

private val VIDEO_EXTENSIONS = setOf("mp4", "mkv")

internal fun readAnimeFile(directory: UniFile): DownloadedMediaFile {
    val children = runCatching { directory.listFiles().orEmpty().toList() }.getOrDefault(emptyList())
    val video = children
        .filter { it.isFile && ("video" in it.type.orEmpty() || it.extension in VIDEO_EXTENSIONS) }
        .minByOrNull { KeptOriginalVideo.isKeptOriginal(it.name) }
    return DownloadedMediaFile(
        videoUri = video?.uri,
        archiveUri = null,
        fileName = video?.name ?: directory.name.orEmpty(),
        filePath = video?.displayablePath ?: directory.displayablePath,
        pageCount = null,
        firstPageUri = null,
    )
}

internal fun readChapterFile(entry: UniFile): DownloadedMediaFile {
    val isDirectory = entry.isDirectory
    val children = if (isDirectory) {
        runCatching { entry.listFiles().orEmpty().toList() }.getOrDefault(emptyList())
    } else {
        emptyList()
    }
    val archiveFile = entry.takeIf { !isDirectory && it.extension == "cbz" }
    val pageFiles = if (isDirectory) {
        children.filter { child ->
            child.isFile && ImageUtil.isImage(child.name.orEmpty()) { child.openInputStream() }
        }.sortedWith { first, second ->
            first.name.orEmpty().compareToCaseInsensitiveNaturalOrder(second.name.orEmpty())
        }
    } else {
        emptyList()
    }
    val firstPage = pageFiles.firstOrNull { it.nameWithoutExtension.isCoverPageName() }
        ?: pageFiles.firstOrNull { page ->
            page.extension == "webp" && page.openInputStream().use(::isLandscapeWebp)
        }
        ?: pageFiles.getOrNull(2)
        ?: pageFiles.firstOrNull()
    return DownloadedMediaFile(
        videoUri = null,
        archiveUri = archiveFile?.uri,
        fileName = entry.name.orEmpty(),
        filePath = entry.displayablePath,
        pageCount = pageFiles.size.takeIf { it > 0 },
        firstPageUri = firstPage?.uri,
    )
}

private fun String?.isCoverPageName(): Boolean = this?.lowercase() in setOf("cover", "frontcover", "front-cover")

internal fun isLandscapeWebp(input: InputStream): Boolean {
    val header = ByteArray(30)
    var offset = 0
    while (offset < header.size) {
        val count = input.read(header, offset, header.size - offset)
        if (count <= 0) return false
        offset += count
    }
    if (!header.copyOfRange(
            0,
            4,
        ).contentEquals(byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte())) ||
        !header.copyOfRange(8, 16).contentEquals("WEBPVP8 ".toByteArray())
    ) {
        return false
    }
    val width = (header[26].toInt() and 0xFF) or ((header[27].toInt() and 0x3F) shl 8)
    val height = (header[28].toInt() and 0xFF) or ((header[29].toInt() and 0x3F) shl 8)
    return width > height * 1.15
}
