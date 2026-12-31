package eu.kanade.tachiyomi.ui.download.library.data

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadProvider
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.items.episode.model.Episode

/**
 * Builds the video of a downloaded episode from the same file the downloads screen shows,
 * respecting the kept original convention of ExtYomi.
 */
internal fun buildDownloadedVideo(
    provider: AnimeDownloadProvider,
    source: AnimeSource,
    anime: Anime,
    episode: Episode,
): Video? {
    val dir = provider.findEpisodeDir(episode.name, episode.scanlator, episode.url, anime.title, source)
        ?: return null
    val media = readAnimeFile(dir)
    val uri = media.videoUri ?: return null
    return Video(
        videoUrl = uri.toString(),
        videoTitle = AnimeDownloadManager.DOWNLOADED_VIDEO_TITLE_PREFIX + uri.toString(),
        initialized = true,
    ).apply { status = Video.State.READY }
}
