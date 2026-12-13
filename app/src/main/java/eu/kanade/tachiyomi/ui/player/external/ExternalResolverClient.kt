package eu.kanade.tachiyomi.ui.player.external

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** A playable URL returned by the optional resolver module. */
data class ResolvedMedia(
    val url: String,
    val title: String?,
    val headers: Map<String, String>,
    val ext: String?,
)

class ResolverUnavailableException :
    IllegalStateException("El módulo de resolución no está instalado")

class ResolverTimeoutException :
    IllegalStateException("El módulo tardó demasiado en resolver el enlace")

class ResolverProtocolException(message: String) : IllegalStateException(message)

/**
 * Client for the optional GPL-3.0 `ExtYomi Resolver` APK. ExtYomi never runs yt-dlp itself: it
 * binds to the module's small Messenger service and receives one media URL. Keeping this behind a
 * process boundary is what lets the base app stay Apache-2.0 and free of Python/FFmpeg.
 */
object ExternalResolverClient {

    const val PACKAGE = "com.pepethecarton17.extyomi.resolver"
    private const val ACTIVITY = "$PACKAGE.ResolverActivity"
    private const val ACTION = "$PACKAGE.RESOLVE"
    private const val APK_MIME = "application/vnd.android.package-archive"
    private val ABI = Build.SUPPORTED_ABIS.firstOrNull {
        it == "arm64-v8a" || it == "armeabi-v7a" || it == "x86" || it == "x86_64"
    } ?: "arm64-v8a"
    private val APK_URL =
        "https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/releases/download/" +
            "resolver-v0.1.0/extyomi-resolver-$ABI-release.apk"

    private const val MSG_RESOLVE = 1
    private const val MSG_RESULT = 2
    private const val KEY_URL = "url"
    private const val KEY_JSON = "json"
    private const val TIMEOUT_MS = 90_000L
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    private val client by lazy { OkHttpClient() }

    /** Installed module version, or null when the module is absent or not visible. */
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

    /** Resolves [url] in the module. The caller shows loading UI; this can take several seconds. */
    suspend fun resolve(context: Context, url: String): Result<ResolvedMedia> {
        if (!isInstalled(context)) return Result.failure(ResolverUnavailableException())
        val appContext = context.applicationContext
        return withTimeoutOrNull(TIMEOUT_MS) { bindAndResolve(appContext, url) }
            ?: Result.failure(ResolverTimeoutException())
    }

    /** Downloads the module APK so the normal Android package installer can open it. */
    suspend fun downloadModule(context: Context): File? = withContext(Dispatchers.IO) {
        runCatching {
            val directory = File(context.cacheDir, "resolver").apply { mkdirs() }
            val target = File(directory, "extyomi-resolver.apk")
            client.newCall(Request.Builder().url(APK_URL).build()).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val declaredSize = response.body.contentLength()
                if (declaredSize > MAX_APK_BYTES) return@runCatching null
                response.body.byteStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            target.takeIf { it.length() in 1..MAX_APK_BYTES }
        }.getOrNull()
    }

    /** Opens the package installer for a downloaded module APK. */
    fun installModule(context: Context, apk: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    /** Fallback for devices where the in-app download or installer is blocked. */
    fun openDownload(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Opens the module's small maintenance screen (yt-dlp version, update, uninstall). */
    fun openModule(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent().setClassName(PACKAGE, ACTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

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
            ResolvedMedia(
                url = mediaUrl,
                title = json.optString("title").takeIf { it.isNotBlank() },
                headers = headers,
                ext = json.optString("ext").takeIf { it.isNotBlank() },
            )
        }
    }
}
