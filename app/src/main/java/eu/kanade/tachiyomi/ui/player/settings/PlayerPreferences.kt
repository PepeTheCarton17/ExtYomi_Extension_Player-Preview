package eu.kanade.tachiyomi.ui.player.settings

import eu.kanade.tachiyomi.ui.player.PlayerOrientation
import eu.kanade.tachiyomi.ui.player.VideoAspect
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipMode
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum

class PlayerPreferences(
    private val preferenceStore: PreferenceStore,
) {
    fun preserveWatchingPosition() = preferenceStore.getBoolean(
        "pref_preserve_watching_position",
        false,
    )
    fun progressPreference() = preferenceStore.getFloat("pref_progress_preference", 0.85F)
    fun defaultPlayerOrientationType() = preferenceStore.getEnum(
        "pref_default_player_orientation_type_key",
        PlayerOrientation.SensorLandscape,
    )

    // Controls

    fun allowGestures() = preferenceStore.getBoolean("pref_allow_gestures_in_panels", false)
    fun showLoadingCircle() = preferenceStore.getBoolean("pref_show_loading", true)
    fun showCurrentChapter() = preferenceStore.getBoolean("pref_show_current_chapter", true)
    fun rememberPlayerBrightness() = preferenceStore.getBoolean("pref_remember_brightness", false)
    fun playerBrightnessValue() = preferenceStore.getFloat("player_brightness_value", -1.0F)
    fun rememberPlayerVolume() = preferenceStore.getBoolean("pref_remember_volume", false)
    fun playerVolumeValue() = preferenceStore.getFloat("player_volume_value", -1.0F)

    // Hoster

    fun showFailedHosters() = preferenceStore.getBoolean("pref_show_failed_hosters", false)
    fun showEmptyHosters() = preferenceStore.getBoolean("pref_show_empty_hosters", false)
    fun autoSourceFallback() = preferenceStore.getBoolean("pref_auto_source_fallback", false)

    /** Comma separated hoster keywords, first one wins. Empty keeps the extension's order. */
    fun hosterPriority() = preferenceStore.getString("pref_hoster_priority", "")

    /** Comma separated hoster names that should never be used. */
    fun disabledHosters() = preferenceStore.getString("pref_disabled_hosters", "")

    /** Hoster names seen so far, used to populate the priority editor. */
    fun knownHosters() = preferenceStore.getStringSet("pref_known_hosters", emptySet())

    /** Reopening an episode starts on the hoster and quality played last time. */
    fun rememberLastVideo() = preferenceStore.getBoolean("pref_remember_last_video", true)

    /** Minutes a cached hoster list stays valid; 0 disables the hoster cache. */
    fun hosterListCacheMinutes() = preferenceStore.getInt("pref_hoster_list_cache_minutes", 1440)

    /** Minutes a cached video list stays valid; 0 disables the video cache. */
    fun hosterCacheMinutes() = preferenceStore.getInt("pref_hoster_cache_minutes", 120)

    /** Reopening an episode starts with the subtitles/audio picked last time in the extension. */
    fun rememberTrackChoices() = preferenceStore.getBoolean("pref_remember_track_choices", true)

    /** A download finished while watching continues from the downloaded file. */
    fun playFinishedDownload() = preferenceStore.getBoolean("pref_play_finished_download", true)

    /** A playback error moves on to the next server/quality instead of stopping. */
    fun switchOnFailure() = preferenceStore.getBoolean("pref_switch_on_failure", true)

    /** A stream that ends long before its duration is treated as an error, not as watched. */
    fun treatEarlyEndAsError() = preferenceStore.getBoolean("pref_treat_early_end_as_error", true)

    /** Near the end of an episode, resolve the next one so it opens faster. */
    fun preloadNextEpisode() = preferenceStore.getBoolean("pref_preload_next_episode", true)

    /** Maximum size of the local video cache; 0 turns it off. */
    fun videoCacheMaxMegabytes() = preferenceStore.getInt("pref_video_cache_max_megabytes", 512)

    /** Downloads the next HLS segments ahead of playback. */
    fun prefetchVideoSegments() = preferenceStore.getBoolean("pref_prefetch_video_segments", true)

    /** mpv demuxer buffer in MiB; 0 keeps the automatic 64/32 MiB default. */
    fun playerBufferMegabytes() = preferenceStore.getInt("pref_player_buffer_megabytes", 0)

    /** Drops the cached bytes of an episode once it's seen or downloaded. */
    fun clearVideoCacheWhenDone() = preferenceStore.getBoolean("pref_clear_video_cache_when_done", true)

    /** Starts playback with a smaller demuxer probe. */
    fun fastVideoStart() = preferenceStore.getBoolean("pref_fast_video_start", true)

    /** Retries failed cache parts before giving up on a segment. */
    fun retryFailedVideoParts() = preferenceStore.getBoolean("pref_retry_failed_video_parts", true)

    /** Asks the source again, skipping the link cache, when no cached video works. */
    fun reloadLinksWhenNoneWork() = preferenceStore.getBoolean("pref_reload_links_when_none_work", true)

    // Display

    fun playerFullscreen() = preferenceStore.getBoolean("player_fullscreen", true)
    fun hideControls() = preferenceStore.getBoolean("player_hide_controls", false)
    fun displayVolPer() = preferenceStore.getBoolean("pref_display_vol_as_per", true)
    fun showSystemStatusBar() = preferenceStore.getBoolean("pref_show_system_status_bar", false)
    fun reduceMotion() = preferenceStore.getBoolean("pref_reduce_motion", false)
    fun playerTimeToDisappear() = preferenceStore.getInt("pref_player_time_to_disappear", 4000)
    fun panelOpacity() = preferenceStore.getInt("pref_panel_opacity", 60)

    // Skip intro button

    // Ported/adapted from Animetail r10013 (Apache-2.0)
    fun openingSkipMode() = preferenceStore.getEnum("pref_opening_skip_mode", legacyChapterSkipMode())
    fun endingSkipMode() = preferenceStore.getEnum("pref_ending_skip_mode", legacyChapterSkipMode())

    /**
     * Before the opening and ending modes, one set of switches applied to every typed chapter;
     * the modes default to what those switches did until they are set.
     */
    private fun legacyChapterSkipMode(): ChapterSkipMode = when {
        !preferenceStore.getBoolean("pref_enable_skip_intro", true).get() -> ChapterSkipMode.Off
        preferenceStore.getBoolean("pref_enable_netflixStyle_aniskip", false).get() -> ChapterSkipMode.Countdown
        preferenceStore.getBoolean("pref_enable_auto_skip_ani_skip", false).get() -> ChapterSkipMode.AutoSkip
        else -> ChapterSkipMode.Button
    }
    fun waitingTimeIntroSkip() = preferenceStore.getInt("pref_waiting_time_aniskip", 5)
    fun aniSkipEnabled() = preferenceStore.getBoolean("pref_enable_ani_skip", false)
    fun disableAniSkipOnChapters() = preferenceStore.getBoolean("pref_disabled_ani_skip_chapters", false)

    // Legacy switches restored in the intro-skip settings. They write the per-type modes, so the
    // planner and the dropdowns stay in sync.
    fun skipIntroEnabled() = preferenceStore.getBoolean("pref_enable_skip_intro", true)
    fun autoSkipEnabled() = preferenceStore.getBoolean("pref_enable_auto_skip_ani_skip", false)
    fun netflixStyleSkipEnabled() = preferenceStore.getBoolean("pref_enable_netflixStyle_aniskip", false)

    // PiP

    fun enablePip() = preferenceStore.getBoolean("pref_enable_pip", true)
    fun pipEpisodeToasts() = preferenceStore.getBoolean("pref_pip_episode_toasts", true)
    fun pipOnExit() = preferenceStore.getBoolean("pref_pip_on_exit", false)
    fun pipReplaceWithPrevious() = preferenceStore.getBoolean("pip_replace_with_previous", false)

    // External player

    fun alwaysUseExternalPlayer() = preferenceStore.getBoolean(
        "pref_always_use_external_player",
        false,
    )
    fun externalPlayerPreference() = preferenceStore.getString("external_player_preference", "")

    // Non-preferences

    fun playerSpeed() = preferenceStore.getFloat("pref_player_speed", 1f)
    fun speedPresets() = preferenceStore.getStringSet(
        "default_speed_presets",
        setOf("0.25", "0.5", "0.75", "1.0", "1.25", "1.5", "1.75", "2.0", "2.5", "3.0", "3.5", "4.0"),
    )
    fun invertDuration() = preferenceStore.getBoolean("invert_duration", false)
    fun aspectState() = preferenceStore.getEnum("pref_player_aspect_state", VideoAspect.Fit)

    // Old

    fun autoplayEnabled() = preferenceStore.getBoolean("pref_auto_play_enabled", false)
}
