package eu.kanade.tachiyomi.source.manga

object DownloadedSourceIds {
    const val MANGA = 3L
    const val NOVEL = 4L
    const val ANIME = 5L
    const val DOWNLOADED_URL_PREFIX = "downloaded://entry/"

    fun isDownloadedMangaSource(id: Long) = id == MANGA || id == NOVEL
    fun isDownloadedAnimeSource(id: Long) = id == ANIME
    fun parseDownloadedEntryId(url: String): Long? =
        url.removePrefix(DOWNLOADED_URL_PREFIX).toLongOrNull()?.takeIf { url.startsWith(DOWNLOADED_URL_PREFIX) }
}
