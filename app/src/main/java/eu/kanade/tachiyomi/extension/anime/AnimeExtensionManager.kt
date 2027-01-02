package eu.kanade.tachiyomi.extension.anime

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import eu.kanade.domain.extension.anime.interactor.TrustAnimeExtension
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionInitialization
import eu.kanade.tachiyomi.extension.ExtensionUpdateNotifier
import eu.kanade.tachiyomi.extension.InstallStep
import eu.kanade.tachiyomi.extension.anime.api.AnimeExtensionApi
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.anime.model.AnimeLoadResult
import eu.kanade.tachiyomi.extension.anime.util.AnimeExtensionInstallReceiver
import eu.kanade.tachiyomi.extension.anime.util.AnimeExtensionInstaller
import eu.kanade.tachiyomi.extension.anime.util.AnimeExtensionLoader
import eu.kanade.tachiyomi.util.lang.Hash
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
import mihon.domain.extensionrepo.anime.interactor.GetAnimeExtensionRepo
import mihon.domain.extensionrepo.model.ExtensionRepoUrl
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.anime.model.StubAnimeSource
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.util.Locale

/**
 * The manager of anime extensions installed as another apk which extend the available sources. It handles
 * the retrieval of remotely available anime extensions as well as installing, updating and removing them.
 * To avoid malicious distribution, every anime extension must be signed and it will only be loaded if its
 * signature is trusted, otherwise the user will be prompted with a warning to trust it before being
 * loaded.
 *
 * @param context The application context.
 * @param preferences The application preferences.
 */
class AnimeExtensionManager(
    private val context: Context,
    private val preferences: SourcePreferences = Injekt.get(),
    private val trustExtension: TrustAnimeExtension = Injekt.get(),
) {

    val scope = CoroutineScope(SupervisorJob())

    private val initialization = ExtensionInitialization(
        scope = scope,
        dispatcher = Dispatchers.IO,
        onFailure = { e -> logcat(LogPriority.ERROR, e) { "Failed to initialize extensions" } },
        block = { initAnimeExtensions() },
    )
    val isInitialized: StateFlow<Boolean> = initialization.isInitialized

    /**
     * API where all the available anime extensions can be found.
     */
    private val api = AnimeExtensionApi()

    private val getExtensionRepo: GetAnimeExtensionRepo by injectLazy()

    /**
     * The installer which installs, updates and uninstalls the anime extensions.
     */
    private val installer by lazy { AnimeExtensionInstaller(context) }

    private val iconMap = mutableMapOf<String, Drawable>()

    /** Origin repository of an install in progress, committed only when the package really updates. */
    private val pendingInstallOrigins = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val installedExtensionsMapFlow = MutableStateFlow(emptyMap<String, AnimeExtension.Installed>())
    private val _installedExtensionsFlow = MutableStateFlow(emptyList<AnimeExtension.Installed>())
    val installedExtensionsFlow = _installedExtensionsFlow.asStateFlow()

    private val availableExtensionsMapFlow = MutableStateFlow(emptyMap<String, AnimeExtension.Available>())
    val availableExtensionsFlow = availableExtensionsMapFlow.mapExtensions(scope)

    private val untrustedExtensionsMapFlow = MutableStateFlow(emptyMap<String, AnimeExtension.Untrusted>())
    private val _untrustedExtensionsFlow = MutableStateFlow(emptyList<AnimeExtension.Untrusted>())
    val untrustedExtensionsFlow = _untrustedExtensionsFlow.asStateFlow()

    private val extensionsStateLock = Any()
    private val reloadMutex = Mutex()

    private var subLanguagesEnabledOnFirstRun = preferences.enabledLanguages().isSet()

    init {
        AnimeExtensionInstallReceiver(AnimeInstallationListener()).register(context)
        // Extension constructors are third-party code and can block (for example while the system
        // WebView initializes). Running the load asynchronously keeps this constructor fast, so
        // Injekt's singleton lock is released immediately and never freezes the main thread (ANR).
        initialization.start()
    }

    private fun updateInstalledExtensions(
        transform: (Map<String, AnimeExtension.Installed>) -> Map<String, AnimeExtension.Installed>,
    ) = synchronized(extensionsStateLock) {
        val updated = transform(installedExtensionsMapFlow.value)
        installedExtensionsMapFlow.value = updated
        _installedExtensionsFlow.value = updated.values.toList()
    }

    private fun updateUntrustedExtensions(
        transform: (Map<String, AnimeExtension.Untrusted>) -> Map<String, AnimeExtension.Untrusted>,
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
            AnimeExtensionLoader.getAnimeExtensionPackageInfoFromPkgName(context, pkgName)
                ?.applicationInfo
                ?.loadIcon(context.packageManager)
        } catch (error: RuntimeException) {
            logcat(LogPriority.WARN, error) { "Failed to load extension icon ($pkgName)" }
            null
        } ?: return null
        iconMap[pkgName] = icon
        return icon
    }

    private var availableAnimeExtensionsSourcesData: Map<Long, StubAnimeSource> = emptyMap()

    private fun setupAvailableAnimeExtensionsSourcesDataMap(
        animeextensions: List<AnimeExtension.Available>,
    ) {
        if (animeextensions.isEmpty()) return
        availableAnimeExtensionsSourcesData = animeextensions
            .flatMap { ext -> ext.sources.map { it.toStubSource() } }
            .associateBy { it.id }
    }

    fun getSourceData(id: Long) = availableAnimeExtensionsSourcesData[id]

    /**
     * Loads and registers the installed animeextensions.
     */
    private suspend fun initAnimeExtensions() {
        reloadInstalledExtensions()
        // Installed extensions are loaded fresh, so any update count/notification left over from
        // a previous session (e.g., after updating them from another app) is stale until rechecked.
        updatePendingUpdatesCount()
        if (untrustedExtensionsMapFlow.value.isNotEmpty()) {
            // A repo whose metadata fetch failed earlier can have a blank signing key. Reading the
            // repository index repairs it from the index metadata; reload so those extensions are
            // registered as installed sources again.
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
        getExtensionRepo.getAll().any { repo ->
            repo.signingKeyFingerprint.isBlank() ||
                repo.signingKeyFingerprint.startsWith("NOFINGERPRINT")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }

    /**
     * Reloads the installed/untrusted extensions from the package manager. Unlike [initAnimeExtensions]
     * this can be called later, so updates installed outside the app (another app, adb, ...) are seen
     * without having to restart the process.
     */
    private suspend fun reloadInstalledExtensions() {
        reloadMutex.withLock {
            val animeextensions = AnimeExtensionLoader.loadExtensions(context)

            val installed = animeextensions
                .filterIsInstance<AnimeLoadResult.Success>()
                .associate { result ->
                    val extension = result.extension
                    val origin = preferences.installedExtensionOrigin(extension.pkgName)
                    extension.pkgName to if (origin != null) extension.copy(repoUrl = origin) else extension
                }
            val untrusted = animeextensions
                .filterIsInstance<AnimeLoadResult.Untrusted>()
                .associate { it.extension.pkgName to it.extension }

            updateInstalledExtensions { installed }
            updateUntrustedExtensions { untrusted }
        }
    }

    /**
     * Finds the available anime extensions in the [api] and updates [availableExtensionsMapFlow].
     * Returns the canonical candidate list (one entry per package, repository/signature aware).
     */
    suspend fun findAvailableExtensions(showErrorToast: Boolean = true): List<AnimeExtension.Available> {
        // PackageManager is the source of truth for installed versions: refresh it so updates
        // installed by another app (or a missed package broadcast) don't keep showing as pending.
        reloadInstalledExtensions()

        val extensions: List<AnimeExtension.Available> = try {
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

        // Several repositories can list the same package (for example a mirror/old fork and the
        // current repo, possibly signed with different keys). Pick one canonical candidate per
        // package so the update check, the UI, the update badge and the APK we install all refer to
        // the same repository/version.
        val selected = selectAvailableExtensions(extensions)
        availableExtensionsMapFlow.value = selected
        updatedInstalledAnimeExtensionsStatuses(selected.values.toList())
        setupAvailableAnimeExtensionsSourcesDataMap(selected.values.toList())
        return selected.values.toList()
    }

    /** Installed anime extensions the latest canonical check flagged as having an update. */
    fun installedExtensionsWithUpdate(): List<AnimeExtension.Installed> =
        installedExtensionsMapFlow.value.values.filter { it.hasUpdate }

    /**
     * Collapses duplicate package names across repositories. When the package is already installed,
     * repositories whose signing key matches the installed APK are preferred, then the highest
     * version, so an update never downloads an older/differently-signed build from another repo.
     */
    private suspend fun selectAvailableExtensions(
        extensions: List<AnimeExtension.Available>,
    ): Map<String, AnimeExtension.Available> {
        if (extensions.isEmpty()) return emptyMap()
        val fingerprintsByRepo = runCatching {
            getExtensionRepo.getAll().associate { repo ->
                ExtensionRepoUrl.normalize(repo.baseUrl) to repo.signingKeyFingerprint.trim().lowercase()
            }
        }.getOrDefault(emptyMap())
        val origins = extensions.map { it.pkgName }.distinct()
            .associateWith { preferences.installedExtensionOrigin(it) }

        return extensions.groupBy { it.pkgName }.mapValues { (pkgName, candidates) ->
            val installedSigners = getInstalledExtensionSigners(pkgName)
            val origin = origins[pkgName]?.let { ExtensionRepoUrl.normalize(it) }
            val comparator = compareBy<AnimeExtension.Available> { candidate ->
                val fingerprint = fingerprintsByRepo[ExtensionRepoUrl.normalize(candidate.repoUrl)].orEmpty()
                when {
                    installedSigners.isEmpty() || fingerprint.isEmpty() -> 1
                    fingerprint in installedSigners -> 2
                    else -> 0
                }
            }
                .thenBy { it.versionCode }
                .thenBy { it.libVersion }
                .thenBy { it.versionName }
                // Same version in two mirrors: keep the repository the extension came from.
                .thenBy { candidate ->
                    if (origin != null && ExtensionRepoUrl.normalize(candidate.repoUrl) == origin) 1 else 0
                }
            candidates.maxWithOrNull(comparator)!!
        }
    }

    private fun getInstalledExtensionSigners(pkgName: String): Set<String> {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            val legacySignaturesFlag = PackageManager.GET_SIGNATURES
            legacySignaturesFlag
        }
        val sharedInfo = runCatching {
            context.packageManager.getPackageInfo(pkgName, flags)
        }.getOrNull()
        val privateFile = File(File(context.filesDir, "exts"), "$pkgName.ext")
        val privateInfo = if (privateFile.isFile) {
            runCatching {
                context.packageManager.getPackageArchiveInfo(privateFile.absolutePath, flags)
            }.getOrNull()
        } else {
            null
        }
        return listOfNotNull(sharedInfo, privateInfo)
            .flatMap { getSignerHashes(it) }
            .toSet()
    }

    private fun getSignerHashes(pkgInfo: PackageInfo): List<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return emptyList()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        } ?: return emptyList()
        return signatures.map { Hash.sha256(it.toByteArray()).lowercase() }
    }

    /**
     * Enables the additional sub-languages in the app first run. This addresses
     * the issue where users still need to enable some specific languages even when
     * the device language is inside that major group. As an example, if a user
     * has a zh device language, the app will also enable zh-Hans and zh-Hant.
     *
     * If the user have already changed the enabledLanguages preference value once,
     * the new languages will not be added to respect the user enabled choices.
     */
    private fun enableAdditionalSubLanguages(animeextensions: List<AnimeExtension.Available>) {
        if (subLanguagesEnabledOnFirstRun || animeextensions.isEmpty()) {
            return
        }

        // Use the source lang as some aren't present on the animeextension level.
        val availableLanguages = animeextensions
            .flatMap(AnimeExtension.Available::sources)
            .distinctBy(AnimeExtension.Available.AnimeSource::lang)
            .map(AnimeExtension.Available.AnimeSource::lang)

        val deviceLanguage = Locale.getDefault().language
        val defaultLanguages = preferences.enabledLanguages().defaultValue()
        val languagesToEnable = availableLanguages.filter {
            it != deviceLanguage && it.startsWith(deviceLanguage)
        }

        preferences.enabledLanguages().set(defaultLanguages + languagesToEnable)
        subLanguagesEnabledOnFirstRun = true
    }

    /**
     * Sets the update field of the installed animeextensions with the given [availableExtensions].
     *
     * @param availableExtensions The list of animeextensions given by the [api].
     */
    private fun updatedInstalledAnimeExtensionsStatuses(
        availableExtensions: List<AnimeExtension.Available>,
    ) {
        if (availableExtensions.isEmpty()) {
            preferences.animeExtensionUpdatesCount().set(0)
            if (preferences.mangaExtensionUpdatesCount().get() == 0) {
                ExtensionUpdateNotifier(context).dismiss()
            }
            return
        }

        val installedExtensionsMap = installedExtensionsMapFlow.value.toMutableMap()
        val availableByPkg = availableExtensions.associateBy { it.pkgName }
        var changed = false

        for ((pkgName, extension) in installedExtensionsMap) {
            val availableExt = availableByPkg[pkgName]
            // Keep the repository the installed APK came from. Availability checks can prefer a
            // newer mirror, but they must not relabel the installed row (it flips back after the
            // update and users cannot tell which repository owns their extension).
            val origin = extension.repoUrl?.takeIf { it.isNotBlank() }
                ?: preferences.installedExtensionOrigin(pkgName)
                ?: availableExt?.repoUrl
            if (origin != null) {
                preferences.rememberInstalledExtensionOrigin(pkgName, origin)
            }

            val updated = if (availableExt == null) {
                extension.copy(
                    isObsolete = true,
                    hasUpdate = false,
                    repoUrl = origin ?: extension.repoUrl,
                )
            } else {
                extension.copy(
                    hasUpdate = extension.updateExists(availableExt),
                    isObsolete = false,
                    repoUrl = origin ?: extension.repoUrl,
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
     * Returns a flow of the installation process for the given anime extension. It will complete
     * once the anime extension is installed or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The anime extension to be installed.
     */
    fun installExtension(extension: AnimeExtension.Available): Flow<InstallStep> {
        val origin = ExtensionRepoUrl.normalize(extension.repoUrl)
        if (origin.isNotBlank()) pendingInstallOrigins[extension.pkgName] = origin
        return installer.downloadAndInstall(api.getApkUrl(extension), extension)
            .onEach { step ->
                if (step == InstallStep.Error) pendingInstallOrigins.remove(extension.pkgName, origin)
            }
    }

    /**
     * Returns a flow of the installation process for the given anime extension. It will complete
     * once the anime extension is updated or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The anime extension to be updated.
     */
    fun updateExtension(extension: AnimeExtension.Installed): Flow<InstallStep> {
        val availableExt = availableExtensionsMapFlow.value[extension.pkgName] ?: return emptyFlow()
        return installExtension(availableExt)
    }

    fun cancelInstallUpdateExtension(extension: AnimeExtension) {
        pendingInstallOrigins.remove(extension.pkgName)
        installer.cancelInstall(extension.pkgName)
    }

    /**
     * Sets to "installing" status of an anime extension installation.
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
     * Uninstalls the anime extension that matches the given package name.
     *
     * @param extension The extension to uninstall.
     */
    fun uninstallExtension(extension: AnimeExtension) {
        installer.uninstallApk(extension.pkgName)
    }

    /**
     * Adds the given extension to the list of trusted extensions. It also loads in background the
     * now trusted extensions.
     *
     * @param extension the extension to trust
     */
    suspend fun trust(extension: AnimeExtension.Untrusted) {
        untrustedExtensionsMapFlow.value[extension.pkgName] ?: return

        trustExtension.trust(extension.pkgName, extension.versionCode, extension.signatureHash)

        updateUntrustedExtensions { it - extension.pkgName }

        when (val loaded = AnimeExtensionLoader.loadExtensionFromPkgName(context, extension.pkgName)) {
            is AnimeLoadResult.Success -> registerNewExtension(loaded.extension)
            is AnimeLoadResult.Untrusted -> updateUntrustedExtensions { it + loaded.extension }
            else -> Unit
        }
        updatePendingUpdatesCount()
    }

    /**
     * Registers the given anime extension in this and the source managers.
     *
     * @param extension The anime extension to be registered.
     */
    private fun registerNewExtension(extension: AnimeExtension.Installed) {
        val prepared = extension.withInstalledOrigin()
        updateInstalledExtensions { it + prepared.withUpdateCheck() }
    }

    /**
     * Registers the given updated anime extension in this and the source managers previously removing
     * the outdated ones.
     *
     * @param extension The anime extension to be registered.
     */
    private fun registerUpdatedExtension(extension: AnimeExtension.Installed) {
        val prepared = extension.withInstalledOrigin()
        updateInstalledExtensions { it + prepared.withUpdateCheck() }
    }

    /**
     * Resolves and stores the repository this package actually came from. A pending install origin
     * (successful package broadcast) wins, then the persisted origin; existing installs without one
     * are associated with the canonical repository once and stay there.
     */
    private fun AnimeExtension.Installed.withInstalledOrigin(): AnimeExtension.Installed {
        val origin = pendingInstallOrigins.remove(pkgName)?.takeIf { it.isNotBlank() }
            ?: preferences.installedExtensionOrigin(pkgName)
            ?: repoUrl?.let { ExtensionRepoUrl.normalize(it) }?.takeIf { it.isNotBlank() }
            ?: availableExtensionsMapFlow.value[pkgName]?.repoUrl
                ?.let { ExtensionRepoUrl.normalize(it) }
                ?.takeIf { it.isNotBlank() }
        if (origin != null) {
            preferences.rememberInstalledExtensionOrigin(pkgName, origin)
        }
        return copy(repoUrl = origin ?: repoUrl)
    }

    /**
     * Unregisters the animeextension in this and the source managers given its package name. Note this
     * method is called for every uninstalled application in the system.
     *
     * @param pkgName The package name of the uninstalled application.
     */
    private fun unregisterAnimeExtension(pkgName: String) {
        updateInstalledExtensions { it - pkgName }
        updateUntrustedExtensions { it - pkgName }
        pendingInstallOrigins.remove(pkgName)
        preferences.forgetInstalledExtensionOrigin(pkgName)
    }

    /**
     * Listener which receives events of the anime extensions being installed, updated or removed.
     */
    private inner class AnimeInstallationListener : AnimeExtensionInstallReceiver.Listener {

        override fun onExtensionInstalled(extension: AnimeExtension.Installed) {
            registerNewExtension(extension)
            updatePendingUpdatesCount()
        }

        override fun onExtensionUpdated(extension: AnimeExtension.Installed) {
            registerUpdatedExtension(extension)
            updatePendingUpdatesCount()
        }

        override fun onExtensionUntrusted(extension: AnimeExtension.Untrusted) {
            updateInstalledExtensions { it - extension.pkgName }
            updateUntrustedExtensions { it + extension }
            updatePendingUpdatesCount()
        }

        override fun onPackageUninstalled(pkgName: String) {
            AnimeExtensionLoader.uninstallPrivateExtension(context, pkgName)
            unregisterAnimeExtension(pkgName)
            updatePendingUpdatesCount()
        }

        override fun onExtensionLoadError(pkgName: String) {
            this@AnimeExtensionManager.onExtensionLoadError()
        }
    }

    /**
     * AnimeExtension method to set the update field of an installed anime extension.
     */
    private fun AnimeExtension.Installed.withUpdateCheck(): AnimeExtension.Installed {
        val origin = repoUrl?.takeIf { it.isNotBlank() }
            ?: preferences.installedExtensionOrigin(pkgName)
            ?: availableExtensionsMapFlow.value[pkgName]?.repoUrl
        val available = availableExtensionsMapFlow.value[pkgName]
        return copy(
            hasUpdate = updateExists(available),
            repoUrl = origin,
        )
    }

    private fun AnimeExtension.Installed.updateExists(
        availableExtension: AnimeExtension.Available? = null,
    ): Boolean {
        val availableExt = availableExtension
            ?: availableExtensionsMapFlow.value[pkgName]
            ?: return false

        // Only offer updates that the system package installer will accept. A newer lib with a
        // lower versionCode is a downgrade and PackageInstaller rejects it, which used to leave a
        // permanent "update pending" entry whose retry could never succeed.
        return availableExt.versionCode > versionCode ||
            (availableExt.versionCode == versionCode && availableExt.libVersion > libVersion)
    }

    private fun updatePendingUpdatesCount() {
        val pendingUpdateCount = installedExtensionsMapFlow.value.values.count { it.hasUpdate }
        preferences.animeExtensionUpdatesCount().set(pendingUpdateCount)
        if (pendingUpdateCount == 0 && preferences.mangaExtensionUpdatesCount().get() == 0) {
            ExtensionUpdateNotifier(context).dismiss()
        }
    }

    /**
     * Called when a package was added/replaced but failed to load. Reloading drops the stale
     * installed entry instead of leaving an obsolete update badge behind.
     */
    fun onExtensionLoadError() {
        scope.launch(Dispatchers.IO) {
            try {
                reloadInstalledExtensions()
                updatePendingUpdatesCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Failed to reload extensions after a load error" }
            }
        }
    }

    private operator fun <T : AnimeExtension> Map<String, T>.plus(extension: T) = plus(extension.pkgName to extension)

    private fun <T : AnimeExtension> StateFlow<Map<String, T>>.mapExtensions(
        scope: CoroutineScope,
    ): StateFlow<List<T>> {
        return map { it.values.toList() }.stateIn(scope, SharingStarted.Lazily, value.values.toList())
    }
}
