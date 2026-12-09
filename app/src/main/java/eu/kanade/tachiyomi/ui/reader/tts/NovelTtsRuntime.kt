package eu.kanade.tachiyomi.ui.reader.tts

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences

/**
 * Runtime helpers for the novel text-to-speech module: whether the user installed/enabled it,
 * which device TTS engines are available, and how to send the user to the system settings or the
 * HayaiTTS download page. Kept free of UI so it can be used from Compose, views and the service.
 */
object NovelTtsRuntime {

    private const val HAYAI_TTS_URL = "https://github.com/HayaiApp/HayaiTTS/releases/latest"
    private const val HAYAI_TTS_PACKAGE = "dev.ahmedmohamed.hayaitts"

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
        if (configured == SYSTEM_ENGINE) return ""
        if (configured.isNotBlank()) return configured
        return installedEngines(context)
            .firstOrNull { it.packageName == HAYAI_TTS_PACKAGE || it.label.contains("Hayai", ignoreCase = true) }
            ?.packageName
            .orEmpty()
    }

    fun setInstalled(prefs: ReaderPreferences, installed: Boolean) {
        prefs.novelTtsModuleInstalled().set(installed)
    }

    /** True when at least one TTS engine is installed, so playback has a chance to start. */
    fun isEngineAvailable(context: Context): Boolean = installedEngines(context).isNotEmpty()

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
}
