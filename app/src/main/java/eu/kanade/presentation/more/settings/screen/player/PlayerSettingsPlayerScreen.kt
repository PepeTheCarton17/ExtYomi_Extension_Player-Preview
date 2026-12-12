package eu.kanade.presentation.more.settings.screen.player

import android.os.Build
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.source.anime.interactor.GetEnabledAnimeSources
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.ui.browse.migration.MigrationSourcePriorityScreen
import eu.kanade.tachiyomi.ui.player.JUST_PLAYER
import eu.kanade.tachiyomi.ui.player.MPV_KT
import eu.kanade.tachiyomi.ui.player.MPV_KT_PREVIEW
import eu.kanade.tachiyomi.ui.player.MPV_PLAYER
import eu.kanade.tachiyomi.ui.player.MPV_REMOTE
import eu.kanade.tachiyomi.ui.player.MX_PLAYER
import eu.kanade.tachiyomi.ui.player.MX_PLAYER_FREE
import eu.kanade.tachiyomi.ui.player.MX_PLAYER_PRO
import eu.kanade.tachiyomi.ui.player.NEXT_PLAYER
import eu.kanade.tachiyomi.ui.player.PlayerOrientation
import eu.kanade.tachiyomi.ui.player.VLC_PLAYER
import eu.kanade.tachiyomi.ui.player.WEB_VIDEO_CASTER
import eu.kanade.tachiyomi.ui.player.X_PLAYER
import eu.kanade.tachiyomi.ui.player.cache.VideoCacheProxy
import eu.kanade.tachiyomi.ui.player.loader.HosterCache
import eu.kanade.tachiyomi.ui.player.loader.HosterPriority
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipMode
import eu.kanade.tachiyomi.util.LocalHttpServerHolder
import eu.kanade.tachiyomi.util.LocalHttpServerService
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.source.anime.model.AnimeSource
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.text.NumberFormat

object PlayerSettingsPlayerScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = AYMR.strings.pref_player_internal

    @Composable
    override fun getPreferences(): List<Preference> {
        val playerPreferences = remember { Injekt.get<PlayerPreferences>() }
        val basePreferences = remember { Injekt.get<BasePreferences>() }
        val deviceSupportsPip = basePreferences.deviceHasPip()

        return listOfNotNull(
            Preference.PreferenceItem.ListPreference(
                preference = playerPreferences.progressPreference(),
                entries = persistentMapOf(
                    1.00F to stringResource(AYMR.strings.pref_progress_100),
                    0.95F to stringResource(AYMR.strings.pref_progress_95),
                    0.90F to stringResource(AYMR.strings.pref_progress_90),
                    0.85F to stringResource(AYMR.strings.pref_progress_85),
                    0.80F to stringResource(AYMR.strings.pref_progress_80),
                    0.75F to stringResource(AYMR.strings.pref_progress_75),
                    0.70F to stringResource(AYMR.strings.pref_progress_70),
                ),
                title = stringResource(AYMR.strings.pref_progress_mark_as_seen),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = playerPreferences.preserveWatchingPosition(),
                title = stringResource(AYMR.strings.pref_preserve_watching_position),
            ),
            Preference.PreferenceItem.ListPreference(
                preference = playerPreferences.defaultPlayerOrientationType(),
                entries = PlayerOrientation.entries.associateWith {
                    stringResource(it.titleRes)
                }.toPersistentMap(),
                title = stringResource(AYMR.strings.pref_category_player_orientation),
            ),
            getControlsGroup(playerPreferences = playerPreferences),
            getHosterGroup(playerPreferences = playerPreferences),
            getVideoCacheGroup(playerPreferences = playerPreferences),
            getDisplayGroup(playerPreferences = playerPreferences),
            getIntroSkipGroup(playerPreferences = playerPreferences),
            if (deviceSupportsPip) getPipGroup(playerPreferences = playerPreferences) else null,
            getExternalPlayerGroup(
                playerPreferences = playerPreferences,
                basePreferences = basePreferences,
            ),
            getCastServerGroup(),
        )
    }

    @Composable
    private fun getControlsGroup(playerPreferences: PlayerPreferences): Preference.PreferenceGroup {
        val allowGestures = playerPreferences.allowGestures()
        val showLoading = playerPreferences.showLoadingCircle()
        val showChapter = playerPreferences.showCurrentChapter()
        val rememberPlayerBrightness = playerPreferences.rememberPlayerBrightness()
        val rememberPlayerVolume = playerPreferences.rememberPlayerVolume()

        return Preference.PreferenceGroup(
            title = stringResource(AYMR.strings.pref_category_controls),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = allowGestures,
                    title = stringResource(AYMR.strings.pref_controls_allow_gestures_in_panels),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = showLoading,
                    title = stringResource(AYMR.strings.pref_controls_show_loading),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = showChapter,
                    title = stringResource(AYMR.strings.pref_controls_show_chapter_indicator),
                    subtitle = stringResource(AYMR.strings.pref_controls_show_chapter_indicator_info),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = rememberPlayerBrightness,
                    title = stringResource(AYMR.strings.pref_remember_brightness),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = rememberPlayerVolume,
                    title = stringResource(AYMR.strings.pref_remember_volume),
                ),
            ),
        )
    }

    @Composable
    private fun getHosterGroup(playerPreferences: PlayerPreferences): Preference.PreferenceGroup {
        val navigator = LocalNavigator.currentOrThrow
        val showFailure = playerPreferences.showFailedHosters()
        val showEmpty = playerPreferences.showEmptyHosters()
        val autoSourceFallback = playerPreferences.autoSourceFallback()
        val fallbackEnabled by autoSourceFallback.collectAsState()

        val savedPriority = playerPreferences.hosterPriority()
        val savedDisabled = playerPreferences.disabledHosters()
        val knownHosters = playerPreferences.knownHosters().get()
        val priorityOrder = (HosterPriority.parseNames(savedPriority.get()) + knownHosters.sorted()).distinct()
        var showHosterPriority by remember { mutableStateOf(false) }

        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val sourcePreferences = remember { Injekt.get<SourcePreferences>() }
        val getEnabledAnimeSources = remember { Injekt.get<GetEnabledAnimeSources>() }
        var animeSources by remember { mutableStateOf(emptyList<AnimeSource>()) }
        LaunchedEffect(Unit) {
            getEnabledAnimeSources.subscribe().collect { animeSources = it }
        }
        var showSourcePicker by remember { mutableStateOf(false) }
        var pickedSource by remember { mutableStateOf<AnimeSource?>(null) }
        val hosterCache = remember { HosterCache.shared() }
        var hosterCacheBytes by remember { mutableLongStateOf(0L) }
        LaunchedEffect(Unit) {
            hosterCacheBytes = withContext(Dispatchers.IO) { hosterCache.sizeBytes() }
        }
        val offLabel = stringResource(MR.strings.off)
        val hosterListCacheEntries = HOSTER_LIST_CACHE_DURATIONS.associateWith {
            if (it == 0) offLabel else formatCacheDuration(it)
        }.toPersistentMap()
        val hosterCacheEntries = HOSTER_CACHE_DURATIONS.associateWith {
            if (it == 0) offLabel else formatCacheDuration(it)
        }.toPersistentMap()

        if (showHosterPriority) {
            HosterPriorityDialog(
                order = priorityOrder,
                disabled = HosterPriority.parseNames(savedDisabled.get()).toSet(),
                onDismissRequest = { showHosterPriority = false },
                onConfirm = { order, disabled ->
                    savedPriority.set(order.joinToString(", "))
                    savedDisabled.set(disabled.joinToString(", "))
                    showHosterPriority = false
                },
                onReset = {
                    savedPriority.set("")
                    savedDisabled.set("")
                },
            )
        }
        if (showSourcePicker) {
            HosterPrioritySourcePickerDialog(
                sources = animeSources.map { it.id to it.name }.distinct(),
                onDismissRequest = { showSourcePicker = false },
                onPick = { picked ->
                    showSourcePicker = false
                    pickedSource = animeSources.firstOrNull { it.id == picked.first }
                },
            )
        }
        pickedSource?.let { source ->
            val order = (
                HosterPriority.parseNames(
                    sourcePreferences.hosterPriorityForSource(source.id) ?: savedPriority.get(),
                ) + knownHosters.sorted()
                ).distinct()
            val disabled = HosterPriority.parseNames(
                sourcePreferences.hosterDisabledForSource(source.id) ?: savedDisabled.get(),
            ).toSet()
            HosterPriorityDialog(
                order = order,
                disabled = disabled,
                onDismissRequest = { pickedSource = null },
                onConfirm = { newOrder, newDisabled ->
                    sourcePreferences.rememberHosterPriorityForSource(
                        source.id,
                        newOrder.joinToString(", "),
                        newDisabled.joinToString(", "),
                    )
                    pickedSource = null
                },
                onReset = {
                    sourcePreferences.forgetHosterPriorityForSource(source.id)
                },
            )
        }

        return Preference.PreferenceGroup(
            title = stringResource(AYMR.strings.pref_hosters),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = showFailure,
                    title = stringResource(AYMR.strings.pref_hosters_show_failure),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = showEmpty,
                    title = stringResource(AYMR.strings.pref_hosters_show_empty),
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(AYMR.strings.pref_hosters_priority),
                    subtitle = if (priorityOrder.isEmpty()) {
                        stringResource(AYMR.strings.player_hoster_priority_empty)
                    } else {
                        stringResource(AYMR.strings.pref_hosters_priority_summary)
                    },
                    onClick = { showHosterPriority = true },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.rememberLastVideo(),
                    title = stringResource(AYMR.strings.pref_remember_last_video),
                    subtitle = stringResource(AYMR.strings.pref_remember_last_video_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.rememberTrackChoices(),
                    title = stringResource(AYMR.strings.pref_remember_track_choices),
                    subtitle = stringResource(AYMR.strings.pref_remember_track_choices_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.playFinishedDownload(),
                    title = stringResource(AYMR.strings.pref_play_finished_download),
                    subtitle = stringResource(AYMR.strings.pref_play_finished_download_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.switchOnFailure(),
                    title = stringResource(AYMR.strings.pref_hosters_switch_on_error),
                    subtitle = stringResource(AYMR.strings.pref_hosters_switch_on_error_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.treatEarlyEndAsError(),
                    title = stringResource(AYMR.strings.pref_treat_early_end_as_error),
                    subtitle = stringResource(AYMR.strings.pref_treat_early_end_as_error_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.preloadNextEpisode(),
                    title = stringResource(AYMR.strings.pref_preload_next_episode),
                    subtitle = stringResource(AYMR.strings.pref_preload_next_episode_summary),
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(AYMR.strings.pref_hosters_priority_source),
                    subtitle = stringResource(AYMR.strings.pref_hosters_priority_source_summary),
                    onClick = { showSourcePicker = true },
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = playerPreferences.hosterListCacheMinutes(),
                    entries = hosterListCacheEntries,
                    title = stringResource(AYMR.strings.pref_hoster_list_cache_duration),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = playerPreferences.hosterCacheMinutes(),
                    entries = hosterCacheEntries,
                    title = stringResource(AYMR.strings.pref_hoster_cache_duration),
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(AYMR.strings.pref_hoster_cache_clear),
                    subtitle = if (hosterCacheBytes > 0) {
                        "${stringResource(AYMR.strings.pref_hoster_cache_clear_summary)} · " +
                            Formatter.formatFileSize(context, hosterCacheBytes)
                    } else {
                        stringResource(AYMR.strings.pref_hoster_cache_clear_summary)
                    },
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { hosterCache.clear() }
                            hosterCacheBytes = 0L
                            context.toast(AYMR.strings.pref_hoster_cache_cleared)
                        }
                    },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = autoSourceFallback,
                    title = stringResource(AYMR.strings.pref_auto_source_fallback),
                    subtitle = stringResource(AYMR.strings.pref_auto_source_fallback_summary),
                ),
                // Same source-priority list used by migration, so the user can set the fallback order
                // right here instead of hunting through the migration screens.
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(AYMR.strings.migration_source_priority),
                    subtitle = stringResource(AYMR.strings.pref_source_priority_summary),
                    enabled = fallbackEnabled,
                    onClick = { navigator.push(MigrationSourcePriorityScreen(isManga = false)) },
                ),
            ),
        )
    }

    @Composable
    private fun getVideoCacheGroup(playerPreferences: PlayerPreferences): Preference.PreferenceGroup {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val cacheEnabled by playerPreferences.videoCacheMaxMegabytes().collectAsState()
        val bufferMegabytes by playerPreferences.playerBufferMegabytes().collectAsState()
        val bufferText = if (bufferMegabytes > 0) {
            Formatter.formatFileSize(context, bufferMegabytes * 1024L * 1024L)
        } else {
            stringResource(AYMR.strings.pref_player_buffer_auto)
        }
        var usedBytes by remember { mutableLongStateOf(0L) }
        LaunchedEffect(Unit) {
            usedBytes = withContext(Dispatchers.IO) { VideoCacheProxy.sharedStore(context).sizeBytes() }
        }

        val cacheEntries = VIDEO_CACHE_SIZES_MB.associateWith { megabytes ->
            if (megabytes == 0) {
                stringResource(AYMR.strings.pref_video_cache_off)
            } else {
                Formatter.formatFileSize(context, megabytes * 1024L * 1024L)
            }
        }.toPersistentMap()
        val bufferEntries = PLAYER_BUFFER_SIZES_MB.associateWith { megabytes ->
            if (megabytes == 0) {
                stringResource(AYMR.strings.pref_player_buffer_auto)
            } else {
                Formatter.formatFileSize(context, megabytes * 1024L * 1024L)
            }
        }.toPersistentMap()

        return Preference.PreferenceGroup(
            title = stringResource(AYMR.strings.pref_video_cache),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.ListPreference(
                    preference = playerPreferences.videoCacheMaxMegabytes(),
                    entries = cacheEntries,
                    title = stringResource(AYMR.strings.pref_video_cache_size),
                    subtitle = stringResource(
                        AYMR.strings.pref_video_cache_size_summary,
                        Formatter.formatFileSize(context, cacheEnabled * 1024L * 1024L),
                    ),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.prefetchVideoSegments(),
                    title = stringResource(AYMR.strings.pref_prefetch_video_segments),
                    subtitle = stringResource(AYMR.strings.pref_prefetch_video_segments_summary),
                    enabled = cacheEnabled > 0,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.clearVideoCacheWhenDone(),
                    title = stringResource(AYMR.strings.pref_clear_video_cache_when_done),
                    subtitle = stringResource(AYMR.strings.pref_clear_video_cache_when_done_summary),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = playerPreferences.playerBufferMegabytes(),
                    entries = bufferEntries,
                    title = stringResource(AYMR.strings.pref_player_buffer),
                    subtitle = stringResource(AYMR.strings.pref_player_buffer_summary, bufferText),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.fastVideoStart(),
                    title = stringResource(AYMR.strings.pref_fast_video_start),
                    subtitle = stringResource(AYMR.strings.pref_fast_video_start_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.retryFailedVideoParts(),
                    title = stringResource(AYMR.strings.pref_retry_failed_video_parts),
                    subtitle = stringResource(AYMR.strings.pref_retry_failed_video_parts_summary),
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(AYMR.strings.pref_video_cache_clear),
                    subtitle = stringResource(
                        AYMR.strings.pref_video_cache_clear_summary,
                        Formatter.formatFileSize(context, usedBytes),
                    ),
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                VideoCacheProxy.sharedStore(context).clear()
                            }
                            usedBytes = 0L
                            context.toast(AYMR.strings.pref_video_cache_cleared)
                        }
                    },
                ),
            ),
        )
    }

    @Composable
    private fun getDisplayGroup(playerPreferences: PlayerPreferences): Preference.PreferenceGroup {
        val fullScreen = playerPreferences.playerFullscreen()
        val hideControls = playerPreferences.hideControls()
        val displayVol = playerPreferences.displayVolPer()
        val showSystemBar = playerPreferences.showSystemStatusBar()
        val reduceMotion = playerPreferences.reduceMotion()
        val hideTime = playerPreferences.playerTimeToDisappear()

        val panelOpacityPref = playerPreferences.panelOpacity()
        val panelOpacity by panelOpacityPref.collectAsState()
        val numberFormat = remember { NumberFormat.getPercentInstance() }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_display),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = fullScreen,
                    title = stringResource(AYMR.strings.pref_player_fullscreen),
                    enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = hideControls,
                    title = stringResource(AYMR.strings.pref_player_hide_controls),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = displayVol,
                    title = stringResource(AYMR.strings.pref_controls_display_volume_percentage),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = showSystemBar,
                    title = stringResource(AYMR.strings.pref_show_system_bar),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = reduceMotion,
                    title = stringResource(AYMR.strings.pref_reduce_motion),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = hideTime,
                    entries = listOf(500, 1000, 1500, 2000, 2500, 3000, 3500, 4000, 4500, 5000).associateWith {
                        stringResource(AYMR.strings.pref_player_time_to_disappear_summary, it)
                    }.toPersistentMap(),
                    title = stringResource(AYMR.strings.pref_player_time_to_disappear),
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = panelOpacity,
                    valueRange = 0..100,
                    title = stringResource(AYMR.strings.pref_panel_opacity),
                    subtitle = numberFormat.format(panelOpacity / 100f),
                    onValueChanged = {
                        panelOpacityPref.set(it)
                        true
                    },
                ),
            ),
        )
    }

    @Composable
    private fun getIntroSkipGroup(playerPreferences: PlayerPreferences): Preference.PreferenceGroup {
        // Ported/adapted from Animetail r10013 (Apache-2.0)
        val openingSkipMode = playerPreferences.openingSkipMode()
        val endingSkipMode = playerPreferences.endingSkipMode()
        val openingMode by openingSkipMode.collectAsState()
        val endingMode by endingSkipMode.collectAsState()
        val isIntroSkipEnabled = openingMode != ChapterSkipMode.Off || endingMode != ChapterSkipMode.Off
        val usesCountdown = openingMode == ChapterSkipMode.Countdown ||
            endingMode == ChapterSkipMode.Countdown ||
            endingMode == ChapterSkipMode.PlayNext

        val waitingTimeAniSkip = playerPreferences.waitingTimeIntroSkip()

        // Legacy intro-skip switches (enable / auto / Netflix) restored above the per-type modes.
        val skipIntroEnabled = playerPreferences.skipIntroEnabled()
        val autoSkipEnabled = playerPreferences.autoSkipEnabled()
        val netflixStyleEnabled = playerPreferences.netflixStyleSkipEnabled()
        val setBothSkipModes: (ChapterSkipMode) -> Unit = { mode ->
            openingSkipMode.set(mode)
            endingSkipMode.set(mode)
        }
        LaunchedEffect(isIntroSkipEnabled, openingMode, endingMode) {
            if (isIntroSkipEnabled) {
                skipIntroEnabled.set(true)
                autoSkipEnabled.set(
                    openingMode == ChapterSkipMode.AutoSkip || endingMode == ChapterSkipMode.AutoSkip,
                )
                netflixStyleEnabled.set(
                    openingMode == ChapterSkipMode.Countdown || endingMode == ChapterSkipMode.Countdown,
                )
            } else {
                skipIntroEnabled.set(false)
            }
        }

        // AniSkip
        val enableAniSkip = playerPreferences.aniSkipEnabled()
        val disableAniSkipChapters = playerPreferences.disableAniSkipOnChapters()
        val isAniSkipEnabled by enableAniSkip.collectAsState()

        return Preference.PreferenceGroup(
            title = stringResource(AYMR.strings.pref_category_intro_skip),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = skipIntroEnabled,
                    title = stringResource(AYMR.strings.pref_enable_skip_intro),
                    onValueChanged = { enabled ->
                        setBothSkipModes(
                            if (!enabled) {
                                ChapterSkipMode.Off
                            } else {
                                when {
                                    netflixStyleEnabled.get() -> ChapterSkipMode.Countdown
                                    autoSkipEnabled.get() -> ChapterSkipMode.AutoSkip
                                    else -> ChapterSkipMode.Button
                                }
                            },
                        )
                        true
                    },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = autoSkipEnabled,
                    title = stringResource(AYMR.strings.pref_enable_auto_skip_ani_skip),
                    enabled = isIntroSkipEnabled,
                    onValueChanged = { enabled ->
                        if (enabled) {
                            netflixStyleEnabled.set(false)
                            setBothSkipModes(ChapterSkipMode.AutoSkip)
                        } else if (!netflixStyleEnabled.get()) {
                            setBothSkipModes(ChapterSkipMode.Button)
                        }
                        true
                    },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = netflixStyleEnabled,
                    title = stringResource(AYMR.strings.pref_enable_netflix_style_aniskip),
                    enabled = isIntroSkipEnabled,
                    onValueChanged = { enabled ->
                        if (enabled) {
                            autoSkipEnabled.set(false)
                            setBothSkipModes(ChapterSkipMode.Countdown)
                        } else if (!autoSkipEnabled.get()) {
                            setBothSkipModes(ChapterSkipMode.Button)
                        }
                        true
                    },
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = openingSkipMode,
                    entries = ChapterSkipMode.OpeningModes.associateWith {
                        stringResource(it.titleRes)
                    }.toPersistentMap(),
                    title = stringResource(AYMR.strings.pref_opening_skip_mode),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = endingSkipMode,
                    entries = ChapterSkipMode.EndingModes.associateWith {
                        stringResource(it.titleRes)
                    }.toPersistentMap(),
                    title = stringResource(AYMR.strings.pref_ending_skip_mode),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = waitingTimeAniSkip,
                    entries = persistentMapOf(
                        5 to stringResource(AYMR.strings.pref_waiting_time_aniskip_5),
                        6 to stringResource(AYMR.strings.pref_waiting_time_aniskip_6),
                        7 to stringResource(AYMR.strings.pref_waiting_time_aniskip_7),
                        8 to stringResource(AYMR.strings.pref_waiting_time_aniskip_8),
                        9 to stringResource(AYMR.strings.pref_waiting_time_aniskip_9),
                        10 to stringResource(AYMR.strings.pref_waiting_time_aniskip_10),
                    ),
                    title = stringResource(AYMR.strings.pref_chapter_skip_countdown_time),
                    enabled = usesCountdown,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = enableAniSkip,
                    title = stringResource(AYMR.strings.pref_enable_aniskip),
                    enabled = isIntroSkipEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = disableAniSkipChapters,
                    title = stringResource(AYMR.strings.pref_disable_aniskip_chapter),
                    enabled = isIntroSkipEnabled && isAniSkipEnabled,
                ),
                Preference.PreferenceItem.InfoPreference(
                    title = stringResource(AYMR.strings.pref_category_player_aniskip_info),
                    enabled = isIntroSkipEnabled,
                ),
            ),
        )
    }

    @Composable
    private fun getPipGroup(playerPreferences: PlayerPreferences): Preference.PreferenceGroup {
        val enablePip = playerPreferences.enablePip()
        val pipEpisodeToasts = playerPreferences.pipEpisodeToasts()
        val pipOnExit = playerPreferences.pipOnExit()
        val pipReplaceWithPrevious = playerPreferences.pipReplaceWithPrevious()

        val isPipEnabled by enablePip.collectAsState()

        return Preference.PreferenceGroup(
            title = stringResource(AYMR.strings.pref_category_pip),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = enablePip,
                    title = stringResource(AYMR.strings.pref_enable_pip),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = pipEpisodeToasts,
                    title = stringResource(AYMR.strings.pref_pip_episode_toasts),
                    enabled = isPipEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = pipOnExit,
                    title = stringResource(AYMR.strings.pref_pip_on_exit),
                    enabled = isPipEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = pipReplaceWithPrevious,
                    title = stringResource(AYMR.strings.pref_pip_replace_with_previous),
                    enabled = isPipEnabled,
                ),
            ),
        )
    }

    @Composable
    private fun getExternalPlayerGroup(
        playerPreferences: PlayerPreferences,
        basePreferences: BasePreferences,
    ): Preference.PreferenceGroup {
        val alwaysUseExternalPlayer = playerPreferences.alwaysUseExternalPlayer()
        val externalPlayerPreference = playerPreferences.externalPlayerPreference()

        val pm = basePreferences.context.packageManager
        val installedPackages = pm.getInstalledPackages(0)
        val supportedPlayers = installedPackages.filter { it.packageName in externalPlayers }

        val packageNames = supportedPlayers.map { it.packageName }
        val packageNamesReadable = supportedPlayers
            .map { pm.getApplicationLabel(it.applicationInfo!!).toString() }

        val packageNamesMap: Map<String, String> =
            packageNames.zip(packageNamesReadable)
                .toMap()

        return Preference.PreferenceGroup(
            title = stringResource(AYMR.strings.pref_category_external_player),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = alwaysUseExternalPlayer,
                    title = stringResource(AYMR.strings.pref_always_use_external_player),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = externalPlayerPreference,
                    entries = (mapOf("" to "None") + packageNamesMap).toPersistentMap(),
                    title = stringResource(AYMR.strings.pref_external_player_preference),
                ),
            ),
        )
    }

    @Composable
    private fun getCastServerGroup(): Preference.PreferenceGroup {
        val context = LocalContext.current
        val holder = remember { Injekt.get<LocalHttpServerHolder>() }
        return Preference.PreferenceGroup(
            title = stringResource(AYMR.strings.pref_category_castserver),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.EditTextPreference(
                    preference = holder.port(),
                    title = stringResource(AYMR.strings.pref_cast_server_port),
                    onValueChanged = { value ->
                        val port = value.toIntOrNull()
                        if (port == null || port !in 1024..65535) {
                            false
                        } else {
                            LocalHttpServerService.stop(context)
                            true
                        }
                    },
                ),
            ),
        )
    }
}

val externalPlayers = listOf(
    MPV_PLAYER,
    MX_PLAYER,
    MX_PLAYER_FREE,
    MX_PLAYER_PRO,
    VLC_PLAYER,
    MPV_KT,
    MPV_KT_PREVIEW,
    MPV_REMOTE,
    JUST_PLAYER,
    NEXT_PLAYER,
    X_PLAYER,
    WEB_VIDEO_CASTER,
)

private val HOSTER_LIST_CACHE_DURATIONS = listOf(0, 60, 360, 720, 1440, 4320, 10080, 43200)
private val HOSTER_CACHE_DURATIONS = listOf(0, 30, 60, 120, 360, 720, 1440, 43200)
private val VIDEO_CACHE_SIZES_MB = listOf(0, 256, 512, 1024, 2048, 4096)
private val PLAYER_BUFFER_SIZES_MB = listOf(0, 32, 64, 128, 256)

private fun formatCacheDuration(minutes: Int): String = when {
    minutes % 1440 == 0 -> "${minutes / 1440} d"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "$minutes min"
}
