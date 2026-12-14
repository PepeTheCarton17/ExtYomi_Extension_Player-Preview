package com.pepethecarton17.extyomi.resolver

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import eu.kanade.tachiyomi.animesource.model.SAnime

/**
 * Extension entry point. ExtYomi only needs the resolver service; this source is a placeholder
 * so the normal extension installer/loader can install and update the module.
 */
class ResolverSourceFactory : AnimeSourceFactory {
    override fun createSources(): List<AnimeSource> = listOf(ResolverSource())
}

class ResolverSource : AnimeSource {
    override val id: Long = 8881530599269080700L
    override val name: String = "ExtYomi Resolver"
    override val lang: String = "other"

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = emptyList()
}
