package eu.kanade.tachiyomi.novelplugin

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.novelplugin.source.IReaderPluginSource
import eu.kanade.tachiyomi.novelplugin.source.MangayomiPluginSource
import eu.kanade.tachiyomi.novelplugin.source.NovelPluginSource
import eu.kanade.tachiyomi.novelplugin.source.ShosetsuPluginSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext

private data class FetchedRepository(
    val descriptors: List<NovelPluginDescriptor>,
    val kind: NovelPluginRepositoryKind,
)

/**
 * State exposed to the settings UI and to the source manager.
 *
 * [available] contains the best (highest version) descriptor per plugin id across all enabled
 * repositories. [installed] keeps disabled plugins so the UI can re-enable them, while [sources]
 * only contains enabled, successfully loaded plugins.
 */
data class NovelPluginCatalog(
    val repositories: List<NovelPluginRepository> = emptyList(),
    val available: List<NovelPluginDescriptor> = emptyList(),
    val installed: List<InstalledNovelPlugin> = emptyList(),
    val sources: List<NovelRuntimeSource> = emptyList(),
    val availableOrigins: Map<String, String> = emptyMap(),
    val disabledIds: Set<String> = emptySet(),
    val repositoryErrors: Map<String, Throwable> = emptyMap(),
    val sourceErrors: Map<String, Throwable> = emptyMap(),
    val refreshing: Boolean = false,
) {
    val errors: Map<String, Throwable>
        get() = repositoryErrors + sourceErrors
}

/**
 * Owns LNReader-compatible JavaScript plugin repositories, installed plugin files and the
 * runtime sources handed to the manga source manager.
 *
 * Repository URLs live in [SourcePreferences.novelJsPluginRepos] (a backed-up StringSet), while
 * installed code/metadata lives in no-backup internal storage and is reinstallable at any time.
 */
class NovelPluginManager(
    context: Context,
    networkHelper: NetworkHelper,
    private val sourcePreferences: SourcePreferences,
) {
    private val appContext = context.applicationContext
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }
    private val store = NovelPluginStore(appContext, json)
    private val client: OkHttpClient = networkHelper.client.newBuilder()
        .addNetworkInterceptor(NovelNetworkPolicy.networkInterceptor())
        .build()
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _catalog = MutableStateFlow(NovelPluginCatalog(repositories = loadRepositories()))
    val catalog: StateFlow<NovelPluginCatalog> = _catalog.asStateFlow()

    init {
        scope.launch {
            mutex.withLock { publish(loadLocalStateLocked(_catalog.value)) }
        }
        // External preference changes (for example a backup restore) must rebuild the source map.
        scope.launch {
            sourcePreferences.disabledNovelJsPlugins().changes()
                .drop(1)
                .conflate()
                .collectLatest {
                    mutex.withLock { publish(_catalog.value) }
                }
        }
        scope.launch {
            sourcePreferences.novelJsPluginRepos().changes()
                .drop(1)
                .conflate()
                .collectLatest {
                    mutex.withLock {
                        publish(_catalog.value.copy(repositories = loadRepositories()))
                    }
                }
        }
    }

    suspend fun refresh(): NovelPluginCatalog = withContext(Dispatchers.IO) {
        mutex.withLock {
            val repositories = loadRepositories()
            _catalog.value = _catalog.value.copy(
                repositories = repositories,
                refreshing = true,
                repositoryErrors = emptyMap(),
            )
            try {
                val enabled = repositories.filter(NovelPluginRepository::enabled)
                val results = coroutineScope {
                    enabled.map { repository ->
                        async(Dispatchers.IO) {
                            repository to captureCancellable { fetchRepository(repository) }
                        }
                    }.awaitAll()
                }
                val repositoryErrors = results.mapNotNull { (repository, result) ->
                    result.exceptionOrNull()?.let { repository.url to it }
                }.toMap()
                val candidates = results.flatMap { (repository, result) ->
                    result.getOrNull()?.descriptors.orEmpty().map { it to repository.url }
                }
                val availablePairs = candidates
                    .groupBy { it.first.id }
                    .mapNotNull { (_, versions) ->
                        versions.maxWithOrNull { left, right ->
                            NovelPluginVersions.compare(left.first.version, right.first.version)
                        }
                    }
                val availableOrigins = availablePairs.associate { it.first.id to it.second }
                val available = availablePairs
                    .map { it.first }
                    .sortedWith(
                        compareBy(
                            NovelPluginDescriptor::normalizedLanguage,
                            NovelPluginDescriptor::name,
                        ),
                    )
                publish(
                    _catalog.value.copy(
                        repositories = loadRepositories(),
                        available = available,
                        availableOrigins = availableOrigins,
                        repositoryErrors = repositoryErrors,
                    ),
                )
            } finally {
                if (_catalog.value.refreshing) {
                    _catalog.value = _catalog.value.copy(refreshing = false)
                }
            }
        }
    }

    suspend fun install(pluginId: String): InstalledNovelPlugin = withContext(Dispatchers.IO) {
        // Resolve and download before taking the catalog lock: a slow CDN must not block
        // uninstall/enable/disable or repository edits for the whole request.
        val state = _catalog.value
        val descriptor = state.available.firstOrNull { it.id == pluginId }
            ?: pluginFailure("Plugin $pluginId is not available; refresh repositories first")
        val repositoryUrl = state.availableOrigins[pluginId]
            ?: pluginFailure("Plugin $pluginId has no known repository")
        val bytes = download(
            descriptor.resolvedCodeUrl(repositoryUrl),
            NovelPluginStore.MAX_PLUGIN_BYTES,
        )
        mutex.withLock {
            val installed = store.install(descriptor, repositoryUrl, bytes)
            val current = _catalog.value
            publish(
                current.copy(
                    installed = current.installed.filterNot { it.descriptor.id == pluginId } + installed,
                ),
            )
            installed
        }
    }

    suspend fun uninstall(pluginId: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                store.uninstall(pluginId)
                val disabled = sourcePreferences.disabledNovelJsPlugins().get()
                if (pluginId in disabled) {
                    sourcePreferences.disabledNovelJsPlugins().set(disabled - pluginId)
                }
                publish(
                    _catalog.value.copy(
                        installed = _catalog.value.installed.filterNot { it.descriptor.id == pluginId },
                    ),
                )
            }
        }
    }

    /**
     * Enables or disables an installed plugin without deleting its files. Disabled plugins are
     * excluded from [NovelPluginCatalog.sources] and disappear from the catalogue.
     */
    suspend fun setEnabled(pluginId: String, enabled: Boolean) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                requireValidPluginId(pluginId)
                pluginRequire(_catalog.value.installed.any { it.descriptor.id == pluginId }) {
                    "Plugin $pluginId is not installed"
                }
                val preference = sourcePreferences.disabledNovelJsPlugins()
                val disabled = preference.get()
                preference.set(if (enabled) disabled - pluginId else disabled + pluginId)
                publish(_catalog.value)
            }
        }
    }

    fun isEnabled(pluginId: String): Boolean =
        pluginId !in sourcePreferences.disabledNovelJsPlugins().get()

    suspend fun reloadLocalState() = withContext(Dispatchers.IO) {
        mutex.withLock { publish(loadLocalStateLocked(_catalog.value)) }
    }

    fun hasUpdate(pluginId: String): Boolean {
        val installed = _catalog.value.installed.firstOrNull { it.descriptor.id == pluginId } ?: return false
        val available = _catalog.value.available.firstOrNull { it.id == pluginId } ?: return false
        return NovelPluginVersions.compare(available.version, installed.descriptor.version) > 0
    }

    suspend fun addRepository(url: String, kind: NovelPluginRepositoryKind = NovelPluginRepositoryKind.LNREADER) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val clean = url.trim()
                requirePublicHttpUrl(clean, "Repository URL", requireHttps = true)
                val preference = when (kind) {
                    NovelPluginRepositoryKind.LNREADER -> sourcePreferences.novelJsPluginRepos()
                    NovelPluginRepositoryKind.MANGAYOMI -> sourcePreferences.novelMangayomiRepos()
                    NovelPluginRepositoryKind.IREADER -> sourcePreferences.novelIReaderRepos()
                    NovelPluginRepositoryKind.SHOSETSU -> sourcePreferences.novelShosetsuRepos()
                }
                preference.set(preference.get() + clean)
                publish(_catalog.value.copy(repositories = loadRepositories()))
            }
        }
    }

    suspend fun removeRepository(
        url: String,
        kind: NovelPluginRepositoryKind? = null,
    ) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val clean = url.trim()
                when (kind) {
                    NovelPluginRepositoryKind.LNREADER -> {
                        val preference = sourcePreferences.novelJsPluginRepos()
                        preference.set(preference.get() - clean)
                    }
                    NovelPluginRepositoryKind.MANGAYOMI -> {
                        val preference = sourcePreferences.novelMangayomiRepos()
                        preference.set(preference.get() - clean)
                    }
                    NovelPluginRepositoryKind.IREADER -> {
                        val preference = sourcePreferences.novelIReaderRepos()
                        preference.set(preference.get() - clean)
                    }
                    NovelPluginRepositoryKind.SHOSETSU -> {
                        val preference = sourcePreferences.novelShosetsuRepos()
                        preference.set(preference.get() - clean)
                    }
                    null -> {
                        sourcePreferences.novelJsPluginRepos().set(
                            sourcePreferences.novelJsPluginRepos().get() - clean,
                        )
                        sourcePreferences.novelMangayomiRepos().set(
                            sourcePreferences.novelMangayomiRepos().get() - clean,
                        )
                        sourcePreferences.novelIReaderRepos().set(
                            sourcePreferences.novelIReaderRepos().get() - clean,
                        )
                        sourcePreferences.novelShosetsuRepos().set(
                            sourcePreferences.novelShosetsuRepos().get() - clean,
                        )
                    }
                }
                publish(_catalog.value.copy(repositories = loadRepositories()))
            }
        }
    }

    private fun loadLocalStateLocked(state: NovelPluginCatalog): NovelPluginCatalog {
        val installed = runCatching { store.installed() }
            .onFailure { logcat(LogPriority.ERROR, it) { "Failed to read installed novel plugins" } }
            .getOrDefault(emptyList())
        return state.copy(repositories = loadRepositories(), installed = installed)
    }

    private fun publish(state: NovelPluginCatalog): NovelPluginCatalog {
        val disabled = sourcePreferences.disabledNovelJsPlugins().get()
        val oldById = state.sources.associateBy(NovelRuntimeSource::pluginId)
        val sourceErrors = mutableMapOf<String, Throwable>()
        val sources = ArrayList<NovelRuntimeSource>()

        state.installed.forEach { installed ->
            val pluginId = installed.descriptor.id
            if (pluginId in disabled) return@forEach
            val existing = oldById[pluginId]
            if (existing != null && existing.isSamePlugin(installed)) {
                sources += existing
                return@forEach
            }
            runCatching {
                when (installed.descriptor.runtime) {
                    NovelPluginRuntimeKind.LNREADER ->
                        NovelPluginSource(appContext, installed, store.readCode(installed))
                    NovelPluginRuntimeKind.MANGAYOMI ->
                        MangayomiPluginSource(appContext, installed, store.readCode(installed))
                    NovelPluginRuntimeKind.IREADER ->
                        IReaderPluginSource(appContext, installed, store.readCode(installed))
                    NovelPluginRuntimeKind.SHOSETSU ->
                        ShosetsuPluginSource(installed, store.readCode(installed), client)
                }
            }.onSuccess { sources += it }
                .onFailure {
                    sourceErrors[pluginId] = it
                    logcat(LogPriority.ERROR, it) { "Failed to load novel plugin $pluginId" }
                }
        }

        val active = sources.toSet()
        state.sources.filterNot { it in active }.forEach { source ->
            runCatching { source.close() }
                .onFailure { logcat(LogPriority.WARN, it) { "Failed to close novel plugin ${source.pluginId}" } }
        }

        val catalog = state.copy(
            disabledIds = disabled,
            sources = sources,
            sourceErrors = sourceErrors,
        )
        _catalog.value = catalog
        return catalog
    }

    private fun loadRepositories(): List<NovelPluginRepository> {
        val lnreader = sourcePreferences.novelJsPluginRepos().get().map {
            NovelPluginRepositoryKind.LNREADER to it
        }
        val mangayomi = sourcePreferences.novelMangayomiRepos().get().map {
            NovelPluginRepositoryKind.MANGAYOMI to it
        }
        val ireader = sourcePreferences.novelIReaderRepos().get().map {
            NovelPluginRepositoryKind.IREADER to it
        }
        val shosetsu = sourcePreferences.novelShosetsuRepos().get().map {
            NovelPluginRepositoryKind.SHOSETSU to it
        }
        return (lnreader + mangayomi + ireader + shosetsu)
            .mapNotNull { (kind, raw) ->
                val url = raw.trim()
                if (url.isEmpty()) return@mapNotNull null
                runCatching { requirePublicHttpUrl(url, "Repository URL", requireHttps = true) }
                    .onFailure {
                        logcat(LogPriority.WARN, it) { "Ignoring an invalid novel plugin repository" }
                    }
                    .map { url }
                    .getOrNull()
                    ?.let { kind to it }
            }
            .distinctBy { it.second }
            .sortedWith(compareBy({ it.first.ordinal }, { repositoryName(it.second).lowercase() }))
            .map { (kind, url) -> NovelPluginRepository(name = repositoryName(url), url = url, kind = kind) }
    }

    private fun repositoryName(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val segments = parsed.pathSegments.filter(String::isNotBlank)
        return when {
            parsed.host == "raw.githubusercontent.com" && parsed.encodedPath.contains("/lnreader-plugins/") ->
                "LNReader"
            parsed.host == "raw.githubusercontent.com" || parsed.host == "github.com" ->
                segments.take(2).joinToString("/").ifBlank { parsed.host }
            parsed.host == "cdn.jsdelivr.net" ->
                segments.drop(1).take(2).joinToString("/").ifBlank { parsed.host }
            else -> parsed.host
        }
    }

    private suspend fun fetchRepository(repository: NovelPluginRepository): FetchedRepository {
        val host = repositoryName(repository.url)
        val bytes = download(repository.url, MAX_REPOSITORY_BYTES)
        val text = bytes.toString(Charsets.UTF_8)
        // Trust the document shape over the persisted label: older versions could store a
        // Shosetsu repo in the Mangayomi bucket, which left it with no visible extensions.
        val kind = detectRepositoryKind(text) ?: repository.kind
        if (kind != repository.kind) {
            migrateRepositoryKind(repository, kind)
        }
        val descriptors = when (kind) {
            NovelPluginRepositoryKind.LNREADER -> {
                val document = NovelPluginRepositoryDocument.decode(json, text)
                if (document.invalidEntries > 0) {
                    logcat(LogPriority.WARN) {
                        "Repository $host: skipped ${document.invalidEntries} malformed descriptor(s)"
                    }
                }
                document.plugins
            }
            NovelPluginRepositoryKind.MANGAYOMI ->
                MangayomiRepositoryDocument.decode(json, text, repository.url)
            NovelPluginRepositoryKind.IREADER ->
                IReaderRepositoryDocument.decode(json, text, repository.url)
            NovelPluginRepositoryKind.SHOSETSU ->
                ShosetsuRepositoryDocument.decode(json, text, repository.url)
        }
        pluginRequire(descriptors.size <= MAX_REPOSITORY_PLUGINS) {
            "Repository $host publishes too many plugins"
        }
        val valid = descriptors.mapNotNull { descriptor ->
            runCatching { descriptor.validate(repository.url) }
                .onFailure {
                    logcat(LogPriority.WARN, it) {
                        "Repository $host: skipping invalid plugin ${descriptor.id}"
                    }
                }
                .getOrNull()
        }
        pluginRequire(descriptors.isEmpty() || valid.isNotEmpty()) {
            "Repository $host contains no usable plugins"
        }
        return FetchedRepository(valid, kind)
    }

    /** Repairs repositories stored under the wrong runtime by an older release. */
    private fun migrateRepositoryKind(repository: NovelPluginRepository, kind: NovelPluginRepositoryKind) {
        val old = repositoryPreference(repository.kind) ?: return
        val new = repositoryPreference(kind) ?: return
        old.set(old.get() - repository.url)
        new.set(new.get() + repository.url)
        logcat(LogPriority.INFO) {
            "Novel repository ${repository.url} moved from ${repository.kind} to $kind"
        }
    }

    private fun repositoryPreference(kind: NovelPluginRepositoryKind) = when (kind) {
        NovelPluginRepositoryKind.LNREADER -> sourcePreferences.novelJsPluginRepos()
        NovelPluginRepositoryKind.MANGAYOMI -> sourcePreferences.novelMangayomiRepos()
        NovelPluginRepositoryKind.IREADER -> sourcePreferences.novelIReaderRepos()
        NovelPluginRepositoryKind.SHOSETSU -> sourcePreferences.novelShosetsuRepos()
    }

    private fun detectRepositoryKind(text: String): NovelPluginRepositoryKind? {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
        val objectRoot = root as? JsonObject
        if (objectRoot?.get("scripts") is JsonArray) {
            return NovelPluginRepositoryKind.SHOSETSU
        }
        val entries = when (root) {
            is JsonArray -> root
            is JsonObject ->
                (root["plugins"] as? JsonArray)
                    ?: (root["sources"] as? JsonArray)
                    ?: return null
            else -> return null
        }
        val first = entries.firstOrNull() as? JsonObject ?: return null
        val keys = first.keys
        return when {
            keys.contains("pkg") && keys.contains("initFunction") -> NovelPluginRepositoryKind.IREADER
            keys.contains("sourceCodeUrl") ||
                keys.contains("sourceCodeLanguage") ||
                keys.contains("itemType") -> NovelPluginRepositoryKind.MANGAYOMI
            keys.contains("fileName") -> NovelPluginRepositoryKind.SHOSETSU
            keys.contains("id") && keys.contains("url") -> NovelPluginRepositoryKind.LNREADER
            else -> null
        }
    }

    private suspend fun download(url: String, maxBytes: Long): ByteArray = withContext(Dispatchers.IO) {
        val parsed = requirePublicHttpUrl(url, "Download URL", requireHttps = true)
        val request = Request.Builder()
            .url(parsed)
            .header("Accept", "application/json, text/javascript, */*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                pluginFailure("HTTP ${response.code} while downloading from ${parsed.host}")
            }
            val body = response.body
            val declaredLength = body.contentLength()
            pluginRequire(declaredLength <= maxBytes) {
                "Download from ${parsed.host} exceeds the $maxBytes byte limit"
            }
            val output = ByteArrayOutputStream(
                if (declaredLength in 1L..maxBytes) declaredLength.toInt() else 8192,
            )
            body.byteStream().use { input ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    pluginRequire(total <= maxBytes) {
                        "Download from ${parsed.host} exceeds the $maxBytes byte limit"
                    }
                    output.write(buffer, 0, read)
                }
            }
            output.toByteArray()
        }
    }

    private suspend fun <T> captureCancellable(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(error)
        }

    companion object {
        private const val MAX_REPOSITORY_BYTES = 4L * 1024 * 1024
        private const val MAX_REPOSITORY_PLUGINS = 10_000
    }
}
