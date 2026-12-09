package eu.kanade.tachiyomi.novelplugin

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.novelplugin.source.NovelPluginSource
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
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext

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
    val sources: List<NovelPluginSource> = emptyList(),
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
                    result.getOrDefault(emptyList()).map { it to repository.url }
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
                        repositories = repositories,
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

    suspend fun addRepository(url: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val clean = url.trim()
                requirePublicHttpUrl(clean, "Repository URL", requireHttps = true)
                sourcePreferences.novelJsPluginRepos().set(
                    sourcePreferences.novelJsPluginRepos().get() + clean,
                )
                publish(_catalog.value.copy(repositories = loadRepositories()))
            }
        }
    }

    suspend fun removeRepository(url: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                sourcePreferences.novelJsPluginRepos().set(
                    sourcePreferences.novelJsPluginRepos().get() - url.trim(),
                )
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
        val oldById = state.sources.associateBy(NovelPluginSource::pluginId)
        val sourceErrors = mutableMapOf<String, Throwable>()
        val sources = ArrayList<NovelPluginSource>()

        state.installed.forEach { installed ->
            val pluginId = installed.descriptor.id
            if (pluginId in disabled) return@forEach
            val existing = oldById[pluginId]
            if (existing != null && existing.isSamePlugin(installed)) {
                sources += existing
                return@forEach
            }
            runCatching {
                NovelPluginSource(appContext, installed, store.readCode(installed))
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
        seedDefaultRepository()
        return sourcePreferences.novelJsPluginRepos().get()
            .mapNotNull { raw ->
                val url = raw.trim()
                if (url.isEmpty()) return@mapNotNull null
                runCatching { requirePublicHttpUrl(url, "Repository URL") }
                    .onFailure {
                        logcat(LogPriority.WARN, it) { "Ignoring an invalid novel plugin repository" }
                    }
                    .map { url }
                    .getOrNull()
            }
            .distinct()
            .sortedBy { repositoryName(it).lowercase() }
            .map { NovelPluginRepository(name = repositoryName(it), url = it) }
    }

    private fun seedDefaultRepository() {
        val bootstrap = appContext.getSharedPreferences(BOOTSTRAP_PREFERENCES, Context.MODE_PRIVATE)
        if (bootstrap.getBoolean(DEFAULT_REPOSITORY_SEEDED, false)) return
        if (sourcePreferences.novelJsPluginRepos().get().isEmpty()) {
            sourcePreferences.novelJsPluginRepos().set(setOf(DEFAULT_REPOSITORY_URL))
        }
        bootstrap.edit().putBoolean(DEFAULT_REPOSITORY_SEEDED, true).apply()
    }

    private fun repositoryName(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        return if (parsed.host == "raw.githubusercontent.com" && parsed.encodedPath.contains("/lnreader-plugins/")) {
            "LNReader"
        } else {
            parsed.host
        }
    }

    private suspend fun fetchRepository(repository: NovelPluginRepository): List<NovelPluginDescriptor> {
        val host = repositoryName(repository.url)
        val bytes = download(repository.url, MAX_REPOSITORY_BYTES)
        val document = NovelPluginRepositoryDocument.decode(json, bytes.toString(Charsets.UTF_8))
        pluginRequire(document.plugins.size <= MAX_REPOSITORY_PLUGINS) {
            "Repository $host publishes too many plugins"
        }
        if (document.invalidEntries > 0) {
            logcat(LogPriority.WARN) {
                "Repository $host: skipped ${document.invalidEntries} malformed descriptor(s)"
            }
        }
        val valid = document.plugins.mapNotNull { descriptor ->
            runCatching { descriptor.validate(repository.url) }
                .onFailure {
                    logcat(LogPriority.WARN, it) {
                        "Repository $host: skipping invalid plugin ${descriptor.id}"
                    }
                }
                .getOrNull()
        }
        pluginRequire(document.plugins.isEmpty() || valid.isNotEmpty()) {
            "Repository $host contains no usable plugins"
        }
        return valid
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
        const val DEFAULT_REPOSITORY_URL =
            "https://raw.githubusercontent.com/lnreader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json"

        private const val MAX_REPOSITORY_BYTES = 4L * 1024 * 1024
        private const val MAX_REPOSITORY_PLUGINS = 10_000
        private const val BOOTSTRAP_PREFERENCES = "novel_js_plugin_bootstrap"
        private const val DEFAULT_REPOSITORY_SEEDED = "default_repository_seeded"
    }
}
