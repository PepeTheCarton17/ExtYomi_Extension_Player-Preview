package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.tachiyomi.ui.library.SeriesGrouping
import kotlinx.serialization.encodeToString
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.library.service.LibraryPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.security.MessageDigest

/**
 * Preferences that travel over device sync.
 *
 * Shared library keys are always offered by every device. Portable player/reader preferences in
 * [DeviceSyncDeviceSettings] are opt-in per sender: when this device's toggle is off it does not
 * send them, but it still accepts the allowed ones from a peer that offers them. Device-specific
 * settings (decoder, screen/columns, paths, external player, mpv, theme, etc.) are never synced.
 */
object DeviceSyncSettings {

    private const val PREFIX = "setting:"

    /**
     * These contain local category ids, which never match on the peer. Privacy is synced as a
     * portable FLAGS operation by name instead, so the raw sets must not overwrite it.
     */
    private val NAME_BASED_PRIVACY_KEYS = setOf(
        "auto_hide_anime_categories",
        "auto_hide_manga_categories",
    )

    /** Custom-series preferences use stable source+url memberships; legacy id sets are rejected. */
    private val SERIES_GROUPING_KEYS = LibraryPreferences.seriesGroupingPreferenceKeys

    /**
     * Portable library view/filter/order/grouping preferences, always synced. ID-based, random,
     * screen-size and device-only preferences are deliberately excluded: pinned ids, random sort
     * seeds and grid columns point to local rows/screens and must be computed per device.
     */
    private val KEYS = setOf(
        "pref_display_mode_library",
        "library_sorting_mode",
        "animelib_sorting_mode",
        "display_category_tabs",
        "display_category_tabs_novel",
        "display_number_of_items",
        "display_unread_badge",
        "display_local_badge",
        "display_download_badge",
        "display_language_badge",
        "display_continue_reading_button",
        "library_show_updates_count",
        "categorized_display",
        "hidden_categories",
        // Privacy is translated to portable FLAGS category operations; the raw id sets are skipped.
        "auto_hide_anime_categories",
        "auto_hide_manga_categories",
        "library_group_mode_anime",
        "library_group_mode_manga",
        "library_group_mode_novel",
        LibraryPreferences.SERIES_GROUPINGS_ANIME_PREF_KEY,
        LibraryPreferences.SERIES_GROUPINGS_MANGA_PREF_KEY,
        LibraryPreferences.SERIES_GROUPINGS_NOVEL_PREF_KEY,
        "library_series_covers_anime",
        "library_series_covers_manga",
        "library_series_covers_novel",
        "pref_filter_library_unread_v2",
        "pref_filter_animelib_unread_v2",
        "pref_filter_novellib_unread_v2",
        "pref_filter_library_bookmarked_v2",
        "pref_filter_animelib_bookmarked_v2",
        "pref_filter_novellib_bookmarked_v2",
        "pref_filter_library_downloaded_v2",
        "pref_filter_animelib_downloaded_v2",
        "pref_filter_novellib_downloaded_v2",
        "pref_filter_library_started_v2",
        "pref_filter_animelib_started_v2",
        "pref_filter_novellib_started_v2",
        "pref_filter_library_completed_v2",
        "pref_filter_animelib_completed_v2",
        "pref_filter_novellib_completed_v2",
        "pref_filter_library_genres_include",
        "pref_filter_library_genres_exclude",
        "pref_filter_animelib_genres_include",
        "pref_filter_animelib_genres_exclude",
        "pref_filter_novellib_genres_include",
        "pref_filter_novellib_genres_exclude",
        "pref_filter_tags_expanded",
        "pref_filter_library_interval_custom",
        "pref_filter_novellib_interval_custom",
    )

    /**
     * Expected wire type per key ("b" boolean, "i" int, "l" long, "f" float, "s" string,
     * "set" string set). Validating it prevents a corrupt or older peer from writing a string
     * into a boolean preference or an id set into a portable one.
     */
    private val KEY_TYPES: Map<String, String> = mapOf(
        "pref_display_mode_library" to "s",
        "library_sorting_mode" to "s",
        "animelib_sorting_mode" to "s",
        "display_category_tabs" to "b",
        "display_category_tabs_novel" to "b",
        "display_number_of_items" to "b",
        "display_unread_badge" to "b",
        "display_local_badge" to "b",
        "display_download_badge" to "b",
        "display_language_badge" to "b",
        "display_continue_reading_button" to "b",
        "library_show_updates_count" to "b",
        "categorized_display" to "b",
        "hidden_categories" to "b",
        "auto_hide_anime_categories" to "set",
        "auto_hide_manga_categories" to "set",
        "library_group_mode_anime" to "i",
        "library_group_mode_manga" to "i",
        "library_group_mode_novel" to "i",
        LibraryPreferences.SERIES_GROUPINGS_ANIME_PREF_KEY to "set",
        LibraryPreferences.SERIES_GROUPINGS_MANGA_PREF_KEY to "set",
        LibraryPreferences.SERIES_GROUPINGS_NOVEL_PREF_KEY to "set",
        "library_series_covers_anime" to "set",
        "library_series_covers_manga" to "set",
        "library_series_covers_novel" to "set",
        "pref_filter_library_unread_v2" to "s",
        "pref_filter_animelib_unread_v2" to "s",
        "pref_filter_novellib_unread_v2" to "s",
        "pref_filter_library_bookmarked_v2" to "s",
        "pref_filter_animelib_bookmarked_v2" to "s",
        "pref_filter_novellib_bookmarked_v2" to "s",
        "pref_filter_library_downloaded_v2" to "s",
        "pref_filter_animelib_downloaded_v2" to "s",
        "pref_filter_novellib_downloaded_v2" to "s",
        "pref_filter_library_started_v2" to "s",
        "pref_filter_animelib_started_v2" to "s",
        "pref_filter_novellib_started_v2" to "s",
        "pref_filter_library_completed_v2" to "s",
        "pref_filter_animelib_completed_v2" to "s",
        "pref_filter_novellib_completed_v2" to "s",
        "pref_filter_library_genres_include" to "set",
        "pref_filter_library_genres_exclude" to "set",
        "pref_filter_animelib_genres_include" to "set",
        "pref_filter_animelib_genres_exclude" to "set",
        "pref_filter_novellib_genres_include" to "set",
        "pref_filter_novellib_genres_exclude" to "set",
        "pref_filter_tags_expanded" to "b",
        "pref_filter_library_interval_custom" to "s",
        "pref_filter_novellib_interval_custom" to "s",
        "pref_player_speed" to "f",
        "pref_audio_lang" to "s",
        "pref_subtitle_lang" to "s",
        "pref_subtitle_whitelist" to "s",
        "pref_subtitle_blacklist" to "s",
        "pref_subtitle_font" to "s",
        "pref_subtitles_font_size" to "i",
        "pref_sub_scale" to "f",
        "pref_sub_border_size" to "i",
        "pref_bold_subtitles" to "b",
        "pref_italic_subtitles" to "b",
        "pref_text_color_subtitles" to "i",
        "pref_border_color_subtitles" to "i",
        "pref_border_style_subtitles" to "s",
        "sub_shadow_offset" to "i",
        "pref_background_color_subtitles" to "i",
        "pref_sub_justify" to "s",
        "pref_override_subtitles_ass" to "b",
        "pref_opening_skip_mode" to "s",
        "pref_ending_skip_mode" to "s",
        "pref_enable_skip_intro" to "b",
        "pref_enable_netflixStyle_aniskip" to "b",
        "pref_enable_auto_skip_ani_skip" to "b",
        "pref_enable_ani_skip" to "b",
        "pref_disabled_ani_skip_chapters" to "b",
        "pref_waiting_time_aniskip" to "i",
        "pref_default_intro_length" to "i",
        "pref_skip_length_preference" to "i",
        "pref_default_reading_mode_key" to "i",
    )

    private val preferenceStore: PreferenceStore get() = Injekt.get()

    private fun keys(includeDeviceSettings: Boolean): Set<String> =
        if (includeDeviceSettings) KEYS + DeviceSyncDeviceSettings.KEYS else KEYS

    /**
     * True when this sender may offer [key]. Shared library keys are always allowed; portable
     * device preferences only when the sender opted in. Local-only keys are never allowed.
     */
    fun canSync(key: String, includeDeviceSettings: Boolean): Boolean =
        key in keys(includeDeviceSettings) && key in KEY_TYPES

    /** Returns only the changed settings and the new hash map. */
    fun collect(
        previous: Map<String, String>,
        now: Long,
        includeDeviceSettings: Boolean,
        store: PreferenceStore = preferenceStore,
    ): Pair<List<DeviceSyncFilter>, Map<String, String>> {
        val all = store.getAll()
        val hashes = previous.toMutableMap()
        val filters = mutableListOf<DeviceSyncFilter>()

        keys(includeDeviceSettings).forEach { key ->
            if (key in NAME_BASED_PRIVACY_KEYS) return@forEach
            val encoded = encode(all[key]) ?: return@forEach
            if (KEY_TYPES[key] != encoded.type) return@forEach
            val fullKey = PREFIX + key
            val hash = fingerprint(encoded)
            if (hashes[fullKey] != hash) {
                filters += DeviceSyncFilter(
                    key = fullKey,
                    value = deviceSyncJson.encodeToString(encoded),
                    updatedAt = now,
                )
                hashes[fullKey] = hash
            }
        }
        return filters to hashes
    }

    /**
     * Full current state of every syncable preference (not only changed ones), used to seed the
     * baseline snapshot and to re-offer settings when a new device finishes pairing.
     */
    fun snapshot(
        now: Long,
        includeDeviceSettings: Boolean,
        store: PreferenceStore = preferenceStore,
    ): Pair<List<DeviceSyncFilter>, Map<String, String>> {
        val all = store.getAll()
        val filters = mutableListOf<DeviceSyncFilter>()
        val hashes = mutableMapOf<String, String>()
        keys(includeDeviceSettings).forEach { key ->
            if (key in NAME_BASED_PRIVACY_KEYS) return@forEach
            val encoded = encode(all[key]) ?: return@forEach
            if (KEY_TYPES[key] != encoded.type) return@forEach
            val fullKey = PREFIX + key
            filters += DeviceSyncFilter(
                key = fullKey,
                value = deviceSyncJson.encodeToString(encoded),
                updatedAt = now,
            )
            hashes[fullKey] = fingerprint(encoded)
        }
        return filters to hashes
    }

    fun snapshotFilters(
        now: Long,
        includeDeviceSettings: Boolean,
        store: PreferenceStore = preferenceStore,
    ): List<DeviceSyncFilter> = snapshot(now, includeDeviceSettings, store).first

    /** Fingerprint of a filter value, matching the hash stored by [collect] and [snapshot]. */
    fun filterFingerprint(filter: DeviceSyncFilter): String? = runCatching {
        fingerprint(deviceSyncJson.decodeFromString<DeviceSyncSettingValue>(filter.value))
    }.getOrNull()

    /**
     * Applies one remote preference and returns the hash [collect] would compute for the value
     * actually stored in the preference store, so the next scan does not echo it back. Returns
     * null when the filter is ignored or invalid (unknown key, wrong type or invalid value).
     *
     * The receiver's device-settings toggle is intentionally not consulted: the sender decides
     * which portable preferences it offers, and a peer with the toggle off must still accept
     * them instead of acknowledging and silently dropping the event.
     */
    fun apply(
        filter: DeviceSyncFilter,
        store: PreferenceStore = preferenceStore,
    ): String? {
        val key = filter.key.removePrefix(PREFIX)
        if (filter.deleted || key in NAME_BASED_PRIVACY_KEYS) return null
        if (key !in KEYS && key !in DeviceSyncDeviceSettings.KEYS) return null
        val value = runCatching {
            deviceSyncJson.decodeFromString<DeviceSyncSettingValue>(filter.value)
        }.getOrNull() ?: return null
        if (KEY_TYPES[key] != value.type) return null

        val stored: Any = when (value.type) {
            "b" -> store.getBoolean(key).let { preference ->
                preference.set(value.value.toBooleanStrictOrNull() ?: return null)
                preference.get()
            }
            "i" -> {
                val parsed = value.value.toIntOrNull() ?: return null
                store.getInt(key).let { preference ->
                    preference.set(parsed)
                    preference.get()
                }
            }
            "l" -> {
                val parsed = value.value.toLongOrNull() ?: return null
                store.getLong(key).let { preference ->
                    preference.set(parsed)
                    preference.get()
                }
            }
            "f" -> {
                val parsed = value.value.toFloatOrNull() ?: return null
                store.getFloat(key).let { preference ->
                    preference.set(parsed)
                    preference.get()
                }
            }
            "s" -> store.getString(key).let { preference ->
                preference.set(value.value)
                preference.get()
            }
            "set" -> {
                val items = runCatching {
                    deviceSyncJson.decodeFromString<List<String>>(value.value)
                }.getOrNull() ?: return null
                val sanitized = if (key in SERIES_GROUPING_KEYS) {
                    // A peer still on legacy ids cannot be mapped here; ignore its id-only set
                    // instead of overwriting stable memberships with wrong entries.
                    sanitizeRemoteSeriesGrouping(items) ?: return null
                } else {
                    items
                }
                store.getStringSet(key).let { preference ->
                    preference.set(sanitized.toSet())
                    preference.get()
                }
            }
            else -> return null
        }
        val encoded = encode(stored) ?: return null
        return fingerprint(encoded)
    }

    private fun encode(value: Any?): DeviceSyncSettingValue? = when (value) {
        is Boolean -> DeviceSyncSettingValue("b", value.toString())
        is Int -> DeviceSyncSettingValue("i", value.toString())
        is Long -> DeviceSyncSettingValue("l", value.toString())
        is Float -> DeviceSyncSettingValue("f", value.toString())
        is String -> DeviceSyncSettingValue("s", value)
        is Set<*> -> DeviceSyncSettingValue(
            "set",
            deviceSyncJson.encodeToString(value.map { it.toString() }),
        )
        else -> null
    }

    private fun fingerprint(value: DeviceSyncSettingValue): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(deviceSyncJson.encodeToString(value).toByteArray())
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

/**
 * Accepts stable custom-series memberships from a peer. A mixed set keeps only its stable entries;
 * a non-empty legacy-only set returns null so the receiver keeps its own stable memberships. An
 * empty set is valid and clears the groups.
 */
internal fun sanitizeRemoteSeriesGrouping(items: List<String>): List<String>? {
    if (items.none { !SeriesGrouping.isStable(it) }) return items
    val stable = items.filter(SeriesGrouping::isStable)
    return stable.takeIf { it.isNotEmpty() }
}
