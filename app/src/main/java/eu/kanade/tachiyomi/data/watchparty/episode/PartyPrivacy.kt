package eu.kanade.tachiyomi.data.watchparty.episode

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler

/**
 * Ids of the anime in a hidden category.
 *
 * ExtYomi's categories have no secret flag, so the hidden flag is the privacy signal the
 * watch party treats as private, matching what the room picker and the player check.
 */
internal fun AnimeDatabaseHandler.secretAnimeIds(): Flow<Set<Long>> =
    subscribeToList { categoriesQueries.getAnimeIdsInHiddenCategories() }
        .map { it.toSet() }
