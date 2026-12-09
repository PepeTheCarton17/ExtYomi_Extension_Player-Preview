package eu.kanade.presentation.more.settings.screen.browse

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.manga.MangaExtensionManager
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.novelplugin.NovelPluginManager
import eu.kanade.tachiyomi.novelplugin.NovelPluginRepositoryKind
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import logcat.LogPriority
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import mihon.domain.extensionrepo.model.ExtensionRepo
import mihon.domain.extensionrepo.service.ExtensionRepoService
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Manages novel extension repos of every supported format:
 *
 * - **APK extensions** (tsundoku / NovelSourcery / IReader compatibility) are stored in
 *   [SourcePreferences.novelExtensionRepos] and installed through the manga extension pipeline.
 * - **LNReader and Mangayomi JavaScript plugins** and **Shosetsu Lua extensions** are stored per
 *   runtime and executed by [NovelPluginManager].
 *
 * A repo whose index is recognized but whose runtime does not match is rejected with a concrete
 * explanation instead of being added as a dead entry.
 */
class NovelExtensionReposScreenModel(
    private val preferences: SourcePreferences = Injekt.get(),
    private val extensionManager: MangaExtensionManager = Injekt.get(),
    private val repoService: ExtensionRepoService = Injekt.get(),
    private val mangaRepoRepository: MangaExtensionRepoRepository = Injekt.get(),
    private val pluginManager: NovelPluginManager = Injekt.get(),
    private val networkHelper: NetworkHelper = Injekt.get(),
) : StateScreenModel<RepoScreenState>(RepoScreenState.Loading) {

    private val _events: Channel<RepoEvent> = Channel(Int.MAX_VALUE)
    val events = _events.receiveAsFlow()

    init {
        screenModelScope.launchIO {
            combine(
                preferences.novelExtensionRepos().changes(),
                preferences.novelJsPluginRepos().changes(),
                preferences.novelMangayomiRepos().changes(),
                preferences.novelIReaderRepos().changes(),
                preferences.novelShosetsuRepos().changes(),
            ) { apkRepos, jsRepos, mangayomiRepos, ireaderRepos, shosetsuRepos ->
                listOf(apkRepos, jsRepos, mangayomiRepos, ireaderRepos, shosetsuRepos)
            }
                .collectLatest { reposByKind ->
                    val apkRepos = reposByKind[0]
                    val jsRepos = reposByKind[1]
                    val mangayomiRepos = reposByKind[2]
                    val ireaderRepos = reposByKind[3]
                    val shosetsuRepos = reposByKind[4]
                    val repos = buildList {
                        apkRepos.sorted().forEach { add(it.toRepoShim(kind = null)) }
                        jsRepos.sorted().forEach {
                            add(it.toRepoShim(kind = NovelPluginRepositoryKind.LNREADER))
                        }
                        mangayomiRepos.sorted().forEach {
                            add(it.toRepoShim(kind = NovelPluginRepositoryKind.MANGAYOMI))
                        }
                        ireaderRepos.sorted().forEach {
                            add(it.toRepoShim(kind = NovelPluginRepositoryKind.IREADER))
                        }
                        shosetsuRepos.sorted().forEach {
                            add(it.toRepoShim(kind = NovelPluginRepositoryKind.SHOSETSU))
                        }
                    }
                    mutableState.update {
                        RepoScreenState.Success(repos = repos.toImmutableSet())
                    }
                }
        }
    }

    fun createRepo(baseUrl: String) {
        val input = baseUrl.trim()
        screenModelScope.launchIO {
            if (!input.startsWith("http://") && !input.startsWith("https://")) {
                _events.send(RepoEvent.InvalidUrl)
                return@launchIO
            }
            _events.send(RepoEvent.Checking)

            val detected = runCatching {
                NovelRepoFormatDetector.detect(networkHelper.client, input)
            }.getOrElse { error ->
                logcat(LogPriority.WARN, error) { "Failed to detect novel repo format for $input" }
                _events.send(RepoEvent.NovelRepoDetectFailed)
                return@launchIO
            }

            // JavaScript plugins execute code, so their repositories and code must use TLS.
            // APK compatibility repos keep accepting legacy http indexes.
            if (detected.kind in setOf(
                    NovelRepoKind.LNREADER_JS,
                    NovelRepoKind.MANGAYOMI,
                    NovelRepoKind.IREADER,
                    NovelRepoKind.SHOSETSU_LUA,
                ) &&
                !detected.resolvedUrl.startsWith("https://", ignoreCase = true)
            ) {
                _events.send(RepoEvent.HttpsRequired)
                return@launchIO
            }

            when (detected.kind) {
                NovelRepoKind.APK -> addApkRepo(detected.resolvedUrl, input)
                NovelRepoKind.LNREADER_JS -> addJsRepo(
                    detected.resolvedUrl,
                    input,
                    NovelPluginRepositoryKind.LNREADER,
                )
                NovelRepoKind.MANGAYOMI -> addJsRepo(
                    detected.resolvedUrl,
                    input,
                    NovelPluginRepositoryKind.MANGAYOMI,
                )
                NovelRepoKind.IREADER -> addJsRepo(
                    detected.resolvedUrl,
                    input,
                    NovelPluginRepositoryKind.IREADER,
                )
                NovelRepoKind.SHOSETSU_LUA -> addJsRepo(
                    detected.resolvedUrl,
                    input,
                    NovelPluginRepositoryKind.SHOSETSU,
                )
                NovelRepoKind.UNKNOWN -> _events.send(RepoEvent.UnknownNovelFormat)
            }
        }
    }

    private suspend fun addApkRepo(
        resolvedUrl: String,
        pastedUrl: String,
    ) {
        val url = repoBaseUrl(resolvedUrl)
        if (url in preferences.novelExtensionRepos().get()) {
            _events.send(RepoEvent.RepoAlreadyExists)
            return
        }
        preferences.novelExtensionRepos().getAndSet { it + url }
        preferences.rememberRepoSourceUrl(url, pastedUrl)
        // Trust is decided against the manga repo table, so register the real fingerprint here.
        registerTrustFingerprint(url)
        runCatching { extensionManager.findAvailableExtensions() }
        _events.send(RepoEvent.Added)
    }

    private suspend fun addJsRepo(
        resolvedUrl: String,
        pastedUrl: String,
        kind: NovelPluginRepositoryKind,
    ) {
        val existing = when (kind) {
            NovelPluginRepositoryKind.LNREADER -> preferences.novelJsPluginRepos().get()
            NovelPluginRepositoryKind.MANGAYOMI -> preferences.novelMangayomiRepos().get()
            NovelPluginRepositoryKind.IREADER -> preferences.novelIReaderRepos().get()
            NovelPluginRepositoryKind.SHOSETSU -> preferences.novelShosetsuRepos().get()
        }
        if (resolvedUrl in existing) {
            _events.send(RepoEvent.RepoAlreadyExists)
            return
        }
        runCatching { pluginManager.addRepository(resolvedUrl, kind) }
            .onFailure { error ->
                logcat(LogPriority.WARN, error) { "Rejected novel plugin repo $resolvedUrl" }
                _events.send(RepoEvent.NovelRepoDetectFailed)
                return
            }
        preferences.rememberRepoSourceUrl(resolvedUrl, pastedUrl)
        refreshJsPlugins()
        _events.send(RepoEvent.Added)
    }

    fun refreshRepos() {
        screenModelScope.launchIO {
            // Backfill repos added by older versions, which were stored without a fingerprint.
            preferences.novelExtensionRepos().get().forEach { registerTrustFingerprint(it) }
            runCatching { extensionManager.findAvailableExtensions() }
            refreshJsPlugins()
        }
    }

    private suspend fun refreshJsPlugins() {
        runCatching { pluginManager.refresh() }
            .onFailure { error ->
                logcat(LogPriority.WARN, error) { "Failed to refresh JavaScript novel plugins" }
            }
    }

    /**
     * Novel extensions install through the manga pipeline, whose `TrustMangaExtension` only trusts
     * fingerprints stored in the manga repo table. A novel repo kept solely as a plain URL therefore
     * leaves every extension untrusted and its languages disabled. Fetching repo.json and upserting
     * it into that table grants the same auto-trust as adding the repo from "Manga repos".
     */
    private suspend fun registerTrustFingerprint(baseUrl: String) {
        val repo = runCatching { repoService.fetchRepoDetails(baseUrl) }
            .getOrNull()
            ?.takeIf { it.signingKeyFingerprint.isNotBlank() }
            ?: return
        runCatching { mangaRepoRepository.upsertRepo(repo) }
            .onFailure { error ->
                logcat(LogPriority.WARN, error) { "Failed to register novel repo fingerprint for $baseUrl" }
            }
    }

    fun deleteRepo(baseUrl: String) {
        screenModelScope.launchIO {
            preferences.novelExtensionRepos().getAndSet { it - baseUrl }
            preferences.novelJsPluginRepos().getAndSet { it - baseUrl }
            preferences.novelMangayomiRepos().getAndSet { it - baseUrl }
            preferences.novelIReaderRepos().getAndSet { it - baseUrl }
            preferences.novelShosetsuRepos().getAndSet { it - baseUrl }
            preferences.forgetRepoSourceUrl(baseUrl)
            runCatching { extensionManager.findAvailableExtensions() }
            refreshJsPlugins()
        }
    }

    fun sourceUrlFor(baseUrl: String): String? = preferences.repoSourceUrl(baseUrl)

    fun showDialog(dialog: RepoDialog) {
        mutableState.update {
            when (it) {
                RepoScreenState.Loading -> it
                is RepoScreenState.Success -> it.copy(dialog = dialog)
            }
        }
    }

    fun dismissDialog() {
        mutableState.update {
            when (it) {
                RepoScreenState.Loading -> it
                is RepoScreenState.Success -> it.copy(dialog = null)
            }
        }
    }

    private fun String.toRepoShim(kind: NovelPluginRepositoryKind?) = ExtensionRepo(
        baseUrl = this,
        name = when (kind) {
            NovelPluginRepositoryKind.LNREADER -> "LNReader JS · ${repoDisplayName(this)}"
            NovelPluginRepositoryKind.MANGAYOMI -> "Mangayomi · ${repoDisplayName(this)}"
            NovelPluginRepositoryKind.IREADER -> "IReader · ${repoDisplayName(this)}"
            NovelPluginRepositoryKind.SHOSETSU -> "Shosetsu · ${repoDisplayName(this)}"
            null -> repoDisplayName(this)
        },
        shortName = null,
        website = this,
        signingKeyFingerprint = "",
    )

    /**
     * A short, readable name for a novel repo URL. Novel repos are stored as plain URLs (no fetched
     * metadata), so we derive the owner segment for GitHub/jsDelivr hosts (e.g. "yuzono",
     * "novelsourcery") and fall back to the host for anything else.
     */
    private fun repoDisplayName(url: String): String {
        val withoutScheme = url.substringAfter("://").trimEnd('/')
        val host = withoutScheme.substringBefore('/')
        val segments = withoutScheme.substringAfter('/', "").split('/').filter { it.isNotBlank() }
        return when {
            // raw.githubusercontent.com/<owner>/<repo>/... or github.com/<owner>/<repo>
            host.contains("githubusercontent.com") || host.contains("github.com") ->
                segments.take(2).joinToString("/").ifBlank { host }
            // cdn.jsdelivr.net/gh/<owner>/<repo>@<ref>/...
            host.contains("jsdelivr") ->
                segments.drop(1).take(2).joinToString("/").ifBlank {
                    segments.firstOrNull() ?: host
                }
            else -> host
        }
    }
}
