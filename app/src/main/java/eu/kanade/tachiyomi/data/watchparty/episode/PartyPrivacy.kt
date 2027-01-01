package eu.kanade.tachiyomi.data.watchparty.episode

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler

/**
 * Ids of the anime in a secret category.
 *
 * ExtYomi's categories have no secret flag, so nothing is kept out of the watch party for that
 * reason. The extension is kept so the rest of the layer stays unchanged if secret categories are
 * ever ported.
 */
internal fun AnimeDatabaseHandler.secretAnimeIds(): Flow<Set<Long>> = flowOf(emptySet())
