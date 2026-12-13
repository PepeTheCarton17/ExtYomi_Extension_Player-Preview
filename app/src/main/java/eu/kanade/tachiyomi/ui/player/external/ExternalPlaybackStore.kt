package eu.kanade.tachiyomi.ui.player.external

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One header sent by the app that shared the video. */
@Serializable
data class ExternalHeader(
    val name: String,
    val value: String,
)

/** Subtitle or audio track discovered by the app that shared the video. */
@Serializable
data class ExternalTrack(
    val url: String,
    val lang: String,
)

/**
 * Everything an external app (Aniyomi and its forks) can tell us about the video it shares.
 * Keyed by the video URL, so the synthetic history entry resolves the same headers, subtitles and
 * audio tracks when it is opened again from History.
 */
@Serializable
data class ExternalPlaybackInfo(
    val url: String,
    val title: String? = null,
    val headers: List<ExternalHeader> = emptyList(),
    val subtitles: List<ExternalTrack> = emptyList(),
    val audio: List<ExternalTrack> = emptyList(),
    val positionSeconds: Long? = null,
    val mime: String? = null,
    val sharedAt: Long = 0L,
    /** Original page URL, kept so YTDLnis can re-extract before downloading. */
    val sourceUrl: String? = null,
)

/**
 * Small JSON-backed store for external playback metadata. It deliberately avoids a schema
 * migration: this is playback plumbing, not user content, and losing a header only means the
 * stream may need to be shared again.
 */
class ExternalPlaybackStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Synchronized
    fun put(info: ExternalPlaybackInfo) {
        val current = readAll().toMutableMap()
        current[info.url] = info
        prefs.edit().putString(KEY_ITEMS, json.encodeToString(current)).apply()
    }

    @Synchronized
    fun get(url: String): ExternalPlaybackInfo? = readAll()[url]

    @Synchronized
    fun remove(url: String) {
        val current = readAll().toMutableMap()
        if (current.remove(url) != null) {
            prefs.edit().putString(KEY_ITEMS, json.encodeToString(current)).apply()
        }
    }

    @Synchronized
    fun all(): List<ExternalPlaybackInfo> = readAll().values.sortedByDescending { it.sharedAt }

    private fun readAll(): Map<String, ExternalPlaybackInfo> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, ExternalPlaybackInfo>>(raw)
        }.getOrDefault(emptyMap())
    }

    private companion object {
        const val PREFS_NAME = "external_playback"
        const val KEY_ITEMS = "items"
    }
}
