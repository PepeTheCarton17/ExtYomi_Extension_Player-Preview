package eu.kanade.tachiyomi.extension.anime.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.extension.InstallStep
import eu.kanade.tachiyomi.extension.anime.AnimeExtensionManager
import eu.kanade.tachiyomi.extension.anime.installer.InstallerAnime
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.system.hasMiuiPackageInstaller
import eu.kanade.tachiyomi.util.system.isPackageInstalled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import logcat.LogPriority
import okhttp3.CacheControl
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * The installer which installs, updates and uninstalls the extensions.
 *
 * The APK is downloaded with the app's own network client (OkHttp) rather than the system
 * DownloadManager, which is unreliable on some devices (it can stall forever, or fail if a
 * previous download left the destination file behind). Once downloaded, it's handed to the same
 * installer path (PackageInstaller/Shizuku/private) as before.
 *
 * @param context The application context.
 */
internal class AnimeExtensionInstaller(private val context: Context) {

    private data class StartedSession(
        val previousId: Long?,
        val id: Long,
        val stateFlow: MutableStateFlow<InstallStep>,
        val job: Job,
    )

    private val network: NetworkHelper by injectLazy()

    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val lock = Any()

    /**
     * The currently requested downloads, with the package name (unique id) as key, and a synthetic
     * download id as value.
     */
    private val activeDownloads = hashMapOf<String, Long>()

    private val downloadsStateFlows = hashMapOf<Long, MutableStateFlow<InstallStep>>()

    private val downloadJobs = hashMapOf<Long, Job>()

    private val idCounter = AtomicLong(1)

    private val extensionInstaller = Injekt.get<BasePreferences>().extensionInstaller()

    /**
     * Downloads the given extension's APK (via OkHttp) and installs it, returning a flow of its
     * step in the installation process.
     *
     * @param url The url of the apk.
     * @param extension The extension to install.
     */
    fun downloadAndInstall(url: String, extension: AnimeExtension): Flow<InstallStep> {
        val pkgName = extension.pkgName

        val session = synchronized(lock) {
            val previousId = activeDownloads.remove(pkgName)
            if (previousId != null) {
                downloadJobs.remove(previousId)?.cancel()
                downloadsStateFlows.remove(previousId)?.let { oldFlow ->
                    if (!oldFlow.value.isCompleted()) {
                        oldFlow.value = InstallStep.Idle
                    }
                }
                apkFileFor(pkgName, previousId).delete()
            }

            val id = idCounter.getAndIncrement()
            val stateFlow = MutableStateFlow(InstallStep.Pending)
            val job = downloadScope.launch(start = CoroutineStart.LAZY) {
                var apkFile: File? = null
                try {
                    if (!updateInstallStep(id, InstallStep.Downloading)) return@launch
                    // pkgName can be a synthetic UI key (e.g. includes repo URL/lang) when installing
                    // from the browse list; apkFile sanitizes it so the temp file name is always safe.
                    val file = apkFileFor(pkgName, id)
                    apkFile = file
                    try {
                        // Bypass the HTTP cache: a stale/partial cached response must never be reused
                        // when retrying an extension update.
                        val request = GET(url).newBuilder()
                            .cacheControl(CacheControl.FORCE_NETWORK)
                            .build()
                        network.client.newCall(request).awaitSuccess().use { response ->
                            response.body.byteStream().use { input ->
                                file.outputStream().use { output -> input.copyTo(output) }
                            }
                        }
                        val downloadedPackage = context.packageManager
                            .getPackageArchiveInfo(file.absolutePath, 0)
                            ?.packageName
                        if (downloadedPackage != pkgName) {
                            throw IllegalStateException(
                                "Downloaded APK package '$downloadedPackage' does not match $pkgName",
                            )
                        }
                    } catch (e: Throwable) {
                        file.delete()
                        apkFile = null
                        throw e
                    }
                    if (!isActiveDownload(id)) {
                        file.delete()
                        apkFile = null
                        return@launch
                    }
                    val uri = file.getUriCompat(context)
                    withUIContext {
                        if (isActiveDownload(id)) {
                            installApk(id, uri, pkgName)
                        } else {
                            file.delete()
                        }
                    }
                } catch (e: CancellationException) {
                    apkFile?.delete()
                    throw e
                } catch (e: Throwable) {
                    apkFile?.delete()
                    if (isActiveDownload(id)) {
                        logcat(LogPriority.ERROR, e) { "Failed to download extension APK from $url" }
                        updateInstallStep(id, InstallStep.Error)
                    }
                }
            }

            activeDownloads[pkgName] = id
            downloadsStateFlows[id] = stateFlow
            downloadJobs[id] = job
            StartedSession(previousId, id, stateFlow, job)
        }

        // The replaced session may already be queued/installing; make sure it doesn't block.
        session.previousId?.let { InstallerAnime.cancelInstallQueue(context, it) }
        session.job.start()

        return session.stateFlow
            .transformWhile {
                emit(it)
                // Stop when the application is installed, cancelled or errors
                !it.isCompleted()
            }
            .onCompletion {
                cleanupDownload(pkgName, session.id)
            }
    }

    /**
     * Starts an intent to install the extension at the given uri.
     *
     * @param uri The uri of the extension to install.
     */
    fun installApk(downloadId: Long, uri: Uri, pkgName: String? = null) {
        val preferred = extensionInstaller.get()
        // The resolver extension exposes a bound service; a private extension is not a package and
        // can never provide it. Force the system installer for that package only.
        val installer = if (
            preferred == BasePreferences.ExtensionInstaller.PRIVATE &&
            pkgName == RESOLVER_PACKAGE
        ) {
            if (context.hasMiuiPackageInstaller) {
                BasePreferences.ExtensionInstaller.LEGACY
            } else {
                BasePreferences.ExtensionInstaller.PACKAGEINSTALLER
            }
        } else {
            preferred
        }
        when (installer) {
            BasePreferences.ExtensionInstaller.PRIVATE -> {
                val extensionManager = Injekt.get<AnimeExtensionManager>()
                val tempFile = File(context.cacheDir, "temp_$downloadId")

                if (tempFile.exists() && !tempFile.delete()) {
                    // Unlikely but just in case
                    extensionManager.updateInstallStep(downloadId, InstallStep.Error)
                    return
                }

                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }

                    if (AnimeExtensionLoader.installPrivateExtensionFile(context, tempFile)) {
                        extensionManager.updateInstallStep(downloadId, InstallStep.Installed)
                    } else {
                        extensionManager.updateInstallStep(downloadId, InstallStep.Error)
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to read downloaded extension file." }
                    extensionManager.updateInstallStep(downloadId, InstallStep.Error)
                }

                tempFile.delete()
            }
            else -> {
                val intent =
                    AnimeExtensionInstallService.getIntent(context, downloadId, uri, installer)
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }

    /**
     * Cancels extension install and removes the download.
     */
    fun cancelInstall(pkgName: String) {
        val downloadId = synchronized(lock) {
            val id = activeDownloads.remove(pkgName) ?: return
            downloadJobs.remove(id)?.cancel()
            downloadsStateFlows.remove(id)?.let { flow ->
                if (!flow.value.isCompleted()) {
                    flow.value = InstallStep.Idle
                }
            }
            apkFileFor(pkgName, id).delete()
            id
        }
        InstallerAnime.cancelInstallQueue(context, downloadId)
    }

    /**
     * Starts an intent to uninstall the extension by the given package name.
     *
     * @param pkgName The package name of the extension to uninstall
     */
    fun uninstallApk(pkgName: String) {
        if (context.isPackageInstalled(pkgName)) {
            @Suppress("DEPRECATION")
            val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, "package:$pkgName".toUri())
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else {
            AnimeExtensionLoader.uninstallPrivateExtension(context, pkgName)
            AnimeExtensionInstallReceiver.notifyRemoved(context, pkgName)
        }
    }

    /**
     * Sets the step of the installation of an extension.
     *
     * @param downloadId The id of the download.
     * @param step New install step.
     * @return true if the download is still active and the step was applied.
     */
    fun updateInstallStep(downloadId: Long, step: InstallStep): Boolean = synchronized(lock) {
        val flow = downloadsStateFlows[downloadId] ?: return false
        if (flow.value.isCompleted()) return false
        flow.value = step
        true
    }

    /**
     * Whether the given download is still tracked and has not reached a terminal step.
     */
    fun isActiveDownload(downloadId: Long): Boolean = synchronized(lock) {
        val flow = downloadsStateFlows[downloadId] ?: return false
        activeDownloads.containsValue(downloadId) && !flow.value.isCompleted()
    }

    /**
     * Cleans up a download when its flow ends, either because it reached a terminal step or
     * because the collector was cancelled. Only touches the session that owns [id] so an old
     * collector can never delete a newer retry of the same package.
     */
    private fun cleanupDownload(pkgName: String, id: Long) {
        var cancelQueue = false
        synchronized(lock) {
            val flow = downloadsStateFlows.remove(id)
            val isCurrent = activeDownloads[pkgName] == id
            val wasCompleted = flow?.value?.isCompleted() == true
            if (isCurrent) {
                activeDownloads.remove(pkgName)
                downloadJobs.remove(id)?.cancel()
                apkFileFor(pkgName, id).delete()
            }
            if (flow != null && !wasCompleted) {
                flow.value = InstallStep.Idle
                cancelQueue = true
            }
        }
        if (cancelQueue) {
            InstallerAnime.cancelInstallQueue(context, id)
        }
    }

    private fun apkFileFor(pkgName: String, downloadId: Long): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.cacheDir
        val safePkgName = pkgName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "extension" }
        return File(dir, "$safePkgName-$downloadId.apk")
    }

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
        const val EXTRA_DOWNLOAD_ID = "AnimeExtensionInstaller.extra.DOWNLOAD_ID"
        const val FILE_SCHEME = "file://"
        private const val RESOLVER_PACKAGE = "com.pepethecarton17.extyomi.resolver"
    }
}
