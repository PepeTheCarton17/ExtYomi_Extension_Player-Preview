package eu.kanade.tachiyomi.util.devicesync

import kotlin.math.abs

/**
 * Conflict rules shared by both devices:
 * - progress is monotonic (a chapter seen/bookmarked on either device stays seen/bookmarked),
 * - favorites and tombstones are last-write-wins by logical revision, then wall-clock time,
 * - categories are per-name last-write-wins by revision. Ties break by author, then member count,
 *   then add over delete so a stale removal can never erase an existing folder with content,
 * - filters are last-write-wins by key.
 */
object DeviceSyncMerge {

    private val entryOrder = compareBy<DeviceSyncEntry> { it.revision }
        .thenBy { it.updatedAt }
        .thenBy { it.author }

    fun merge(current: DeviceSyncSnapshot?, incoming: DeviceSyncSnapshot): DeviceSyncSnapshot {
        val entries = LinkedHashMap<String, DeviceSyncEntry>()
        current?.entries?.forEach { entries[it.key] = it }
        incoming.entries.forEach { entry ->
            val old = entries[entry.key]
            entries[entry.key] = if (old == null) entry else mergeEntry(old, entry)
        }

        val filters = LinkedHashMap<String, DeviceSyncFilter>()
        current?.filters?.forEach { filters[it.key] = it }
        incoming.filters.forEach { filter ->
            val old = filters[filter.key]
            filters[filter.key] = if (old == null || filter.updatedAt >= old.updatedAt) filter else old
        }

        val categoryStates = LinkedHashMap<String, DeviceSyncCategoryState>()
        current?.categoryStates?.forEach { categoryStates[categoryKey(it.kind, it.name)] = it }
        incoming.categoryStates.forEach { state ->
            val key = categoryKey(state.kind, state.name)
            val old = categoryStates[key]
            categoryStates[key] = if (old == null) state else mergeCategoryState(old, state)
        }

        return DeviceSyncSnapshot(
            deviceId = current?.deviceId ?: incoming.deviceId,
            generatedAt = maxOf(current?.generatedAt ?: 0L, incoming.generatedAt),
            revision = maxOf(current?.revision ?: 0L, incoming.revision),
            entries = entries.values.toList().sortedBy { it.key },
            filters = filters.values.toList().sortedBy { it.key },
            categoryStates = categoryStates.values.toList().sortedBy { categoryKey(it.kind, it.name) },
        )
    }

    fun mergeEntry(current: DeviceSyncEntry, incoming: DeviceSyncEntry): DeviceSyncEntry {
        val winner = if (entryOrder.compare(current, incoming) > 0) current else incoming
        val chapters = LinkedHashMap<String, DeviceSyncChapter>()
        current.chapters.forEach { chapters[it.itemKey] = it }
        incoming.chapters.forEach { chapter ->
            val old = chapters[chapter.itemKey]
            chapters[chapter.itemKey] = if (old == null) chapter else mergeChapter(old, chapter)
        }

        val versions = LinkedHashMap<String, Long>()
        val authors = LinkedHashMap<String, String>()
        val counts = LinkedHashMap<String, Int>()
        current.categoryVersions.forEach { (name, version) ->
            versions[name] = version
            authors[name] = current.categoryAuthors[name].orEmpty()
            counts[name] = current.categoryCounts[name] ?: 0
        }
        incoming.categoryVersions.forEach { (name, version) ->
            val oldVersion = versions[name] ?: 0L
            val oldAuthor = authors[name].orEmpty()
            val oldCount = counts[name] ?: 0
            val newAuthor = incoming.categoryAuthors[name].orEmpty()
            val newCount = incoming.categoryCounts[name] ?: 0
            val incomingWins = when {
                abs(version) != abs(oldVersion) -> abs(version) > abs(oldVersion)
                newAuthor != oldAuthor -> newAuthor > oldAuthor
                newCount != oldCount -> newCount > oldCount
                // Exact tie: adding wins so a repeated stale delete cannot erase data.
                else -> version > 0L && oldVersion < 0L
            }
            if (incomingWins) {
                versions[name] = version
                authors[name] = newAuthor
                counts[name] = newCount
            }
        }

        return winner.copy(
            revision = maxOf(current.revision, incoming.revision),
            author = winner.author,
            // A deleted entry is a tombstone: it must not keep an older favorite state.
            favorite = !winner.deleted && winner.favorite,
            dateAdded = listOf(current.dateAdded, incoming.dateAdded)
                .firstOrNull { it > 0L } ?: 0L,
            lastUpdate = maxOf(current.lastUpdate, incoming.lastUpdate),
            updatedAt = maxOf(current.updatedAt, incoming.updatedAt),
            // A category is present only when its newest logical revision is an add.
            categories = versions.filterValues { it > 0L }.keys.toList().sorted(),
            categoryVersions = versions,
            categoryAuthors = authors,
            categoryCounts = counts,
            chapters = chapters.values.toList().sortedBy { it.itemKey },
        )
    }

    fun mergeCategoryState(
        current: DeviceSyncCategoryState,
        incoming: DeviceSyncCategoryState,
    ): DeviceSyncCategoryState = if (incoming.winsOver(current)) incoming else current

    private fun mergeChapter(
        current: DeviceSyncChapter,
        incoming: DeviceSyncChapter,
    ): DeviceSyncChapter {
        val newer = incoming.updatedAt >= current.updatedAt
        return DeviceSyncChapter(
            url = current.url.ifBlank { incoming.url },
            name = listOf(current.name, incoming.name).firstOrNull { it.isNotBlank() }.orEmpty(),
            seen = current.seen || incoming.seen,
            bookmark = current.bookmark || incoming.bookmark,
            fillermark = current.fillermark || incoming.fillermark,
            count = maxOf(current.count, incoming.count),
            scanlator = if (newer && incoming.scanlator.isNotBlank()) incoming.scanlator else current.scanlator,
            position = maxOf(current.position, incoming.position),
            readAt = maxOf(current.readAt, incoming.readAt),
            dateFetch = maxOf(current.dateFetch, incoming.dateFetch),
            dateUpload = maxOf(current.dateUpload, incoming.dateUpload),
            updatedAt = maxOf(current.updatedAt, incoming.updatedAt),
            // Order/number are authoritative per-generation state. Accept from a newer event, or only
            // to fill missing legacy values; never let a late/out-of-order event invert the list.
            sourceOrder = when {
                incoming.sourceOrder < 0L -> current.sourceOrder
                current.sourceOrder < 0L || newer -> incoming.sourceOrder
                else -> current.sourceOrder
            },
            episodeNumber = when {
                incoming.episodeNumber < 0.0 -> current.episodeNumber
                current.episodeNumber < 0.0 || newer -> incoming.episodeNumber
                else -> current.episodeNumber
            },
            totalSeconds = maxOf(current.totalSeconds, incoming.totalSeconds),
        )
    }
}
