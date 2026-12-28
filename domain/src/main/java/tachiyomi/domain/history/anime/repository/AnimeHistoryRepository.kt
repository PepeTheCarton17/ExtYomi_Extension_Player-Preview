package tachiyomi.domain.history.anime.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.history.anime.model.AnimeHistory
import tachiyomi.domain.history.anime.model.AnimeHistoryEntry
import tachiyomi.domain.history.anime.model.AnimeHistoryUpdate
import tachiyomi.domain.history.anime.model.AnimeHistoryWithRelations
import java.util.Date

interface AnimeHistoryRepository {

    fun getAnimeHistory(query: String): Flow<List<AnimeHistoryWithRelations>>

    fun getAnimeHistoryEntries(query: String): Flow<List<AnimeHistoryEntry>>

    /** Emits after any local history write so device sync can diff its synced history state. */
    fun getSyncChangeSignal(): Flow<Unit>

    suspend fun getLastAnimeHistory(): AnimeHistoryWithRelations?

    suspend fun resetAnimeHistory(historyId: Long)

    suspend fun getHistoryByAnimeId(animeId: Long): List<AnimeHistory>

    suspend fun resetHistoryByAnimeId(animeId: Long)

    suspend fun deleteAllAnimeHistory(): Boolean

    suspend fun deleteAnimeHistoryBefore(threshold: Date)

    suspend fun upsertAnimeHistory(historyUpdate: AnimeHistoryUpdate)
}
