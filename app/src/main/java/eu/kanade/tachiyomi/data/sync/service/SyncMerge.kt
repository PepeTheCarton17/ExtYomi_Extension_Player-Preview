package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeSource
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtension
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionRepos
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences

/**
 * Pure merge rules for the cloud sync.
 *
 * The service works with two backups: the one built from this device and the one downloaded from
 * the remote. Entries are matched by source + url (not by title/author, which change), the newest
 * version wins, and chapter/episode progress is merged when neither side has a version.
 *
 * Category orders are local to each backup. They are re-numbered after merging and every entry
 * category reference is translated by category *name*, which is what makes the manga, anime and
 * novel category spaces safe to merge independently.
 */
object SyncMerge {

    fun merge(local: Backup, remote: Backup): Backup {
        val mangaCategories = mergeCategories(local.backupCategories, remote.backupCategories)
        val novelCategories = mergeCategories(local.backupNovelCategories, remote.backupNovelCategories)
        val animeCategories = mergeCategories(local.backupAnimeCategories, remote.backupAnimeCategories)

        return Backup(
            backupManga = mergeMangas(
                local = local.backupManga,
                remote = remote.backupManga,
                localCategories = local.backupCategories,
                remoteCategories = remote.backupCategories,
                mergedCategories = mangaCategories,
                localNovelCategories = local.backupNovelCategories,
                remoteNovelCategories = remote.backupNovelCategories,
                mergedNovelCategories = novelCategories,
            ),
            backupCategories = mangaCategories,
            backupNovelCategories = novelCategories,
            backupSources = mergeSources(local.backupSources, remote.backupSources),
            backupPreferences = mergePreferences(local.backupPreferences, remote.backupPreferences),
            backupSourcePreferences = mergeSourcePreferences(
                local.backupSourcePreferences,
                remote.backupSourcePreferences,
            ),
            backupMangaExtensionRepo = mergeExtensionRepos(
                local.backupMangaExtensionRepo,
                remote.backupMangaExtensionRepo,
            ),
            isLegacy = false,
            backupAnime = mergeAnimes(
                local = local.backupAnime,
                remote = remote.backupAnime,
                localCategories = local.backupAnimeCategories,
                remoteCategories = remote.backupAnimeCategories,
                mergedCategories = animeCategories,
            ),
            backupAnimeCategories = animeCategories,
            backupAnimeSources = mergeAnimeSources(local.backupAnimeSources, remote.backupAnimeSources),
            backupExtensions = mergeExtensions(local.backupExtensions, remote.backupExtensions),
            backupAnimeExtensionRepo = mergeExtensionRepos(
                local.backupAnimeExtensionRepo,
                remote.backupAnimeExtensionRepo,
            ),
            backupCustomButton = mergeCustomButtons(local.backupCustomButton, remote.backupCustomButton),
        )
    }

    /**
     * Whether restoring [merged] would actually change something compared with [local].
     *
     * Category order is deliberately ignored: it is re-numbered by [merge] and the restore maps
     * categories by name. Comparing a stable signature avoids scheduling a restore after every
     * sync when both sides already agree.
     */
    fun hasChanges(local: Backup, merged: Backup): Boolean = signature(local) != signature(merged)

    private fun mergeCategories(
        local: List<BackupCategory>,
        remote: List<BackupCategory>,
    ): List<BackupCategory> {
        if (local.isEmpty()) return renumberCategories(remote)
        if (remote.isEmpty()) return renumberCategories(local)

        val byName = LinkedHashMap<String, BackupCategory>()
        local.forEach { byName[it.name] = it }
        remote.forEach { category -> if (!byName.containsKey(category.name)) byName[category.name] = category }

        return renumberCategories(byName.values.toList())
    }

    /**
     * Category order values are only meaningful inside one backup. Two independent libraries can
     * both have a category with order 0, so the merged list must get fresh, unique orders before
     * entry references are translated.
     */
    private fun renumberCategories(categories: List<BackupCategory>): List<BackupCategory> {
        return categories
            .sortedWith(compareBy({ it.order }, { it.name }))
            .mapIndexed { index, category ->
                BackupCategory(
                    name = category.name,
                    order = index.toLong(),
                    id = category.id,
                    flags = category.flags,
                )
            }
    }

    private fun mergeMangas(
        local: List<BackupManga>,
        remote: List<BackupManga>,
        localCategories: List<BackupCategory>,
        remoteCategories: List<BackupCategory>,
        mergedCategories: List<BackupCategory>,
        localNovelCategories: List<BackupCategory>,
        remoteNovelCategories: List<BackupCategory>,
        mergedNovelCategories: List<BackupCategory>,
    ): List<BackupManga> {
        val localMap = local.associateBy(::mangaKey)
        val remoteMap = remote.associateBy(::mangaKey)
        val keys = LinkedHashSet<String>().apply {
            addAll(localMap.keys)
            addAll(remoteMap.keys)
        }

        return keys.mapNotNull { key ->
            val localManga = localMap[key]
            val remoteManga = remoteMap[key]

            val merged = when {
                localManga == null -> remoteManga!!.copy(
                    chapters = mergeChapters(emptyList(), remoteManga.chapters),
                )
                remoteManga == null -> localManga!!.copy(
                    chapters = mergeChapters(localManga.chapters, emptyList()),
                )
                else -> {
                    val localEntry = localManga!!
                    val remoteEntry = remoteManga!!
                    val useLocal = isNewer(localEntry, remoteEntry)
                    val base = if (useLocal) localEntry else remoteEntry
                    base.copy(chapters = mergeChapters(localEntry.chapters, remoteEntry.chapters))
                }
            }

            val useLocal = when {
                localManga == null -> false
                remoteManga == null -> true
                else -> isNewer(localManga!!, remoteManga!!)
            }

            merged.copy(
                categories = remapCategories(
                    orders = merged.categories,
                    sourceCategories = if (useLocal) localCategories else remoteCategories,
                    mergedCategories = mergedCategories,
                ),
                novelCategories = remapCategories(
                    orders = merged.novelCategories,
                    sourceCategories = if (useLocal) localNovelCategories else remoteNovelCategories,
                    mergedCategories = mergedNovelCategories,
                ),
            )
        }
    }

    private fun mergeAnimes(
        local: List<BackupAnime>,
        remote: List<BackupAnime>,
        localCategories: List<BackupCategory>,
        remoteCategories: List<BackupCategory>,
        mergedCategories: List<BackupCategory>,
    ): List<BackupAnime> {
        val localMap = local.associateBy(::animeKey)
        val remoteMap = remote.associateBy(::animeKey)
        val keys = LinkedHashSet<String>().apply {
            addAll(localMap.keys)
            addAll(remoteMap.keys)
        }

        return keys.mapNotNull { key ->
            val localAnime = localMap[key]
            val remoteAnime = remoteMap[key]

            val merged = when {
                localAnime == null -> remoteAnime!!.copy(
                    episodes = mergeEpisodes(emptyList(), remoteAnime.episodes),
                )
                remoteAnime == null -> localAnime!!.copy(
                    episodes = mergeEpisodes(localAnime.episodes, emptyList()),
                )
                else -> {
                    val localEntry = localAnime!!
                    val remoteEntry = remoteAnime!!
                    val useLocal = isNewer(localEntry, remoteEntry)
                    val base = if (useLocal) localEntry else remoteEntry
                    base.copy(episodes = mergeEpisodes(localEntry.episodes, remoteEntry.episodes))
                }
            }

            val useLocal = when {
                localAnime == null -> false
                remoteAnime == null -> true
                else -> isNewer(localAnime!!, remoteAnime!!)
            }

            merged.copy(
                categories = remapCategories(
                    orders = merged.categories,
                    sourceCategories = if (useLocal) localCategories else remoteCategories,
                    mergedCategories = mergedCategories,
                ),
            )
        }
    }

    private fun remapCategories(
        orders: List<Long>,
        sourceCategories: List<BackupCategory>,
        mergedCategories: List<BackupCategory>,
    ): List<Long> {
        if (orders.isEmpty() || sourceCategories.isEmpty()) return emptyList()

        val nameByOrder = sourceCategories.associate { it.order to it.name }
        val orderByName = mergedCategories.associate { it.name to it.order }

        return orders
            .mapNotNull { order -> nameByOrder[order]?.let { name -> orderByName[name] } }
            .distinct()
    }

    private fun mergeChapters(
        local: List<BackupChapter>,
        remote: List<BackupChapter>,
    ): List<BackupChapter> {
        val localMap = local.associateBy(::chapterKey)
        val remoteMap = remote.associateBy(::chapterKey)
        val keys = LinkedHashSet<String>().apply {
            addAll(localMap.keys)
            addAll(remoteMap.keys)
        }

        return keys.mapNotNull { key ->
            val localChapter = localMap[key]
            val remoteChapter = remoteMap[key]
            if (localChapter != null && remoteChapter != null) {
                when {
                    localChapter.version != remoteChapter.version ->
                        if (localChapter.version > remoteChapter.version) localChapter else remoteChapter
                    localChapter.version > 0 -> localChapter
                    else -> localChapter.copy(
                        read = localChapter.read || remoteChapter.read,
                        bookmark = localChapter.bookmark || remoteChapter.bookmark,
                        lastPageRead = maxOf(localChapter.lastPageRead, remoteChapter.lastPageRead),
                        readCount = maxOf(localChapter.readCount, remoteChapter.readCount),
                        lastModifiedAt = maxOf(localChapter.lastModifiedAt, remoteChapter.lastModifiedAt),
                    )
                }
            } else {
                localChapter ?: remoteChapter
            }
        }
    }

    private fun mergeEpisodes(
        local: List<BackupEpisode>,
        remote: List<BackupEpisode>,
    ): List<BackupEpisode> {
        val localMap = local.associateBy(::episodeKey)
        val remoteMap = remote.associateBy(::episodeKey)
        val keys = LinkedHashSet<String>().apply {
            addAll(localMap.keys)
            addAll(remoteMap.keys)
        }

        return keys.mapNotNull { key ->
            val localEpisode = localMap[key]
            val remoteEpisode = remoteMap[key]
            if (localEpisode != null && remoteEpisode != null) {
                when {
                    localEpisode.version != remoteEpisode.version ->
                        if (localEpisode.version > remoteEpisode.version) localEpisode else remoteEpisode
                    localEpisode.version > 0 -> localEpisode
                    else -> localEpisode.copy(
                        seen = localEpisode.seen || remoteEpisode.seen,
                        bookmark = localEpisode.bookmark || remoteEpisode.bookmark,
                        lastSecondSeen = maxOf(localEpisode.lastSecondSeen, remoteEpisode.lastSecondSeen),
                        watchCount = maxOf(localEpisode.watchCount, remoteEpisode.watchCount),
                        fillermark = localEpisode.fillermark || remoteEpisode.fillermark,
                        lastModifiedAt = maxOf(localEpisode.lastModifiedAt, remoteEpisode.lastModifiedAt),
                    )
                }
            } else {
                localEpisode ?: remoteEpisode
            }
        }
    }

    private fun mergeSources(
        local: List<BackupSource>,
        remote: List<BackupSource>,
    ): List<BackupSource> {
        val bySourceId = LinkedHashMap<Long, BackupSource>()
        local.forEach { bySourceId[it.sourceId] = it }
        remote.forEach { source -> if (!bySourceId.containsKey(source.sourceId)) bySourceId[source.sourceId] = source }
        return bySourceId.values.toList()
    }

    private fun mergeAnimeSources(
        local: List<BackupAnimeSource>,
        remote: List<BackupAnimeSource>,
    ): List<BackupAnimeSource> {
        val bySourceId = LinkedHashMap<Long, BackupAnimeSource>()
        local.forEach { bySourceId[it.sourceId] = it }
        remote.forEach { source -> if (!bySourceId.containsKey(source.sourceId)) bySourceId[source.sourceId] = source }
        return bySourceId.values.toList()
    }

    private fun mergePreferences(
        local: List<BackupPreference>,
        remote: List<BackupPreference>,
    ): List<BackupPreference> {
        val byKey = LinkedHashMap<String, BackupPreference>()
        local.forEach { byKey[it.key] = it }
        remote.forEach { preference ->
            if (!byKey.containsKey(preference.key)) byKey[preference.key] = preference
        }
        return byKey.values.toList()
    }

    private fun mergeSourcePreferences(
        local: List<BackupSourcePreferences>,
        remote: List<BackupSourcePreferences>,
    ): List<BackupSourcePreferences> {
        val localMap = local.associateBy { it.sourceKey }
        val remoteMap = remote.associateBy { it.sourceKey }
        val keys = LinkedHashSet<String>().apply {
            addAll(localMap.keys)
            addAll(remoteMap.keys)
        }

        return keys.map { key ->
            val localPreferences = localMap[key]
            val remotePreferences = remoteMap[key]
            when {
                localPreferences == null -> remotePreferences!!
                remotePreferences == null -> localPreferences!!
                else -> BackupSourcePreferences(
                    sourceKey = key,
                    prefs = mergePreferences(localPreferences!!.prefs, remotePreferences!!.prefs),
                )
            }
        }
    }

    private fun mergeExtensionRepos(
        local: List<BackupExtensionRepos>,
        remote: List<BackupExtensionRepos>,
    ): List<BackupExtensionRepos> {
        val byUrl = LinkedHashMap<String, BackupExtensionRepos>()
        local.forEach { byUrl[it.baseUrl] = it }
        remote.forEach { repo -> if (!byUrl.containsKey(repo.baseUrl)) byUrl[repo.baseUrl] = repo }
        return byUrl.values.toList()
    }

    private fun mergeExtensions(
        local: List<BackupExtension>,
        remote: List<BackupExtension>,
    ): List<BackupExtension> {
        val byPackage = LinkedHashMap<String, BackupExtension>()
        local.forEach { byPackage[it.pkgName] = it }
        remote.forEach { extension ->
            if (!byPackage.containsKey(extension.pkgName)) byPackage[extension.pkgName] = extension
        }
        return byPackage.values.toList()
    }

    private fun mergeCustomButtons(
        local: List<BackupCustomButtons>,
        remote: List<BackupCustomButtons>,
    ): List<BackupCustomButtons> {
        val byName = LinkedHashMap<String, BackupCustomButtons>()
        local.forEach { byName[it.name] = it }
        remote.forEach { button -> if (!byName.containsKey(button.name)) byName[button.name] = button }
        return byName.values.toList()
    }

    private fun isNewer(local: BackupManga, remote: BackupManga): Boolean {
        if (local.version != remote.version) return local.version > remote.version
        if (local.lastModifiedAt != remote.lastModifiedAt) return local.lastModifiedAt > remote.lastModifiedAt
        return (local.favoriteModifiedAt ?: 0L) >= (remote.favoriteModifiedAt ?: 0L)
    }

    private fun isNewer(local: BackupAnime, remote: BackupAnime): Boolean {
        if (local.version != remote.version) return local.version > remote.version
        if (local.lastModifiedAt != remote.lastModifiedAt) return local.lastModifiedAt > remote.lastModifiedAt
        return (local.favoriteModifiedAt ?: 0L) >= (remote.favoriteModifiedAt ?: 0L)
    }

    private fun mangaKey(manga: BackupManga): String {
        return "${manga.source}\u0000${manga.url.ifBlank { manga.title.lowercase().trim() }}"
    }

    private fun animeKey(anime: BackupAnime): String {
        return "${anime.source}\u0000${anime.url.ifBlank { anime.title.lowercase().trim() }}"
    }

    private fun chapterKey(chapter: BackupChapter): String {
        return chapter.url.ifBlank { "${chapter.name}\u0000${chapter.chapterNumber}" }
    }

    private fun episodeKey(episode: BackupEpisode): String {
        return episode.url.ifBlank { "${episode.name}\u0000${episode.episodeNumber}" }
    }

    private fun signature(backup: Backup): String = buildString {
        val mangaCategoryNames = backup.backupCategories.associate { it.order to it.name }
        val novelCategoryNames = backup.backupNovelCategories.associate { it.order to it.name }
        val animeCategoryNames = backup.backupAnimeCategories.associate { it.order to it.name }

        append("manga\u0001")
        backup.backupManga.sortedBy(::mangaKey).forEach { manga ->
            append(mangaKey(manga)).append('\u0002')
            append(manga.version).append('\u0002')
            append(manga.viewer).append('\u0002')
            append(manga.viewer_flags ?: 0).append('\u0002')
            append(manga.chapterFlags).append('\u0002')
            append(manga.updateStrategy).append('\u0002')
            append(manga.excludedScanlators.sorted().joinToString(",")).append('\u0002')
            append(
                manga.categories.mapNotNull { mangaCategoryNames[it] }.sorted().joinToString(","),
            ).append('\u0002')
            append(
                manga.novelCategories.mapNotNull { novelCategoryNames[it] }.sorted().joinToString(","),
            ).append('\u0002')

            manga.chapters.sortedBy(::chapterKey).forEach { chapter ->
                append(chapterKey(chapter)).append('\u0003')
                append(chapter.name).append('\u0003')
                append(chapter.scanlator).append('\u0003')
                append(chapter.version).append('\u0003')
                append(chapter.read).append('\u0003')
                append(chapter.bookmark).append('\u0003')
                append(chapter.lastPageRead).append('\u0003')
                append(chapter.readCount).append('\u0003')
                append(chapter.chapterNumber).append('\u0003')
                append(chapter.sourceOrder).append('\u0004')
            }

            manga.history.sortedBy { it.url }.forEach { history ->
                append(history.url).append('\u0003')
                append(history.lastRead).append('\u0003')
                append(history.readDuration).append('\u0004')
            }

            manga.tracking.sortedBy { it.syncId }.forEach { tracking ->
                append(tracking.syncId).append('\u0003')
                append(tracking.lastChapterRead).append('\u0003')
                append(tracking.score).append('\u0003')
                append(tracking.status).append('\u0003')
                append(tracking.`private`).append('\u0004')
            }
        }

        append("anime\u0001")
        backup.backupAnime.sortedBy(::animeKey).forEach { anime ->
            append(animeKey(anime)).append('\u0002')
            append(anime.version).append('\u0002')
            append(anime.viewer_flags).append('\u0002')
            append(anime.episodeFlags).append('\u0002')
            append(anime.updateStrategy).append('\u0002')
            append(anime.fetchType).append('\u0002')
            append(anime.parentId ?: -1L).append('\u0002')
            append(anime.seasonFlags).append('\u0002')
            append(anime.seasonNumber).append('\u0002')
            append(anime.seasonSourceOrder).append('\u0002')
            append(anime.backgroundUrl).append('\u0002')
            append(
                anime.categories.mapNotNull { animeCategoryNames[it] }.sorted().joinToString(","),
            ).append('\u0002')

            anime.episodes.sortedBy(::episodeKey).forEach { episode ->
                append(episodeKey(episode)).append('\u0003')
                append(episode.name).append('\u0003')
                append(episode.scanlator).append('\u0003')
                append(episode.version).append('\u0003')
                append(episode.seen).append('\u0003')
                append(episode.bookmark).append('\u0003')
                append(episode.lastSecondSeen).append('\u0003')
                append(episode.totalSeconds).append('\u0003')
                append(episode.watchCount).append('\u0003')
                append(episode.fillermark).append('\u0003')
                append(episode.summary).append('\u0003')
                append(episode.previewUrl).append('\u0003')
                append(episode.episodeNumber).append('\u0003')
                append(episode.sourceOrder).append('\u0004')
            }

            anime.history.sortedBy { it.url }.forEach { history ->
                append(history.url).append('\u0003')
                append(history.lastRead).append('\u0003')
                append(history.readDuration).append('\u0004')
            }

            anime.tracking.sortedBy { it.syncId }.forEach { tracking ->
                append(tracking.syncId).append('\u0003')
                append(tracking.lastEpisodeSeen).append('\u0003')
                append(tracking.score).append('\u0003')
                append(tracking.status).append('\u0003')
                append(tracking.`private`).append('\u0004')
            }
        }

        append("manga-categories\u0001")
        backup.backupCategories.sortedBy { it.name }.forEach {
            append(it.name).append('\u0002').append(it.flags).append('\u0002')
        }

        append("novel-categories\u0001")
        backup.backupNovelCategories.sortedBy { it.name }.forEach {
            append(it.name).append('\u0002').append(it.flags).append('\u0002')
        }

        append("anime-categories\u0001")
        backup.backupAnimeCategories.sortedBy { it.name }.forEach {
            append(it.name).append('\u0002').append(it.flags).append('\u0002')
        }

        append("manga-sources\u0001")
        backup.backupSources.sortedBy { it.sourceId }.forEach {
            append(it.sourceId).append('\u0002').append(it.name).append('\u0002')
        }

        append("anime-sources\u0001")
        backup.backupAnimeSources.sortedBy { it.sourceId }.forEach {
            append(it.sourceId).append('\u0002').append(it.name).append('\u0002')
        }

        append("preferences\u0001")
        backup.backupPreferences.sortedBy { it.key }.forEach {
            append(it.key).append('\u0002').append(it.value).append('\u0002')
        }

        append("source-preferences\u0001")
        backup.backupSourcePreferences.sortedBy { it.sourceKey }.forEach { source ->
            append(source.sourceKey).append('\u0002')
            source.prefs.sortedBy { it.key }.forEach {
                append(it.key).append('\u0003').append(it.value).append('\u0003')
            }
        }

        append("manga-repos\u0001")
        backup.backupMangaExtensionRepo.sortedBy { it.baseUrl }.forEach {
            append(it.baseUrl).append('\u0002').append(it.name).append('\u0002')
        }

        append("anime-repos\u0001")
        backup.backupAnimeExtensionRepo.sortedBy { it.baseUrl }.forEach {
            append(it.baseUrl).append('\u0002').append(it.name).append('\u0002')
        }

        append("extensions\u0001")
        backup.backupExtensions.sortedBy { it.pkgName }.forEach {
            append(it.pkgName).append('\u0002')
        }

        append("custom-buttons\u0001")
        backup.backupCustomButton.sortedBy { it.name }.forEach {
            append(it.name).append('\u0002').append(it.sortIndex).append('\u0002')
        }
    }
}
