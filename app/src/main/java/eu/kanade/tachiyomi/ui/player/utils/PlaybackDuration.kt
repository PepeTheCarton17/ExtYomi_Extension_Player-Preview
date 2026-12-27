package eu.kanade.tachiyomi.ui.player.utils

/**
 * Episode durations from the database are stored in milliseconds. Player and AniSkip APIs work in
 * whole seconds, so convert once here instead of passing the millisecond value around.
 */
fun episodeDurationSecondsFromMillis(totalSecondsMilliseconds: Long): Int {
    if (totalSecondsMilliseconds <= 0L) return 0
    return (totalSecondsMilliseconds / 1000L).toInt()
}
