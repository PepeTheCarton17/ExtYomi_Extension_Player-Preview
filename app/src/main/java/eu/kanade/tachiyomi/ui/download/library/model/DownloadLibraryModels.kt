package eu.kanade.tachiyomi.ui.download.library.model

import android.net.Uri
import androidx.compose.runtime.Immutable

enum class DownloadMediaKind {
    ANIME,
    MANGA,
    NOVEL,
    ;

    val isAnime: Boolean get() = this == ANIME
}

@Immutable
data class DownloadTitle(
    val id: Long,
    val kind: DownloadMediaKind,
    val title: String,
    val sourceId: Long,
    val sourceName: String,
    val inLibrary: Boolean,
    val cover: Any,
    val backdrop: Any? = null,
    val count: Int,
    val bytes: Long,
    val latestModifiedAt: Long = 0L,
)

@Immutable
data class DownloadEntry(
    val id: Long,
    val sourceOrder: Long,
    val name: String,
    val scanlator: String?,
    val finished: Boolean,
    val bookmarked: Boolean,
    val position: Long,
    val total: Long,
    val number: Double?,
    val bytes: Long,
    val modifiedAt: Long,
    val previewUrl: String?,
    val filePath: String,
    val fileName: String,
    /** Size of the original video kept next to a converted episode, if there is one. */
    val keptOriginalBytes: Long? = null,
    /** The playable video of a downloaded episode, if one was found. */
    val videoUri: Uri? = null,
    /** The downloaded CBZ archive of a chapter, if it was saved as one. */
    val archiveUri: Uri? = null,
    /** Number of images of a chapter stored as a directory, when it was scanned. */
    val pageCount: Int? = null,
    /** First page image of a chapter stored as a directory, used as its thumbnail. */
    val firstPageUri: Uri? = null,
) {
    val started: Boolean get() = position > 0L
}

@Immutable
data class DownloadTitleDetails(
    val title: DownloadTitle,
    val entries: List<DownloadEntry>,
    val description: String?,
    val genres: List<String>,
)

data class DownloadCatalog(
    val titles: Map<DownloadMediaKind, List<DownloadTitle>>,
    val volume: DownloadVolume?,
)

data class DownloadVolume(
    val path: String,
    val availableBytes: Long?,
    val totalBytes: Long?,
)

sealed interface DownloadLibraryState {
    data object Loading : DownloadLibraryState
    data object Failed : DownloadLibraryState
    data class Ready(val catalog: DownloadCatalog) : DownloadLibraryState
}

sealed interface DownloadDetailsState {
    data object Loading : DownloadDetailsState
    data object Failed : DownloadDetailsState
    data class Ready(val details: DownloadTitleDetails?) : DownloadDetailsState
}
