package eu.kanade.tachiyomi.ui.download.library.domain

import eu.kanade.tachiyomi.ui.download.library.model.DownloadEntry

/** How far into the video the episode was left, or null when it isn't being resumed or its duration is unknown. */
internal fun DownloadEntry.videoProgress(duration: Long?): Float? =
    duration?.takeIf { started && !finished && it > 0 }?.let { (position.toFloat() / it).coerceIn(0f, 1f) }

internal fun DownloadEntry.chapterProgress(pageCount: Int?): Float? =
    pageCount?.takeIf { started && !finished && it > 0 }?.let {
        val currentPage = position.coerceAtMost(it - 1L) + 1
        currentPage.toFloat() / it
    }
