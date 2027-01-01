package eu.kanade.tachiyomi.ui.player.settings

import eu.kanade.tachiyomi.ui.player.PlayerOrientation
import eu.kanade.tachiyomi.ui.player.VideoAspect
import eu.kanade.tachiyomi.ui.player.cast.CastBackend
import eu.kanade.tachiyomi.ui.player.cast.CastControls
import eu.kanade.tachiyomi.ui.player.cast.CastSendMode
import eu.kanade.tachiyomi.ui.player.transcode.DeviceAv1Support
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import kotlinx.coroutines.flow.stateIn as flowStateIn

/** How AV1 videos are converted live in the player. */
enum class Av1TranscodeMode {
    /** Convert only on devices without hardware 10-bit AV1 decoding. */
    AUTO,

    /** Always convert (the user turned the switch on). */
    ON,

    /** Never convert; play AV1 as it is. */
    OFF,
    ;

    fun enabled(deviceDecodesAv1: Boolean): Boolean = when (this) {
        AUTO -> !deviceDecodesAv1
        ON -> true
        OFF -> false
    }
}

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

    /** Stored AV1 conversion choice; defaults to AUTO. */
    fun av1TranscodeMode() = preferenceStore.getEnum("pref_av1_transcode_mode", Av1TranscodeMode.AUTO)

    /** Whether an AV1 video should be converted live on this device. */
    fun av1TranscodeEnabled(): Boolean =
        av1TranscodeMode().get().enabled(DeviceAv1Support.hasHardwareAv1Decoder)

    /**
     * Switch for the settings screen: AUTO shows on only on devices that can't decode AV1. Turning
     * it on forces conversion everywhere; turning it off disables it everywhere.
     */
    fun av1Transcode(): Preference<Boolean> = Av1TranscodeSwitchPreference(
        mode = av1TranscodeMode(),
        deviceDecodesAv1 = { DeviceAv1Support.hasHardwareAv1Decoder },
    )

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

    // Cast

    fun enableCast() = preferenceStore.getBoolean("pref_enable_cast", false)
    fun enableDlnaCast() = preferenceStore.getBoolean("pref_enable_dlna_cast", false)
    fun dlnaAutoplayNext() = preferenceStore.getBoolean("pref_dlna_autoplay_next", true)
    fun castControls() = preferenceStore.getEnum("pref_cast_controls", CastControls.MINI_PLAYER)

    /** Episodes tapped while a cast device is connected play there instead of in the player. */
    fun castTappedEpisodes() = preferenceStore.getBoolean("pref_cast_tapped_episodes", true)
    fun castSendMode() = preferenceStore.getEnum("pref_cast_send_mode", CastSendMode.ASK)

    /** Tapped episodes go to a cast device, connecting to one first when none is. */
    fun alwaysPlayOnCast() = preferenceStore.getBoolean("pref_always_play_on_cast", false)

    /** Episodes sent to a cast device skip AV1 videos when another server has one it can play. */
    fun castSkipAv1Videos() = preferenceStore.getBoolean("pref_cast_skip_av1_videos", true)
    fun castBubbleAtStart() = preferenceStore.getBoolean("pref_cast_bubble_at_start", false)

    /** Height of the cast button between the top (-1) and the bottom (1) of the space it can use. */
    fun castBubbleVerticalBias() = preferenceStore.getFloat("pref_cast_bubble_vertical_bias", 0f)
    fun castBackend() = preferenceStore.getEnum("pref_cast_backend", CastBackend.AUTO)
    fun castPlaybackSpeed() = preferenceStore.getFloat("pref_cast_playback_speed", 1f)

    /** Google Cast picks devices in the app sheet instead of the Cast SDK's dialog. */
    fun googleCastCustomPicker() = preferenceStore.getBoolean("pref_google_cast_custom_picker", true)

    /** Keeps the cast speed for the next connection instead of starting each one at 1x. */
    fun castRememberSpeed() = preferenceStore.getBoolean("pref_cast_remember_speed", false)

    /** The first time of the cast controls counts down instead of up. */
    fun castStartTimeRemaining() = preferenceStore.getBoolean("pref_cast_start_time_remaining", false)

    /** The second time of the cast controls shows what is left instead of the length. */
    fun castEndTimeRemaining() = preferenceStore.getBoolean("pref_cast_end_time_remaining", false)

    /** Direct casting plays the next queued episode when one ends. */
    fun castQueueAutoplay() = preferenceStore.getBoolean("pref_cast_queue_autoplay", true)
    fun castRetryOtherServer() = preferenceStore.getBoolean("pref_cast_retry_other_server", true)

    /** Sending the episode the device already plays opens its controls instead of loading it again. */
    fun castContinueSameEpisode() = preferenceStore.getBoolean("pref_cast_continue_same_episode", true)

    /** Keeps the Google Cast queue when the connection drops on its own, so it can be resumed. */
    fun castKeepQueueOnDrop() = preferenceStore.getBoolean("pref_cast_keep_queue_on_drop", true)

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

private class Av1TranscodeSwitchPreference(
    private val mode: Preference<Av1TranscodeMode>,
    private val deviceDecodesAv1: () -> Boolean,
) : Preference<Boolean> {

    override fun key(): String = mode.key()

    override fun get(): Boolean = mode.get().enabled(deviceDecodesAv1())

    override fun set(value: Boolean) {
        mode.set(if (value) Av1TranscodeMode.ON else Av1TranscodeMode.OFF)
    }

    override fun isSet(): Boolean = mode.isSet()

    override fun delete() = mode.delete()

    override fun defaultValue(): Boolean = mode.defaultValue().enabled(deviceDecodesAv1())

    override fun changes(): Flow<Boolean> = mode.changes().map { it.enabled(deviceDecodesAv1()) }

    override fun stateIn(scope: CoroutineScope): StateFlow<Boolean> =
        changes().flowStateIn(scope, SharingStarted.Eagerly, get())
}
