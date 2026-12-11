package eu.kanade.tachiyomi.ui.home

import tachiyomi.domain.items.episode.model.Episode

/** Episode chosen by the Home hero and the start position to resume it from. */
internal data class HeroEpisodeChoice(
    val episodeId: Long,
    val startSeconds: Long,
)

/**
 * Pure episode choice used by the hero after the episode list (and, for ongoing anime, the source
 * refresh) has been resolved.
 *
 * - An unfinished last-watched episode resumes where the user left it.
 * - A finished one advances to the next episode.
 * - With no usable history, ongoing anime use the newest available episode and finished anime start
 *   from the first one.
 *
 * [episodes] must be sorted in watch order (episode number, then source order).
 */
internal fun chooseHeroEpisode(
    episodes: List<Episode>,
    lastHistoryEpisodeId: Long?,
    ongoing: Boolean,
): HeroEpisodeChoice? {
    if (episodes.isEmpty()) return null
    val last = lastHistoryEpisodeId?.let { id -> episodes.firstOrNull { it.id == id } }
    if (last != null && !last.seen) {
        return HeroEpisodeChoice(
            episodeId = last.id,
            startSeconds = (last.lastSecondSeen / 1_000L).coerceAtLeast(0),
        )
    }
    if (last != null && last.seen) {
        episodes.getOrNull(episodes.indexOf(last) + 1)?.let { next ->
            return HeroEpisodeChoice(next.id, 0)
        }
    }
    val chosen = if (ongoing) episodes.last() else episodes.first()
    return HeroEpisodeChoice(
        episodeId = chosen.id,
        startSeconds = if (chosen.seen) 0 else (chosen.lastSecondSeen / 1_000L).coerceAtLeast(0),
    )
}
