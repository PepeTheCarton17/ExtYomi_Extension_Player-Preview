package eu.kanade.tachiyomi.source.manga

import android.content.Context
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.extension.awaitInitializedOrTimeout
import eu.kanade.tachiyomi.extension.manga.MangaExtensionManager
import eu.kanade.tachiyomi.novelplugin.NovelPluginManager
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.MangaSource
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.loader.NovelSourceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.source.manga.model.StubMangaSource
import tachiyomi.domain.source.manga.repository.MangaStubSourceRepository
import tachiyomi.domain.source.manga.service.MangaSourceManager
import tachiyomi.source.local.entries.manga.LocalMangaSource
import tachiyomi.source.local.entries.novel.LocalNovelSource
import tachiyomi.source.local.image.manga.LocalMangaCoverManager
import tachiyomi.source.local.io.manga.LocalMangaSourceFileSystem
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.util.concurrent.ConcurrentHashMap

class AndroidMangaSourceManager(
    private val context: Context,
    private val extensionManager: MangaExtensionManager,
    private val pluginManager: NovelPluginManager,
    private val sourceRepository: MangaStubSourceRepository,
) : MangaSourceManager {

    private val _isInitialized = MutableStateFlow(false)
    override val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    private val downloadManager: MangaDownloadManager by injectLazy()
    private val mangaRepository: MangaRepository by injectLazy()

    private val scope = CoroutineScope(Job() + Dispatchers.IO)

    private val sourcesMapFlow = MutableStateFlow(ConcurrentHashMap<Long, MangaSource>())

    private val stubSourcesMap = ConcurrentHashMap<Long, StubMangaSource>()

    override val catalogueSources: Flow<List<CatalogueSource>> = sourcesMapFlow.map {
        it.values.filterIsInstance<CatalogueSource>()
            .filterNot { source -> source.id == ExternalImageSource.ID }
    }

    init {
        scope.launch {
            // Extensions load asynchronously so the manager can be constructed without blocking.
            // Wait for that load before publishing the source map, otherwise the first emission
            // would only contain local sources and mark the manager as initialized too early.
            if (!extensionManager.isInitialized.awaitInitializedOrTimeout()) {
                logcat(LogPriority.WARN) { "Extensions still loading; publishing available manga sources" }
            }
            combine(
                extensionManager.installedExtensionsFlow,
                pluginManager.catalog,
            ) { extensions, catalog ->
                extensions to catalog.sources
            }.distinctUntilChanged()
                .collectLatest { (extensions, pluginSources) ->
                    // A dedicated local novel source, backed by the same machinery pointed at the
                    // `localnovel` dir, so local epub novels classify as novels instead of manga.
                    val novelFileSystem = LocalMangaSourceFileSystem(Injekt.get(), novel = true)
                    val mutableMap = ConcurrentHashMap<Long, MangaSource>(
                        mapOf(
                            LocalMangaSource.ID to LocalMangaSource(
                                context,
                                Injekt.get(),
                                Injekt.get(),
                            ),
                            LocalNovelSource.ID to LocalNovelSource(
                                context,
                                novelFileSystem,
                                LocalMangaCoverManager(context, novelFileSystem),
                            ),
                            // Backs image URLs opened from More > Play URL as one-page manga
                            // chapters. It is filtered out of every catalogue/source list.
                            ExternalImageSource.ID to ExternalImageSource(),
                        ),
                    )
                    // Sources changed: drop cached novel/manga classifications so they re-evaluate
                    // against the new source map (avoids stale entries after install/update/uninstall).
                    NovelSourceCompat.clearCache()
                    extensions.forEach { extension ->
                        extension.sources.forEach { source ->
                            val existing = mutableMap[source.id]
                            // Some forks reuse a source id across a manga and a novel extension.
                            // Keep the novel one so it stays in the novel sources tab after a restart.
                            val keepNewSource = existing == null ||
                                (
                                    NovelSourceCompat.isNovelSource(source) &&
                                        !NovelSourceCompat.isNovelSource(existing)
                                    )
                            if (keepNewSource) {
                                mutableMap[source.id] = source
                                registerStubSource(StubMangaSource.from(source))
                            }
                        }
                    }
                    // JavaScript novel plugins always implement our NovelSource, so they are kept
                    // as-is and never overwrite an APK extension that happened to claim the same id.
                    pluginSources.forEach { source ->
                        if (mutableMap.containsKey(source.id)) {
                            logcat(LogPriority.WARN) {
                                "Novel plugin ${source.pluginId} skipped: source id ${source.id} already exists"
                            }
                        } else {
                            mutableMap[source.id] = source
                            registerStubSource(StubMangaSource.from(source))
                        }
                    }
                    sourcesMapFlow.value = mutableMap
                    _isInitialized.value = true
                    // Reconcile the persisted is_novel flag from the now-loaded novel sources. Additive
                    // (never demotes), idempotent and cheap, so it safely backfills existing entries on
                    // the first launch after upgrading and keeps new novel sources classified thereafter.
                    reconcileNovelFlags(mutableMap)
                }
        }

        scope.launch {
            sourceRepository.subscribeAllManga()
                .collectLatest { sources ->
                    val mutableMap = stubSourcesMap.toMutableMap()
                    sources.forEach {
                        mutableMap[it.id] = it
                    }
                }
        }
    }

    override fun get(sourceKey: Long): MangaSource? {
        return sourcesMapFlow.value[sourceKey]
    }

    override fun getOrStub(sourceKey: Long): MangaSource {
        return sourcesMapFlow.value[sourceKey] ?: stubSourcesMap.getOrPut(sourceKey) {
            runBlocking { createStubSource(sourceKey) }
        }
    }

    override fun getOnlineSources() = sourcesMapFlow.value.values
        .filterIsInstance<HttpSource>()
        .filterNot { it.id == ExternalImageSource.ID }

    override fun getCatalogueSources() = sourcesMapFlow.value.values
        .filterIsInstance<CatalogueSource>()
        .filterNot { it.id == ExternalImageSource.ID }

    override fun getStubSources(): List<StubMangaSource> {
        // All active sources, not only HttpSource: JavaScript novel plugins are active catalogue
        // sources without being HttpSource, and a duplicate stub for them would confuse download
        // indexing and migration.
        val activeSourceIds = sourcesMapFlow.value.keys
        return stubSourcesMap.values.filterNot { it.id in activeSourceIds }
    }

    private suspend fun reconcileNovelFlags(sources: Map<Long, MangaSource>) {
        val novelSourceIds = sources.values
            .filter { NovelSourceCompat.isNovelSource(it) }
            .map { it.id }
        if (novelSourceIds.isEmpty()) return
        mangaRepository.setNovelFlagForSources(novelSourceIds)
    }

    private fun registerStubSource(source: StubMangaSource) {
        scope.launch {
            val dbSource = sourceRepository.getStubMangaSource(source.id)
            if (dbSource == source) return@launch
            sourceRepository.upsertStubMangaSource(source.id, source.lang, source.name)
            if (dbSource != null) {
                downloadManager.renameSource(dbSource, source)
            }
        }
    }

    private suspend fun createStubSource(id: Long): StubMangaSource {
        sourceRepository.getStubMangaSource(id)?.let {
            return it
        }
        extensionManager.getSourceData(id)?.let {
            registerStubSource(it)
            return it
        }
        return StubMangaSource(id = id, lang = "", name = "")
    }
}
