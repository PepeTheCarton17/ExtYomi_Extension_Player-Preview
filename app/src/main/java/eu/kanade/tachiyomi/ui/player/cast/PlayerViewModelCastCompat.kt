package eu.kanade.tachiyomi.ui.player.cast

import eu.kanade.tachiyomi.ui.player.PlayerViewModel

/**
 * Compatibility bridge for the cast core ported from Animetail. These methods belong on
 * [PlayerViewModel] and will be added as members by the UI integration; while they are missing
 * these extensions keep the cast core compiling and preserve the same call sites.
 */
fun PlayerViewModel.resumeFromCast() {
    val lastPosition = pos.value
    if (lastPosition > 0) {
        seekTo(lastPosition.toInt())
    }
}

/**
 * Updates the phone's playback position from the cast device. Progress is only saved for the
 * episode the phone has loaded; [castEpisodeId] identifies the episode playing on the device.
 */
fun PlayerViewModel.updateCastProgress(position: Float, castDuration: Float, castEpisodeId: Long?) {
    if (castEpisodeId != null && castEpisodeId != currentEpisode.value?.id) return
    updatePlayBackPos(position)
}
