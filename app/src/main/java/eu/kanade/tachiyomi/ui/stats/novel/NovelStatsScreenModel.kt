package eu.kanade.tachiyomi.ui.stats.novel

import androidx.compose.ui.util.fastDistinctBy
import androidx.compose.ui.util.fastFilterNot
import androidx.compose.ui.util.fastMapNotNull
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.core.util.fastCountNot
import eu.kanade.presentation.more.stats.StatsScreenState
import eu.kanade.presentation.more.stats.data.StatsData
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.flow.update
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.manga.interactor.GetNovelLibraryManga
import tachiyomi.domain.history.manga.interactor.GetTotalReadDuration
import tachiyomi.domain.library.manga.LibraryManga
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.library.service.LibraryPreferences.Companion.ENTRY_HAS_UNVIEWED
import tachiyomi.domain.library.service.LibraryPreferences.Companion.ENTRY_NON_COMPLETED
import tachiyomi.domain.library.service.LibraryPreferences.Companion.ENTRY_NON_VIEWED
import tachiyomi.source.local.entries.novel.LocalNovelSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Stats for the novel library. Novels live in the manga tables, so the same overview/titles/chapter
 * cards are used, but everything is filtered to novel entries and novel update categories.
 *
 * Trackers aren't supported for novels yet, so that card reports "not applicable".
 */
class NovelStatsScreenModel(
    private val downloadManager: MangaDownloadManager = Injekt.get(),
    private val getNovelLibraryManga: GetNovelLibraryManga = Injekt.get(),
    private val getTotalReadDuration: GetTotalReadDuration = Injekt.get(),
    private val preferences: LibraryPreferences = Injekt.get(),
) : StateScreenModel<StatsScreenState>(StatsScreenState.Loading) {

    init {
        screenModelScope.launchIO {
            val libraryNovel = runCatching { getNovelLibraryManga.await() }
                .onFailure { logcat(LogPriority.ERROR, it) { "Couldn't load novel stats" } }
                .getOrDefault(emptyList())

            val distinctLibraryNovel = libraryNovel.fastDistinctBy { it.id }

            val totalReadDuration = runCatching { getTotalReadDuration.await() }.getOrDefault(0L)

            val overviewStatData = StatsData.MangaOverview(
                libraryMangaCount = distinctLibraryNovel.size,
                completedMangaCount = distinctLibraryNovel.count {
                    it.manga.status.toInt() == SManga.COMPLETED && it.unreadCount == 0L
                },
                totalReadDuration = totalReadDuration,
            )

            val titlesStatData = StatsData.MangaTitles(
                globalUpdateItemCount = getGlobalUpdateItemCount(libraryNovel),
                startedMangaCount = distinctLibraryNovel.count { it.hasStarted },
                localMangaCount = distinctLibraryNovel.count { it.manga.source == LocalNovelSource.ID },
            )

            val chaptersStatData = StatsData.Chapters(
                totalChapterCount = distinctLibraryNovel.sumOf { it.totalChapters }.toInt(),
                readChapterCount = distinctLibraryNovel.sumOf { it.readCount }.toInt(),
                downloadCount = runCatching { downloadManager.getDownloadCount() }.getOrDefault(0),
            )

            mutableState.update {
                StatsScreenState.SuccessManga(
                    overview = overviewStatData,
                    titles = titlesStatData,
                    chapters = chaptersStatData,
                    trackers = StatsData.Trackers(
                        trackedTitleCount = 0,
                        meanScore = Double.NaN,
                        trackerCount = 0,
                    ),
                )
            }
        }
    }

    private fun getGlobalUpdateItemCount(libraryNovel: List<LibraryManga>): Int {
        val includedCategories = preferences.novelUpdateCategories().get().map { it.toLong() }
        val includedNovel = if (includedCategories.isNotEmpty()) {
            libraryNovel.filter { it.category in includedCategories }
        } else {
            libraryNovel
        }

        val excludedCategories = preferences.novelUpdateCategoriesExclude().get().map { it.toLong() }
        val excludedNovelIds = if (excludedCategories.isNotEmpty()) {
            libraryNovel.fastMapNotNull { novel ->
                novel.id.takeIf { novel.category in excludedCategories }
            }
        } else {
            emptyList()
        }

        val updateRestrictions = preferences.autoUpdateItemRestrictions().get()
        return includedNovel
            .fastFilterNot { it.manga.id in excludedNovelIds }
            .fastDistinctBy { it.manga.id }
            .fastCountNot {
                (ENTRY_NON_COMPLETED in updateRestrictions && it.manga.status.toInt() == SManga.COMPLETED) ||
                    (ENTRY_HAS_UNVIEWED in updateRestrictions && it.unreadCount != 0L) ||
                    (ENTRY_NON_VIEWED in updateRestrictions && it.totalChapters > 0 && !it.hasStarted)
            }
    }
}
