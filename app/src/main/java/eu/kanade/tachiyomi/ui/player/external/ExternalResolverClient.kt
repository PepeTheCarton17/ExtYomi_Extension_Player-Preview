package eu.kanade.tachiyomi.ui.player.external

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.core.net.toUri
import eu.kanade.tachiyomi.extension.anime.util.AnimeExtensionInstallReceiver
import eu.kanade.tachiyomi.extension.anime.util.AnimeExtensionLoader
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import mihon.domain.extensionrepo.anime.interactor.CreateAnimeExtensionRepo
import mihon.domain.extensionrepo.anime.interactor.DeleteAnimeExtensionRepo
import org.json.JSONObject
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** A playable URL returned by the optional resolver extension. */
data class ResolvedMedia(
    val url: String,
    val title: String?,
    val headers: Map<String, String>,
    val ext: String?,
    val audio: List<ExternalTrack> = emptyList(),
)

class ResolverUnavailableException :
    IllegalStateException("La extensión de resolución no está instalada")

class ResolverTimeoutException :
    IllegalStateException("La extensión tardó demasiado en resolver el enlace")

class ResolverProtocolException(message: String) : IllegalStateException(message)

/**
 * Client for the optional GPL-3.0 `ExtYomi Resolver` extension. ExtYomi never runs yt-dlp itself:
 * it binds to the extension's small Messenger service and receives one media URL. Keeping this
 * behind a process boundary is what lets the base app stay Apache-2.0 and free of Python/FFmpeg.
 */
object ExternalResolverClient {

    const val PACKAGE = "com.pepethecarton17.extyomi.resolver"
    const val REPO_URL =
        "https://raw.githubusercontent.com/PepeTheCarton17/Module_Extension/main"
    const val MODULE_APK_URL =
        "https://github.com/PepeTheCarton17/Module_Extension/raw/main/apk/url-module-14.1.5.apk"
    private const val OLD_REPO_URL =
        "https://raw.githubusercontent.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/" +
            "main/resolver-repo"
    private const val ACTIVITY = "$PACKAGE.ResolverActivity"
    private const val ACTION = "$PACKAGE.RESOLVE"

    private const val MSG_RESOLVE = 1
    private const val MSG_RESULT = 2
    private const val MSG_DOWNLOAD = 3
    private const val KEY_URL = "url"
    private const val KEY_JSON = "json"
    private const val TIMEOUT_MS = 90_000L
    private const val DOWNLOAD_TIMEOUT_MS = 15_000L

    /** Installed extension version, or null when the extension is absent or not visible. */
    fun installedVersion(context: Context): String? = runCatching {
        val manager = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.getPackageInfo(PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageInfo(PACKAGE, 0)
        }
        info.versionName
    }.getOrNull()

    fun isInstalled(context: Context): Boolean = installedVersion(context) != null

    /**
     * Adds the URL Module repo, replacing the old resolver-repo with the same signing key.
     * Both repos share the Preview key, so keeping the old one makes the new one a duplicate
     * fingerprint and the extension manager keeps serving the stale index/APK.
     */
    suspend fun ensureExtensionRepo(context: Context) {
        // A resolver installed with the private installer is not a package, so the bound service
        // can never start. Remove that stale private copy and let the user install the package.
        if (!isInstalled(context)) {
            runCatching {
                AnimeExtensionLoader.uninstallPrivateExtension(context, PACKAGE)
                AnimeExtensionInstallReceiver.notifyRemoved(context, PACKAGE)
            }
        }
        val deleteRepo = Injekt.get<DeleteAnimeExtensionRepo>()
        val createRepo = Injekt.get<CreateAnimeExtensionRepo>()
        runCatching { deleteRepo.await(OLD_REPO_URL) }
        createRepo.await(REPO_URL)
    }

    /** Resolves [url] in the extension. The caller shows loading UI; this can take several seconds. */
    suspend fun resolve(context: Context, url: String): Result<ResolvedMedia> {
        if (!isInstalled(context)) return Result.failure(ResolverUnavailableException())
        val appContext = context.applicationContext
        return withTimeoutOrNull(TIMEOUT_MS) { bindAndResolve(appContext, url) }
            ?: Result.failure(ResolverTimeoutException())
    }

    /**
     * Sends a headless download request to the extension, which forwards it to YTDLnis with
     * background/quick-download extras. No YTDLnis dialog is opened.
     */
    suspend fun download(context: Context, url: String): Boolean {
        if (!isInstalled(context)) return false
        val appContext = context.applicationContext
        return withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) { bindAndDownload(appContext, url) } ?: false
    }

    /** Opens the extension's small maintenance screen (yt-dlp version, update, uninstall). */
    fun openModule(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent().setClassName(PACKAGE, ACTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    /**
     * ExtYomi does not request REQUEST_INSTALL_PACKAGES. When Shizuku is unavailable, the module
     * APK is downloaded and installed by the browser, which owns its own install permission.
     */
    fun openModuleDownload(context: Context, url: String = MODULE_APK_URL): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, url.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    private suspend fun bindAndDownload(context: Context, url: String): Boolean {
        return suspendCancellableCoroutine { continuation ->
            val finished = AtomicBoolean(false)
            lateinit var connection: ServiceConnection

            fun finish(ok: Boolean) {
                if (!finished.compareAndSet(false, true)) return
                runCatching { context.unbindService(connection) }
                if (continuation.isActive) continuation.resume(ok)
            }

            val reply = Messenger(
                Handler(Looper.getMainLooper()) { message ->
                    if (message.what == MSG_RESULT) {
                        val json = runCatching {
                            JSONObject(message.data?.getString(KEY_JSON).orEmpty())
                        }.getOrNull()
                        finish(json?.optString("status") == "ok")
                    }
                    true
                },
            )

            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (service == null) {
                        finish(false)
                        return
                    }
                    val request = Message.obtain(null, MSG_DOWNLOAD).apply {
                        data = Bundle().apply { putString(KEY_URL, url) }
                        replyTo = reply
                    }
                    runCatching { Messenger(service).send(request) }
                        .onFailure { finish(false) }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    finish(false)
                }

                override fun onBindingDied(name: ComponentName?) {
                    finish(false)
                }
            }

            val bound = runCatching {
                context.bindService(
                    Intent(ACTION).setPackage(PACKAGE),
                    connection,
                    Context.BIND_AUTO_CREATE,
                )
            }.getOrDefault(false)
            if (!bound) finish(false)

            continuation.invokeOnCancellation {
                if (finished.compareAndSet(false, true)) {
                    runCatching { context.unbindService(connection) }
                }
            }
        }
    }

    private suspend fun bindAndResolve(context: Context, url: String): Result<ResolvedMedia> {
        return suspendCancellableCoroutine { continuation ->
            val finished = AtomicBoolean(false)
            lateinit var connection: ServiceConnection

            fun finish(result: Result<ResolvedMedia>) {
                if (!finished.compareAndSet(false, true)) return
                runCatching { context.unbindService(connection) }
                if (continuation.isActive) continuation.resume(result)
            }

            val reply = Messenger(
                Handler(Looper.getMainLooper()) { message ->
                    if (message.what == MSG_RESULT) {
                        finish(parse(message.data?.getString(KEY_JSON)))
                    }
                    true
                },
            )

            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (service == null) {
                        finish(Result.failure(ResolverUnavailableException()))
                        return
                    }
                    val request = Message.obtain(null, MSG_RESOLVE).apply {
                        data = Bundle().apply { putString(KEY_URL, url) }
                        replyTo = reply
                    }
                    runCatching { Messenger(service).send(request) }
                        .onFailure { finish(Result.failure(it)) }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    finish(Result.failure(ResolverUnavailableException()))
                }

                override fun onBindingDied(name: ComponentName?) {
                    finish(Result.failure(ResolverUnavailableException()))
                }
            }

            val intent = Intent(ACTION).setPackage(PACKAGE)
            val bound = runCatching {
                context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }.getOrElse {
                finish(Result.failure(it))
                false
            }
            if (!bound) {
                finish(Result.failure(ResolverUnavailableException()))
                return@suspendCancellableCoroutine
            }

            continuation.invokeOnCancellation {
                if (finished.compareAndSet(false, true)) {
                    runCatching { context.unbindService(connection) }
                }
            }
        }
    }

    private fun parse(raw: String?): Result<ResolvedMedia> {
        if (raw.isNullOrBlank()) {
            return Result.failure(ResolverProtocolException("El módulo devolvió una respuesta vacía"))
        }
        return runCatching {
            val json = JSONObject(raw)
            if (json.optString("status") != "ok") {
                throw ResolverProtocolException(
                    json.optString("message").ifBlank { "No se pudo resolver el enlace" },
                )
            }
            val mediaUrl = json.optString("url")
            if (mediaUrl.isBlank()) {
                throw ResolverProtocolException("El módulo no devolvió una URL reproducible")
            }
            val headers = json.optJSONObject("headers")?.let { objectHeaders ->
                buildMap {
                    objectHeaders.keys().forEach { key ->
                        put(key, objectHeaders.optString(key))
                    }
                }
            } ?: emptyMap()
            val audio = json.optJSONArray("audio")?.let { array ->
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val audioUrl = item.optString("url")
                        if (audioUrl.isNotBlank()) {
                            add(ExternalTrack(audioUrl, item.optString("lang")))
                        }
                    }
                }
            } ?: emptyList()
            ResolvedMedia(
                url = mediaUrl,
                title = json.optString("title").takeIf { it.isNotBlank() },
                headers = headers,
                ext = json.optString("ext").takeIf { it.isNotBlank() },
                audio = audio,
            )
        }
    }
}
