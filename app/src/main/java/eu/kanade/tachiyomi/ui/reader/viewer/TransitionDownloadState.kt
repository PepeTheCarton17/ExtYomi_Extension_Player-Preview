package eu.kanade.tachiyomi.ui.reader.viewer

import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
import tachiyomi.domain.entries.manga.model.Manga
import tachiyomi.source.local.entries.manga.isLocal

class TransitionDownloadState(
    val currChapterDownloaded: Boolean,
    val goingToChapterDownloaded: Boolean,
) {
    suspend fun checkDisk() {}
}

fun MangaDownloadManager.transitionDownloadState(
    transition: ChapterTransition,
    manga: Manga?,
): TransitionDownloadState? {
    if (manga == null) return null
    val goingToChapter = transition.to?.chapter.takeUnless { manga.isLocal() }
    return TransitionDownloadState(
        currChapterDownloaded = transition.from.pageLoader?.isLocal == true,
        goingToChapterDownloaded = manga.isLocal() ||
            goingToChapter?.let {
                isChapterDownloaded(
                    chapterName = it.name,
                    chapterScanlator = it.scanlator,
                    mangaTitle = manga.title,
                    sourceId = manga.source,
                )
            } ?: false,
    )
}
