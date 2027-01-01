package eu.kanade.presentation.more.settings.screen.player

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.ui.player.cast.CastBackend
import eu.kanade.tachiyomi.ui.player.cast.CastControls
import eu.kanade.tachiyomi.ui.player.cast.CastSendMode
import eu.kanade.tachiyomi.ui.player.cast.disconnectCast
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.util.LocalHttpServerHolder
import eu.kanade.tachiyomi.util.LocalHttpServerService
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

object PlayerSettingsTransmissionScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = TLMR.strings.pref_category_cast

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val playerPreferences = remember { Injekt.get<PlayerPreferences>() }
        val localHttpServerHolder = remember { Injekt.get<LocalHttpServerHolder>() }

        return listOf(
            getCastGroup(playerPreferences = playerPreferences, context = context),
            getCastServerGroup(localHttpServerHolder = localHttpServerHolder, context = context),
        )
    }

    @Composable
    private fun getCastGroup(
        playerPreferences: PlayerPreferences,
        context: Context,
    ): Preference.PreferenceGroup {
        val enableCast = playerPreferences.enableCast()
        val castEnabled by enableCast.collectPreferenceAsState()
        val dlnaEnabled by playerPreferences.enableDlnaCast().collectPreferenceAsState()

        return Preference.PreferenceGroup(
            title = stringResource(TLMR.strings.pref_category_cast),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = enableCast,
                    title = stringResource(TLMR.strings.pref_enable_cast),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.enableDlnaCast(),
                    title = stringResource(TLMR.strings.pref_enable_dlna_cast),
                    subtitle = stringResource(TLMR.strings.pref_enable_dlna_cast_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.dlnaAutoplayNext(),
                    title = stringResource(TLMR.strings.pref_dlna_autoplay_next),
                    subtitle = stringResource(TLMR.strings.pref_dlna_autoplay_next_summary),
                    enabled = castEnabled && dlnaEnabled,
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = playerPreferences.castControls(),
                    entries = persistentMapOf(
                        CastControls.MINI_PLAYER to stringResource(TLMR.strings.cast_controls_mini_player),
                        CastControls.BUBBLE to stringResource(TLMR.strings.cast_controls_bubble),
                    ),
                    title = stringResource(TLMR.strings.pref_cast_controls),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.castTappedEpisodes(),
                    title = stringResource(TLMR.strings.pref_cast_tapped_episodes),
                    subtitle = stringResource(TLMR.strings.pref_cast_tapped_episodes_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = playerPreferences.castSendMode(),
                    entries = persistentMapOf(
                        CastSendMode.ASK to stringResource(TLMR.strings.cast_send_mode_ask),
                        CastSendMode.PLAY_NOW to stringResource(TLMR.strings.cast_send_play_now),
                        CastSendMode.ADD_TO_QUEUE to stringResource(TLMR.strings.cast_send_add_to_queue),
                    ),
                    title = stringResource(TLMR.strings.pref_cast_send_mode),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.castSkipAv1Videos(),
                    title = stringResource(TLMR.strings.pref_cast_skip_av1_videos),
                    subtitle = stringResource(TLMR.strings.pref_cast_skip_av1_videos_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.castQueueAutoplay(),
                    title = stringResource(TLMR.strings.pref_cast_queue_autoplay),
                    subtitle = stringResource(TLMR.strings.pref_cast_queue_autoplay_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.castRetryOtherServer(),
                    title = stringResource(TLMR.strings.pref_cast_retry_other_server),
                    subtitle = stringResource(TLMR.strings.pref_cast_retry_other_server_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.castContinueSameEpisode(),
                    title = stringResource(TLMR.strings.pref_cast_continue_same_episode),
                    subtitle = stringResource(TLMR.strings.pref_cast_continue_same_episode_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.castKeepQueueOnDrop(),
                    title = stringResource(TLMR.strings.pref_cast_keep_queue_on_drop),
                    subtitle = stringResource(TLMR.strings.pref_cast_keep_queue_on_drop_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.googleCastCustomPicker(),
                    title = stringResource(TLMR.strings.pref_google_cast_custom_picker),
                    subtitle = stringResource(TLMR.strings.pref_google_cast_custom_picker_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = playerPreferences.castRememberSpeed(),
                    title = stringResource(TLMR.strings.pref_cast_remember_speed),
                    subtitle = stringResource(TLMR.strings.pref_cast_remember_speed_summary),
                    enabled = castEnabled,
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = playerPreferences.castBackend(),
                    entries = persistentMapOf(
                        CastBackend.AUTO to stringResource(TLMR.strings.cast_backend_auto),
                        CastBackend.GOOGLE_CAST to stringResource(TLMR.strings.cast_backend_google),
                        CastBackend.DIRECT to stringResource(TLMR.strings.cast_backend_direct),
                    ),
                    title = stringResource(TLMR.strings.pref_cast_backend),
                    subtitle = "%s\n" + stringResource(TLMR.strings.pref_cast_backend_summary),
                    enabled = castEnabled,
                    dialogMessage = stringResource(TLMR.strings.pref_cast_backend_switch_notice),
                    onValueChanged = {
                        disconnectCast(context)
                        true
                    },
                ),
            ),
        )
    }

    @Composable
    private fun getCastServerGroup(
        localHttpServerHolder: LocalHttpServerHolder,
        context: Context,
    ): Preference.PreferenceGroup {
        val running by LocalHttpServerService.running.collectAsState()
        val port by localHttpServerHolder.port().collectPreferenceAsState()

        return Preference.PreferenceGroup(
            title = stringResource(TLMR.strings.pref_category_castserver),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TLMR.strings.pref_cast_server_status),
                    subtitle = if (running) {
                        stringResource(TLMR.strings.pref_cast_server_running, port)
                    } else {
                        stringResource(TLMR.strings.pref_cast_server_stopped)
                    },
                    onClick = {
                        if (running) {
                            LocalHttpServerService.stop(context)
                        } else {
                            LocalHttpServerService.start(context)
                        }
                    },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = localHttpServerHolder.autoStop(),
                    title = stringResource(TLMR.strings.pref_cast_server_auto_stop),
                    subtitle = stringResource(TLMR.strings.pref_cast_server_auto_stop_summary),
                ),
                Preference.PreferenceItem.EditTextPreference(
                    preference = localHttpServerHolder.port(),
                    title = stringResource(TLMR.strings.pref_cast_server_port),
                    onValueChanged = { value ->
                        val newPort = value.toIntOrNull()
                        if (newPort == null || newPort !in 1024..65535) {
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
