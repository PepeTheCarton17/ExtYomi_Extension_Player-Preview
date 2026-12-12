package eu.kanade.tachiyomi.data.sync.models

/**
 * Events that can start an automatic cloud sync.
 *
 * The order of [asBooleanArray] is part of the persisted format. Append new flags at the end and
 * keep [fromBooleanArray] in sync with it.
 */
data class SyncTriggerOptions(
    val syncOnChapterRead: Boolean = false,
    val syncOnChapterOpen: Boolean = false,
    val syncOnAppStart: Boolean = false,
    val syncOnAppResume: Boolean = false,
    val syncOnEpisodeSeen: Boolean = false,
    val syncOnEpisodeOpen: Boolean = false,
) {
    fun asBooleanArray() = booleanArrayOf(
        syncOnChapterRead,
        syncOnChapterOpen,
        syncOnAppStart,
        syncOnAppResume,
        syncOnEpisodeSeen,
        syncOnEpisodeOpen,
    )

    fun anyEnabled() = syncOnChapterRead ||
        syncOnChapterOpen ||
        syncOnAppStart ||
        syncOnAppResume ||
        syncOnEpisodeSeen ||
        syncOnEpisodeOpen

    companion object {
        fun fromBooleanArray(array: BooleanArray) = SyncTriggerOptions(
            syncOnChapterRead = array.flag(0),
            syncOnChapterOpen = array.flag(1),
            syncOnAppStart = array.flag(2),
            syncOnAppResume = array.flag(3),
            syncOnEpisodeSeen = array.flag(4),
            syncOnEpisodeOpen = array.flag(5),
        )
    }
}

private fun BooleanArray.flag(index: Int): Boolean = index in indices && this[index]
