package com.pepethecarton17.extyomi.resolver

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Keeps the yt-dlp binary usable without asking the user to open this module.
 *
 * The binary bundled in the APK ages quickly and sites stop working when it is too old. The
 * service refreshes it when the installed version is missing or older than [MAX_AGE_DAYS].
 * Failed attempts are retried every [RETRY_INTERVAL_MS] instead of on every resolve.
 */
object YtDlpMaintenance {

    private const val PREFS = "resolver"
    private const val KEY_LAST_ATTEMPT = "ytdlp_last_attempt"
    private const val MAX_AGE_DAYS = 30L
    private const val RETRY_INTERVAL_MS = 6L * 60 * 60 * 1000
    private const val TAG = "ExtYomiResolver"

    @Synchronized
    fun ensureFresh(context: Context) {
        runCatching { YoutubeDL.getInstance().init(context) }
            .onFailure { Log.w(TAG, "yt-dlp init failed", it) }

        val version = runCatching { YoutubeDL.version(context) }.getOrNull()
        val age = versionAgeDays(version)
        if (age != null && age <= MAX_AGE_DAYS) return

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_ATTEMPT, 0L) < RETRY_INTERVAL_MS) return
        prefs.edit().putLong(KEY_LAST_ATTEMPT, now).apply()

        runCatching {
            YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            Log.i(TAG, "yt-dlp updated: $version -> ${YoutubeDL.version(context)}")
        }.onFailure {
            Log.w(TAG, "yt-dlp update failed (current=$version); retrying in 6 h", it)
        }
    }

    /** Age in days of a yt-dlp version such as 2026.12.12, or null when it cannot be parsed. */
    private fun versionAgeDays(version: String?): Long? {
        if (version.isNullOrBlank()) return null
        val parts = version.substringBefore('-').split('.').take(3).mapNotNull { it.toIntOrNull() }
        if (parts.size < 3) return null
        val released = Calendar.getInstance().apply {
            clear()
            set(parts[0], parts[1] - 1, parts[2])
        }.timeInMillis
        return TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - released)
    }
}
