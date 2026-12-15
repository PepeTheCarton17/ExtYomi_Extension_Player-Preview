package eu.kanade.tachiyomi.ui.reader.tts

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.speech.tts.TextToSpeech
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import logcat.LogPriority
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * Runtime helpers for the novel text-to-speech module: whether the user installed/enabled it,
 * which device TTS engines are available, and how to send the user to the system settings or the
 * HayaiTTS download page. Kept free of UI so it can be used from Compose, views and the service.
 */
object NovelTtsRuntime {

    private const val HAYAI_TTS_URL = "https://github.com/HayaiApp/HayaiTTS/releases/latest"
    private const val HAYAI_TTS_PACKAGE = "dev.ahmedmohamed.hayaitts"
    private const val HAYAI_TTS_LATEST_API = "https://api.github.com/repos/HayaiApp/HayaiTTS/releases/latest"
    private const val HAYAI_TTS_MANAGE_VOICES = "dev.ahmedmohamed.hayaitts.MANAGE_VOICES"
    private const val VOXSHERPA_PACKAGE = "com.CodeBySonu.VoxSherpa"
    private const val VOXSHERPA_PLAY_STORE =
        "https://play.google.com/store/apps/details?id=com.CodeBySonu.VoxSherpa"
    private const val VOXSHERPA_INSTALL_DATA = "android.speech.tts.engine.INSTALL_TTS_DATA"
    private const val MAX_HAYAI_APK_BYTES = 300L * 1024 * 1024

    /** Explicit "use the Android default engine" choice; blank means "prefer HayaiTTS". */
    const val SYSTEM_ENGINE = "system"
    private const val TTS_SETTINGS_ACTION = "com.android.settings.TTS_SETTINGS"
    private const val TTS_SERVICE_ACTION = "android.intent.action.TTS_SERVICE"

    data class Engine(val packageName: String, val label: String)

    fun isInstalled(prefs: ReaderPreferences): Boolean = prefs.novelTtsModuleInstalled().get()

    /**
     * Engine used when the user has not picked one explicitly. HayaiTTS is preferred because the
     * stock engine is often a low-quality network voice (Microsoft/Google), and the whole point of
     * this module is offline neural speech.
     */
    fun preferredEngine(context: Context, configured: String): String {
        val engines = installedEngines(context)
        if (configured == SYSTEM_ENGINE) return ""
        if (configured.isNotBlank()) {
            // A previously selected engine can be uninstalled (HayaiTTS is a separate app). Do not
            // keep binding a missing package; fall back to the best available engine.
            if (engines.any { it.packageName == configured }) return configured
            return engines.firstOrNull {
                it.packageName == HAYAI_TTS_PACKAGE || it.label.contains("Hayai", ignoreCase = true)
            }?.packageName.orEmpty()
        }
        return engines.firstOrNull {
            it.packageName == HAYAI_TTS_PACKAGE || it.label.contains("Hayai", ignoreCase = true)
        }?.packageName.orEmpty()
    }

    fun setInstalled(prefs: ReaderPreferences, installed: Boolean) {
        prefs.novelTtsModuleInstalled().set(installed)
    }

    /** True when at least one TTS engine is installed, so playback has a chance to start. */
    fun isEngineAvailable(context: Context): Boolean = installedEngines(context).isNotEmpty()

    /** True when the HayaiTTS engine extension is installed. */
    fun isHayaiTtsInstalled(context: Context): Boolean = installedEngines(context).any {
        it.packageName == HAYAI_TTS_PACKAGE || it.label.contains("Hayai", ignoreCase = true)
    }

    /** True when VoxSherpa TTS is installed and exposed as a TTS engine. */
    fun isVoxSherpaInstalled(context: Context): Boolean = installedEngines(context).any {
        it.packageName == VOXSHERPA_PACKAGE || it.label.contains("VoxSherpa", ignoreCase = true)
    }

    /** Opens VoxSherpa's Play Store page (or its web page if the store is unavailable). */
    fun openVoxSherpa(context: Context) {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$VOXSHERPA_PACKAGE"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val web = Intent(Intent.ACTION_VIEW, Uri.parse(VOXSHERPA_PLAY_STORE))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(market) }.isFailure) {
            runCatching { context.startActivity(web) }
        }
    }

    /**
     * Opens VoxSherpa's exported model manager. VoxSherpa downloads the actual model weights
     * itself (they live in its private storage); ExtYomi only launches the screen and then uses
     * the installed voices through the standard TTS API.
     */
    fun openVoxSherpaModels(context: Context) {
        val intent = Intent(VOXSHERPA_INSTALL_DATA)
            .setPackage(VOXSHERPA_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isFailure) {
            openVoxSherpa(context)
        }
    }

    /** Installed TTS engines, one entry per package, ordered by their visible label. */
    fun installedEngines(context: Context): List<Engine> {
        val packageManager = context.packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentServices(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentServices(intent, 0)
        }
        return services
            .mapNotNull { resolveInfo ->
                val packageName = resolveInfo.serviceInfo?.packageName ?: return@mapNotNull null
                Engine(
                    packageName = packageName,
                    label = resolveInfo.loadLabel(packageManager).toString().ifBlank { packageName },
                )
            }
            .distinctBy(Engine::packageName)
            .sortedBy { it.label.lowercase() }
    }

    /** Opens the system TTS settings screen, falling back to the general settings app. */
    fun openSystemTtsSettings(context: Context) {
        val intent = Intent(TTS_SETTINGS_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(fallback) }
        }
    }

    /** Opens the HayaiTTS releases page (an offline neural TTS engine that works with this module). */
    fun openHayaiTts(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(HAYAI_TTS_URL))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /**
     * Downloads the latest HayaiTTS APK and returns it so the caller can open the system installer.
     * It is intentionally not bundled with ExtYomi: HayaiTTS is GPL-3 while ExtYomi is Apache-2.0.
     */
    suspend fun downloadHayaiTts(context: Context): File? = withContext(Dispatchers.IO) {
        runCatching {
            val client = Injekt.get<NetworkHelper>().client
            val json = Json {
                ignoreUnknownKeys = true
                isLenient = true
            }
            val release = client.newCall(
                Request.Builder()
                    .url(HAYAI_TTS_LATEST_API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "ExtYomi")
                    .build(),
            ).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                response.body.string()
            }
            val assets = json.parseToJsonElement(release).jsonObject["assets"]?.jsonArray
                ?: return@runCatching null
            val asset = assets
                .mapNotNull { it as? kotlinx.serialization.json.JsonObject }
                .firstOrNull {
                    it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true
                }
                ?: return@runCatching null
            val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull
                ?: return@runCatching null
            val name = asset["name"]?.jsonPrimitive?.contentOrNull ?: "hayaitts.apk"
            val directory = File(context.cacheDir, "hayaitts").apply { mkdirs() }
            val target = File(directory, name)
            client.newCall(GET(url)).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val declared = response.body.contentLength()
                if (declared > MAX_HAYAI_APK_BYTES) return@runCatching null
                response.body.byteStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            target.takeIf { it.length() in 1..MAX_HAYAI_APK_BYTES }
        }.onFailure {
            logcat(LogPriority.WARN, it) { "Could not download HayaiTTS" }
        }.getOrNull()
    }

    /**
     * Copies the downloaded APK to the public Downloads folder and opens the HayaiTTS releases
     * page. ExtYomi no longer declares REQUEST_INSTALL_PACKAGES, so the install is confirmed
     * outside the app (browser or the user's file manager).
     */
    fun installHayaiTts(context: Context, apk: File): Boolean = runCatching {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        downloads.mkdirs()
        apk.copyTo(File(downloads, apk.name), overwrite = true)
        openHayaiTts(context)
        true
    }.getOrDefault(false)

    /** Opens HayaiTTS' own voice library, where voices are downloaded and auditioned. */
    fun openHayaiTtsVoices(context: Context) {
        val intent = Intent(HAYAI_TTS_MANAGE_VOICES)
            .setPackage(HAYAI_TTS_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            openHayaiTts(context)
        }
    }
}
