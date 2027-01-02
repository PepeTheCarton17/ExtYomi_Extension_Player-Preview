package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.PreferenceScaffold
import eu.kanade.presentation.util.Screen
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
