package eu.kanade.tachiyomi.extension.manga

import android.content.Context
import android.graphics.drawable.Drawable
import eu.kanade.domain.extension.manga.interactor.TrustMangaExtension
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionInitialization
import eu.kanade.tachiyomi.extension.ExtensionUpdateNotifier
import eu.kanade.tachiyomi.extension.InstallStep
import eu.kanade.tachiyomi.extension.manga.api.MangaExtensionApi
import eu.kanade.tachiyomi.extension.manga.model.MangaExtension
import eu.kanade.tachiyomi.extension.manga.model.MangaLoadResult
import eu.kanade.tachiyomi.extension.manga.util.MangaExtensionInstallReceiver
import eu.kanade.tachiyomi.extension.manga.util.MangaExtensionInstaller
import eu.kanade.tachiyomi.extension.manga.util.MangaExtensionLoader
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import mihon.domain.extensionrepo.model.ExtensionRepoUrl
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.manga.model.StubMangaSource
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.util.Locale

/**
 * The manager of extensions installed as another apk which extend the available sources. It handles
 * the retrieval of remotely available extensions as well as installing, updating and removing them.
 * To avoid malicious distribution, every extension must be signed and it will only be loaded if its
 * signature is trusted, otherwise the user will be prompted with a warning to trust it before being
 * loaded.
 */
class MangaExtensionManager(
    private val context: Context,
    private val preferences: SourcePreferences = Injekt.get(),
    private val trustExtension: TrustMangaExtension = Injekt.get(),
) {

    val scope = CoroutineScope(SupervisorJob())

    private val initialization = ExtensionInitialization(
        scope = scope,
        dispatcher = Dispatchers.IO,
        onFailure = { e -> logcat(LogPriority.ERROR, e) { "Failed to initialize extensions" } },
        block = { initExtensions() },
    )
    val isInitialized: StateFlow<Boolean> = initialization.isInitialized

    /**
     * API where all the available extensions can be found.
     */
    private val api = MangaExtensionApi()

    /**
     * The installer which installs, updates and uninstalls the extensions.
     */
    private val installer by lazy { MangaExtensionInstaller(context) }
    private val extensionRepoRepository: MangaExtensionRepoRepository by injectLazy()

    private val iconMap = mutableMapOf<String, Drawable>()

    /** Origin repository of an install in progress, committed only when the package really updates. */
    private val pendingInstallOrigins = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val installedExtensionsMapFlow = MutableStateFlow(emptyMap<String, MangaExtension.Installed>())
    private val _installedExtensionsFlow = MutableStateFlow(emptyList<MangaExtension.Installed>())
    val installedExtensionsFlow = _installedExtensionsFlow.asStateFlow()

    private val availableExtensionsMapFlow = MutableStateFlow(emptyMap<String, MangaExtension.Available>())
    val availableExtensionsFlow = availableExtensionsMapFlow.mapExtensions(scope)

    // A package can be listed by both a manga repo and a novel repo, sometimes with a different
    // language. Keying available extensions by package alone silently dropped one of the variants.
    private fun MangaExtension.Available.storageKey(): String =
        listOf(pkgName, repoUrl, apkUrl.orEmpty(), lang).joinToString("|")

    private fun findAvailableExtension(
        pkgName: String,
        repoUrl: String? = null,
    ): MangaExtension.Available? {
        val candidates = availableExtensionsMapFlow.value.values.filter { it.pkgName == pkgName }
        if (candidates.isEmpty()) return null
        val normalized = repoUrl?.let { ExtensionRepoUrl.normalize(it) }?.takeIf { it.isNotBlank() }
        return candidates.firstOrNull {
            normalized != null && ExtensionRepoUrl.normalize(it.repoUrl) == normalized
        } ?: candidates.maxWithOrNull(
            compareBy<MangaExtension.Available> { it.versionCode }
                .thenBy { it.libVersion }
                .thenBy { it.versionName },
        )
    }

    private val untrustedExtensionsMapFlow = MutableStateFlow(emptyMap<String, MangaExtension.Untrusted>())
    private val _untrustedExtensionsFlow = MutableStateFlow(emptyList<MangaExtension.Untrusted>())
    val untrustedExtensionsFlow = _untrustedExtensionsFlow.asStateFlow()

    private val extensionsStateLock = Any()
    private val reloadMutex = Mutex()

    private var subLanguagesEnabledOnFirstRun = preferences.enabledLanguages().isSet()

    init {
        MangaExtensionInstallReceiver(InstallationListener()).register(context)
        // Extension constructors are third-party code and can block (for example while the system
        // WebView initializes). Running the load asynchronously keeps this constructor fast, so
        // Injekt's singleton lock is released immediately and never freezes the main thread (ANR).
        initialization.start()
    }

    private fun updateInstalledExtensions(
        transform: (Map<String, MangaExtension.Installed>) -> Map<String, MangaExtension.Installed>,
    ) = synchronized(extensionsStateLock) {
        val updated = transform(installedExtensionsMapFlow.value)
        installedExtensionsMapFlow.value = updated
        _installedExtensionsFlow.value = updated.values.toList()
    }

    private fun updateUntrustedExtensions(
        transform: (Map<String, MangaExtension.Untrusted>) -> Map<String, MangaExtension.Untrusted>,
    ) = synchronized(extensionsStateLock) {
        val updated = transform(untrustedExtensionsMapFlow.value)
        untrustedExtensionsMapFlow.value = updated
        _untrustedExtensionsFlow.value = updated.values.toList()
    }

    fun getExtensionPackage(sourceId: Long): String? {
        return installedExtensionsFlow.value.find { extension ->
            extension.sources.any { it.id == sourceId }
        }
            ?.pkgName
    }

    fun getExtensionPackageAsFlow(sourceId: Long): Flow<String?> {
        return installedExtensionsFlow.map { extensions ->
            extensions.find { extension ->
                extension.sources.any { it.id == sourceId }
            }
                ?.pkgName
        }
    }

    fun getAppIconForSource(sourceId: Long): Drawable? {
        val pkgName = installedExtensionsMapFlow.value.values
            .find { ext ->
                ext.sources.any { it.id == sourceId }
            }
            ?.pkgName
            ?: return null

        iconMap[pkgName]?.let { return it }
        val icon = try {
            MangaExtensionLoader.getMangaExtensionPackageInfoFromPkgName(context, pkgName)
                ?.applicationInfo
                ?.loadIcon(context.packageManager)
        } catch (error: RuntimeException) {
            logcat(LogPriority.WARN, error) { "Failed to load extension icon ($pkgName)" }
            null
        } ?: return null
        iconMap[pkgName] = icon
        return icon
    }

    private var availableExtensionsSourcesData: Map<Long, StubMangaSource> = emptyMap()

    private fun setupAvailableExtensionsSourcesDataMap(extensions: List<MangaExtension.Available>) {
        if (extensions.isEmpty()) return
        availableExtensionsSourcesData = extensions
            .flatMap { ext -> ext.sources.map { it.toStubSource() } }
            .associateBy { it.id }
    }

    fun getSourceData(id: Long) = availableExtensionsSourcesData[id]

    /**
     * Loads and registers the installed extensions.
     */
    private suspend fun initExtensions() {
        reloadInstalledExtensions()
        updatePendingUpdatesCount()
        if (untrustedExtensionsMapFlow.value.isNotEmpty()) {
            // Repair blank repository signing keys from the index and reload untrusted extensions
            // so their sources do not stay missing from Migrate/Home.
            scope.launch {
                if (!needsSigningKeyRepair()) return@launch
                try {
                    api.findExtensions()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logcat(LogPriority.WARN, e) { "Could not repair extension repo signing keys" }
                }
                if (untrustedExtensionsMapFlow.value.isNotEmpty()) {
                    reloadInstalledExtensions()
                    updatePendingUpdatesCount()
                }
            }
        }
    }

    private suspend fun needsSigningKeyRepair(): Boolean = try {
        val reposNeedRepair = extensionRepoRepository.getAll().any { repo ->
            repo.signingKeyFingerprint.isBlank() ||
                repo.signingKeyFingerprint.startsWith("NOFINGERPRINT")
        }
        reposNeedRepair ||
            preferences.novelExtensionRepos().get()
                .map { ExtensionRepoUrl.normalize(it) }
                .any { url ->
                    if (url.isBlank()) return@any false
                    val fingerprint = preferences.snapshotNovelRepoFingerprints()[url]
                    fingerprint == null ||
                        fingerprint.isBlank() ||
                        fingerprint.startsWith("NOFINGERPRINT")
                }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }

    private suspend fun reloadInstalledExtensions() {
        reloadMutex.withLock {
            val extensions = MangaExtensionLoader.loadMangaExtensions(context)

            val installed = extensions
                .filterIsInstance<MangaLoadResult.Success>()
                .associate { result ->
                    val extension = result.extension
                    val origin = preferences.installedExtensionOrigin(extension.pkgName)
                    extension.pkgName to if (origin != null) extension.copy(repoUrl = origin) else extension
                }
            val untrusted = extensions
                .filterIsInstance<MangaLoadResult.Untrusted>()
                .associate { it.extension.pkgName to it.extension }

            updateInstalledExtensions { installed }
            updateUntrustedExtensions { untrusted }
        }
    }

    /**
     * Finds the available extensions in the [api] and updates [availableExtensionsMapFlow].
     * Returns the available list so callers can reuse the same snapshot the update flags used.
     */
    suspend fun findAvailableExtensions(showErrorToast: Boolean = true): List<MangaExtension.Available> {
        reloadInstalledExtensions()

        val extensions: List<MangaExtension.Available> = try {
            api.findExtensions()
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            if (showErrorToast) {
                withUIContext { context.toast(MR.strings.extension_api_error) }
            }
            emptyList()
        }

        enableAdditionalSubLanguages(extensions)

        // The API may have repaired a missing repository signing key from the index. Reload the
        // installed extensions once so they stop appearing as untrusted/not installed.
        if (untrustedExtensionsMapFlow.value.isNotEmpty()) {
            reloadInstalledExtensions()
        }

        availableExtensionsMapFlow.value = extensions.associateBy { it.storageKey() }
        updatedInstalledExtensionsStatuses(extensions)
        setupAvailableExtensionsSourcesDataMap(extensions)
        return extensions
    }

    /** Installed manga/novel extensions the latest check flagged as having an update. */
    fun installedExtensionsWithUpdate(): List<MangaExtension.Installed> =
        installedExtensionsMapFlow.value.values.filter { it.hasUpdate }

    /**
     * Enables the additional sub-languages in the app first run. This addresses
     * the issue where users still need to enable some specific languages even when
     * the device language is inside that major group. As an example, if a user
     * has a zh device language, the app will also enable zh-Hans and zh-Hant.
     *
     * If the user have already changed the enabledLanguages preference value once,
     * the new languages will not be added to respect the user enabled choices.
     */
    private fun enableAdditionalSubLanguages(extensions: List<MangaExtension.Available>) {
        if (subLanguagesEnabledOnFirstRun || extensions.isEmpty()) {
            return
        }

        // Use the source lang as some aren't present on the extension level.
        val availableLanguages = extensions
            .flatMap(MangaExtension.Available::sources)
            .distinctBy(MangaExtension.Available.MangaSource::lang)
            .map(MangaExtension.Available.MangaSource::lang)

        val deviceLanguage = Locale.getDefault().language
        val defaultLanguages = preferences.enabledLanguages().defaultValue()
        val languagesToEnable = availableLanguages.filter {
            it != deviceLanguage && it.startsWith(deviceLanguage)
        }

        preferences.enabledLanguages().set(defaultLanguages + languagesToEnable)
        subLanguagesEnabledOnFirstRun = true
    }

    /**
     * Sets the update field of the installed extensions with the given [availableExtensions].
     *
     * @param availableExtensions The list of extensions given by the [api].
     */
    private fun updatedInstalledExtensionsStatuses(
        availableExtensions: List<MangaExtension.Available>,
    ) {
        if (availableExtensions.isEmpty()) {
            preferences.mangaExtensionUpdatesCount().set(0)
            if (preferences.animeExtensionUpdatesCount().get() == 0) {
                ExtensionUpdateNotifier(context).dismiss()
            }
            return
        }

        val installedExtensionsMap = installedExtensionsMapFlow.value.toMutableMap()
        var changed = false

        for ((pkgName, extension) in installedExtensionsMap) {
            val candidates = availableExtensions.filter { it.pkgName == pkgName }
            val origin = extension.repoUrl?.takeIf { it.isNotBlank() }
                ?: preferences.installedExtensionOrigin(pkgName)
            val normalizedOrigin = origin?.let { ExtensionRepoUrl.normalize(it) }?.takeIf { it.isNotBlank() }
            // Match the repo the installed extension came from first, so a manga listing cannot
            // overwrite the update state of a novel extension with the same package name.
            val availableExt = candidates.firstOrNull {
                normalizedOrigin != null && ExtensionRepoUrl.normalize(it.repoUrl) == normalizedOrigin
            } ?: candidates.maxWithOrNull(
                compareBy<MangaExtension.Available> { it.versionCode }
                    .thenBy { it.libVersion }
                    .thenBy { it.versionName },
            )
            val resolvedOrigin = normalizedOrigin
                ?: availableExt?.repoUrl?.let { ExtensionRepoUrl.normalize(it) }?.takeIf { it.isNotBlank() }
            if (resolvedOrigin != null) {
                preferences.rememberInstalledExtensionOrigin(pkgName, resolvedOrigin)
            }

            val updated = if (availableExt == null) {
                extension.copy(
                    isObsolete = true,
                    hasUpdate = false,
                    repoUrl = resolvedOrigin ?: extension.repoUrl,
                )
            } else {
                extension.copy(
                    hasUpdate = extension.updateExists(availableExt),
                    isObsolete = false,
                    repoUrl = resolvedOrigin ?: extension.repoUrl,
                )
            }
            if (updated != extension) {
                installedExtensionsMap[pkgName] = updated
                changed = true
            }
        }
        if (changed) {
            updateInstalledExtensions { installedExtensionsMap }
        }
        updatePendingUpdatesCount()
    }

    /**
     * Returns a flow of the installation process for the given extension. It will complete
     * once the extension is installed or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The extension to be installed.
     */
    fun installExtension(extension: MangaExtension.Available): Flow<InstallStep> {
        val origin = ExtensionRepoUrl.normalize(extension.repoUrl)
        if (origin.isNotBlank()) pendingInstallOrigins[extension.pkgName] = origin
        return installer.downloadAndInstall(api.getApkUrl(extension), extension)
            .onEach { step ->
                if (step == InstallStep.Error) pendingInstallOrigins.remove(extension.pkgName, origin)
            }
    }

    /**
     * Returns a flow of the installation process for the given extension. It will complete
     * once the extension is updated or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The extension to be updated.
     */
    fun updateExtension(extension: MangaExtension.Installed): Flow<InstallStep> {
        val availableExt = findAvailableExtension(extension.pkgName, extension.repoUrl) ?: return emptyFlow()
        return installExtension(availableExt)
    }

    fun cancelInstallUpdateExtension(extension: MangaExtension) {
        pendingInstallOrigins.remove(extension.pkgName)
        installer.cancelInstall(extension.pkgName)
    }

    /**
     * Sets to "installing" status of an extension installation.
     *
     * @param downloadId The id of the download.
     */
    fun setInstalling(downloadId: Long) {
        installer.updateInstallStep(downloadId, InstallStep.Installing)
    }

    fun updateInstallStep(downloadId: Long, step: InstallStep): Boolean {
        return installer.updateInstallStep(downloadId, step)
    }

    fun isInstallActive(downloadId: Long): Boolean {
        return installer.isActiveDownload(downloadId)
    }

    /**
     * Uninstalls the extension that matches the given package name.
     *
     * @param extension The extension to uninstall.
     */
    fun uninstallExtension(extension: MangaExtension) {
        installer.uninstallApk(extension.pkgName)
    }

    /**
     * Adds the given extension to the list of trusted extensions. It also loads in background the
     * now trusted extensions.
     *
     * @param extension the extension to trust
     */
    suspend fun trust(extension: MangaExtension.Untrusted) {
        untrustedExtensionsMapFlow.value[extension.pkgName] ?: return

        trustExtension.trust(extension.pkgName, extension.versionCode, extension.signatureHash)

        updateUntrustedExtensions { it - extension.pkgName }

        when (val loaded = MangaExtensionLoader.loadMangaExtensionFromPkgName(context, extension.pkgName)) {
            is MangaLoadResult.Success -> registerNewExtension(loaded.extension)
            is MangaLoadResult.Untrusted -> updateUntrustedExtensions { it + loaded.extension }
            else -> Unit
        }
        updatePendingUpdatesCount()
    }

    /**
     * Registers the given extension in this and the source managers.
     *
     * @param extension The extension to be registered.
     */
    private fun registerNewExtension(extension: MangaExtension.Installed) {
        val prepared = extension.withInstalledOrigin()
        updateInstalledExtensions { it + prepared.withUpdateCheck() }
    }

    /**
     * Registers the given updated extension in this and the source managers previously removing
     * the outdated ones.
     *
     * @param extension The extension to be registered.
     */
    private fun registerUpdatedExtension(extension: MangaExtension.Installed) {
        val prepared = extension.withInstalledOrigin()
        updateInstalledExtensions { it + prepared.withUpdateCheck() }
    }

    private fun MangaExtension.Installed.withInstalledOrigin(): MangaExtension.Installed {
        val origin = pendingInstallOrigins.remove(pkgName)?.takeIf { it.isNotBlank() }
            ?: preferences.installedExtensionOrigin(pkgName)
            ?: repoUrl?.let { ExtensionRepoUrl.normalize(it) }?.takeIf { it.isNotBlank() }
            ?: findAvailableExtension(pkgName)?.repoUrl?.let { ExtensionRepoUrl.normalize(it) }
        if (origin != null) {
            preferences.rememberInstalledExtensionOrigin(pkgName, origin)
        }
        return copy(repoUrl = origin ?: repoUrl)
    }

    /**
     * Unregisters the extension in this and the source managers given its package name. Note this
     * method is called for every uninstalled application in the system.
     *
     * @param pkgName The package name of the uninstalled application.
     */
    private fun unregisterExtension(pkgName: String) {
        updateInstalledExtensions { it - pkgName }
        updateUntrustedExtensions { it - pkgName }
        pendingInstallOrigins.remove(pkgName)
        preferences.forgetInstalledExtensionOrigin(pkgName)
    }

    /**
     * Listener which receives events of the extensions being installed, updated or removed.
     */
    private inner class InstallationListener : MangaExtensionInstallReceiver.Listener {

        override fun onExtensionInstalled(extension: MangaExtension.Installed) {
            registerNewExtension(extension)
            updatePendingUpdatesCount()
        }

        override fun onExtensionUpdated(extension: MangaExtension.Installed) {
            registerUpdatedExtension(extension)
            updatePendingUpdatesCount()
        }

        override fun onExtensionUntrusted(extension: MangaExtension.Untrusted) {
            updateInstalledExtensions { it - extension.pkgName }
            updateUntrustedExtensions { it + extension }
            updatePendingUpdatesCount()
        }

        override fun onPackageUninstalled(pkgName: String) {
            MangaExtensionLoader.uninstallPrivateExtension(context, pkgName)
            unregisterExtension(pkgName)
            updatePendingUpdatesCount()
        }
    }

    /**
     * Extension method to set the update field of an installed extension.
     */
    private fun MangaExtension.Installed.withUpdateCheck(): MangaExtension.Installed {
        val origin = repoUrl?.takeIf { it.isNotBlank() }
            ?: preferences.installedExtensionOrigin(pkgName)
        val available = findAvailableExtension(pkgName, origin) ?: return copy(repoUrl = origin ?: repoUrl)
        return copy(
            hasUpdate = updateExists(available),
            repoUrl = origin ?: available.repoUrl,
        )
    }

    private fun MangaExtension.Installed.updateExists(
        availableExtension: MangaExtension.Available? = null,
    ): Boolean {
        val availableExt = availableExtension
            ?: findAvailableExtension(pkgName)
            ?: return false

        // Ignore "updates" with a lower versionCode: PackageInstaller rejects them as downgrades.
        return availableExt.versionCode > versionCode ||
            (availableExt.versionCode == versionCode && availableExt.libVersion > libVersion)
    }

    private fun updatePendingUpdatesCount() {
        val pendingUpdateCount = installedExtensionsMapFlow.value.values.count { it.hasUpdate }
        preferences.mangaExtensionUpdatesCount().set(pendingUpdateCount)
        if (pendingUpdateCount == 0 && preferences.animeExtensionUpdatesCount().get() == 0) {
            ExtensionUpdateNotifier(context).dismiss()
        }
    }

    private operator fun <T : MangaExtension> Map<String, T>.plus(extension: T) = plus(extension.pkgName to extension)

    private fun <T : MangaExtension> StateFlow<Map<String, T>>.mapExtensions(
        scope: CoroutineScope,
    ): StateFlow<List<T>> {
        return map { it.values.toList() }.stateIn(scope, SharingStarted.Lazily, value.values.toList())
    }
}
