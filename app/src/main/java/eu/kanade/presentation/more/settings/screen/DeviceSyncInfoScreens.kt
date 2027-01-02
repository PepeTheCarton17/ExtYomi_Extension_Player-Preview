package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.RelayDeploySheet
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.PreferenceScaffold
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncEngine
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/** Long explanations that would otherwise crowd the device sync panel. */
object DeviceSyncAboutScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        PreferenceScaffold(
            titleRes = MR.strings.device_sync_about_title,
            onBackPressed = { if (navigator.canPop) navigator.pop() },
            itemsProvider = {
                listOf(
                    aboutGroup(MR.strings.device_sync_about_section_what, MR.strings.device_sync_about_what),
                    aboutGroup(MR.strings.device_sync_about_section_network, MR.strings.device_sync_about_network),
                    aboutGroup(
                        MR.strings.device_sync_about_section_security,
                        MR.strings.device_sync_about_security,
                    ),
                    aboutGroup(MR.strings.device_sync_about_section_events, MR.strings.device_sync_ack_info),
                    aboutGroup(
                        MR.strings.device_sync_about_section_device_preferences,
                        MR.strings.device_sync_device_settings_sender_note,
                    ),
                    aboutGroup(MR.strings.device_sync_about_section_wsa, MR.strings.device_sync_about_wsa),
                )
            },
        )
    }
}

/** Shown when the shared relay hits its daily limit, is saturated or rejects the app key. */
@Composable
internal fun DeviceSyncRelayLimitNotice(error: String, onConfigure: () -> Unit) {
    var showRelayDeploySheet by rememberSaveable { mutableStateOf(false) }
    val title = when (error) {
        DeviceSyncEngine.RELAY_BUSY -> MR.strings.device_sync_limit_busy_title
        DeviceSyncEngine.RELAY_AUTH_ERROR -> MR.strings.device_sync_limit_auth_title
        else -> MR.strings.device_sync_limit_daily_title
    }
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.mediumSmall),
        colors = CardDefaults.cardColors(
            containerColor = colors.errorContainer,
            contentColor = colors.onErrorContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(MR.strings.device_sync_limit_body), style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = { showRelayDeploySheet = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(MR.strings.device_sync_byow_button))
            }
            Text(
                text = stringResource(MR.strings.device_sync_byow_subtext),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = onConfigure, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(MR.strings.device_sync_byow_configure))
            }
        }
    }
    if (showRelayDeploySheet) {
        RelayDeploySheet(
            onDismissRequest = { showRelayDeploySheet = false },
            onConfigureAddress = {
                showRelayDeploySheet = false
                onConfigure()
            },
        )
    }
}

@Composable
private fun aboutGroup(title: StringResource, body: StringResource) = Preference.PreferenceGroup(
    title = stringResource(title),
    preferenceItems = persistentListOf(
        Preference.PreferenceItem.InfoPreference(stringResource(body)),
    ),
)

/** Short answers to the usual doubts about pairing, networks and pending changes. */
object DeviceSyncFaqScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        PreferenceScaffold(
            titleRes = MR.strings.device_sync_faq_title,
            onBackPressed = { if (navigator.canPop) navigator.pop() },
            itemsProvider = {
                FAQ_ENTRIES.map { entry ->
                    Preference.PreferenceItem.CustomPreference(
                        title = stringResource(entry.question),
                        content = {
                            FaqEntry(
                                question = stringResource(entry.question),
                                answer = stringResource(entry.answer),
                            )
                        },
                    )
                }
            },
        )
    }
}

@Composable
private fun FaqEntry(question: String, answer: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = MaterialTheme.padding.medium,
                vertical = MaterialTheme.padding.mediumSmall,
            ),
    ) {
        Text(
            text = question,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(MaterialTheme.padding.small))
        Text(
            text = answer,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private data class DeviceSyncFaqEntry(
    val question: StringResource,
    val answer: StringResource,
)

private val FAQ_ENTRIES = listOf(
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_connect, MR.strings.device_sync_faq_a_connect),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_modes, MR.strings.device_sync_faq_a_modes),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_relay, MR.strings.device_sync_faq_a_relay),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_wsa, MR.strings.device_sync_faq_a_wsa),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_what, MR.strings.device_sync_faq_a_what),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_password, MR.strings.device_sync_faq_a_password),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_pending, MR.strings.device_sync_faq_a_pending),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_background, MR.strings.device_sync_faq_a_background),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_mobile, MR.strings.device_sync_faq_a_mobile),
    DeviceSyncFaqEntry(MR.strings.device_sync_faq_q_versions, MR.strings.device_sync_faq_a_versions),
)
