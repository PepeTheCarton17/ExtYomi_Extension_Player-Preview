package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.components.RelayDeployExisting
import eu.kanade.presentation.components.RelayDeploySheet
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.PreferenceScaffold
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.watchparty.connection.Relay
import eu.kanade.tachiyomi.ui.watchparty.settings.rememberServerChoices
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncCrossVersionDirection
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncEngine
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncNetworkMode
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncUiState
import eu.kanade.tachiyomi.util.devicesync.crossVersionPolicyConflict
import eu.kanade.tachiyomi.util.devicesync.isCrossVersionPair
import eu.kanade.tachiyomi.util.devicesync.localDeviceSyncVariant
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Secondary screen with the sync preferences that used to crowd the main DeviceSync panel. */
object DeviceSyncSettingsScreen : Screen() {

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val state by DeviceSyncEngine.state.collectAsState()
        val basePreferences = remember { Injekt.get<BasePreferences>() }
        val showCrossVersionOptions by basePreferences.showDeviceSyncCrossVersionOptions().collectAsState()

        var relayInput by rememberSaveable { mutableStateOf("") }
        var relayError by rememberSaveable { mutableStateOf(false) }
        var confirmDeviceSettings by rememberSaveable { mutableStateOf(false) }
        var showRelayDeploySheet by rememberSaveable { mutableStateOf(false) }
        val watchChoices = rememberServerChoices()
        val watchOwnServer = watchChoices.firstNotNullOfOrNull { choice ->
            (choice.server as? Relay.Own)?.address?.takeIf { choice.isEnabled }
        } ?: watchChoices.firstNotNullOfOrNull { (it.server as? Relay.Own)?.address }

        LaunchedEffect(Unit) { DeviceSyncEngine.init(context) }
        LaunchedEffect(state.relayUrl) {
            relayInput = state.relayUrl
            relayError = false
        }

        val localVariant = state.variant.ifBlank { localDeviceSyncVariant() }
        val crossVersionPeers = state.peers.filter { isCrossVersionPair(localVariant, it.variant) }
        val crossVersionConflict = crossVersionPeers.any {
            crossVersionPolicyConflict(localVariant, state.crossVersionDirection, it.variant, it.crossPolicy)
        }

        if (confirmDeviceSettings) {
            AlertDialog(
                onDismissRequest = { confirmDeviceSettings = false },
                title = { Text(stringResource(MR.strings.device_sync_device_settings_title)) },
                text = { Text(stringResource(MR.strings.device_sync_device_settings_warning)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmDeviceSettings = false
                            scope.launch {
                                DeviceSyncEngine.setSyncDeviceSettings(context, true)
                            }
                        },
                    ) {
                        Text(stringResource(MR.strings.action_ok))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDeviceSettings = false }) {
                        Text(stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }

        PreferenceScaffold(
            titleRes = MR.strings.device_sync_configuration,
            onBackPressed = { if (navigator.canPop) navigator.pop() },
            itemsProvider = {
                val items = mutableListOf<Preference>()

                items += Preference.PreferenceGroup(
                    title = stringResource(MR.strings.device_sync_settings_section_network),
                    preferenceItems = persistentListOf(
                        Preference.PreferenceItem.CustomPreference(
                            title = stringResource(MR.strings.device_sync_settings_section_network),
                            content = {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = MaterialTheme.padding.medium),
                                ) {
                                    Text(
                                        stringResource(MR.strings.device_sync_network_mode_title),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    NetworkModeRow(
                                        selected = state.networkMode == DeviceSyncNetworkMode.WIFI,
                                        title = stringResource(MR.strings.device_sync_network_mode_wifi),
                                        hint = stringResource(MR.strings.device_sync_network_mode_wifi_hint),
                                        onClick = {
                                            scope.launch {
                                                DeviceSyncEngine.setNetworkMode(
                                                    context,
                                                    DeviceSyncNetworkMode.WIFI,
                                                )
                                            }
                                        },
                                    )
                                    NetworkModeRow(
                                        selected = state.networkMode == DeviceSyncNetworkMode.ANY,
                                        title = stringResource(MR.strings.device_sync_network_mode_any),
                                        hint = stringResource(MR.strings.device_sync_network_mode_any_hint),
                                        onClick = {
                                            scope.launch {
                                                DeviceSyncEngine.setNetworkMode(
                                                    context,
                                                    DeviceSyncNetworkMode.ANY,
                                                )
                                            }
                                        },
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = relayInput,
                                        onValueChange = {
                                            relayInput = it
                                            relayError = false
                                        },
                                        label = { Text(stringResource(MR.strings.device_sync_relay)) },
                                        placeholder = {
                                            Text(stringResource(MR.strings.device_sync_relay_auto_placeholder))
                                        },
                                        enabled = state.networkMode == DeviceSyncNetworkMode.ANY,
                                        singleLine = true,
                                        isError = relayError,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Text(
                                        text = stringResource(
                                            if (state.networkMode == DeviceSyncNetworkMode.ANY) {
                                                MR.strings.device_sync_relay_hint
                                            } else {
                                                MR.strings.device_sync_relay_disabled_wifi
                                            },
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    if (relayError) {
                                        Text(
                                            text = stringResource(MR.strings.device_sync_relay_invalid),
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    if (state.networkMode == DeviceSyncNetworkMode.ANY) {
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    relayError = !DeviceSyncEngine.setRelayUrl(
                                                        context,
                                                        relayInput,
                                                    )
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(stringResource(MR.strings.device_sync_relay_save))
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(
                                        onClick = { showRelayDeploySheet = true },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(stringResource(MR.strings.device_sync_byow_button))
                                    }
                                    Text(
                                        text = stringResource(MR.strings.device_sync_byow_subtext),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            },
                        ),
                    ),
                )

                items += Preference.PreferenceGroup(
                    title = stringResource(MR.strings.device_sync_settings_section_sync),
                    preferenceItems = persistentListOf(
                        Preference.PreferenceItem.CustomPreference(
                            title = stringResource(MR.strings.device_sync_device_preferences_title),
                            content = {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = MaterialTheme.padding.medium),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = state.syncDeviceSettings,
                                            onCheckedChange = { enabled ->
                                                if (enabled) {
                                                    confirmDeviceSettings = true
                                                } else {
                                                    scope.launch {
                                                        DeviceSyncEngine.setSyncDeviceSettings(context, false)
                                                    }
                                                }
                                            },
                                        )
                                        Text(stringResource(MR.strings.device_sync_settings_toggle))
                                    }
                                    Text(
                                        stringResource(MR.strings.device_sync_settings_toggle_summary),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = state.backgroundSync,
                                            onCheckedChange = { enabled ->
                                                scope.launch {
                                                    DeviceSyncEngine.setBackgroundSync(context, enabled)
                                                }
                                            },
                                        )
                                        Text(stringResource(MR.strings.device_sync_background_toggle))
                                    }
                                    Text(
                                        stringResource(MR.strings.device_sync_background_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = state.wifiOnly,
                                            onCheckedChange = { enabled ->
                                                scope.launch {
                                                    DeviceSyncEngine.setWifiOnly(context, enabled)
                                                }
                                            },
                                        )
                                        Text(stringResource(MR.strings.device_sync_wifi_only_toggle))
                                    }
                                    Text(
                                        stringResource(MR.strings.device_sync_wifi_only_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            },
                        ),
                    ),
                )

                if (showCrossVersionOptions) {
                    items += Preference.PreferenceGroup(
                        title = stringResource(MR.strings.pref_device_sync_cross_version_section),
                        preferenceItems = persistentListOf(
                            Preference.PreferenceItem.CustomPreference(
                                title = stringResource(MR.strings.device_sync_cross_version_section),
                                content = {
                                    CrossVersionSyncOptions(
                                        state = state,
                                        localVariant = localVariant,
                                        crossPeerCount = crossVersionPeers.size,
                                        policyConflict = crossVersionConflict,
                                        onAutoSyncChange = { enabled ->
                                            scope.launch {
                                                DeviceSyncEngine.setCrossVersionAutoSync(context, enabled)
                                            }
                                        },
                                        onDirectionChange = { direction ->
                                            scope.launch {
                                                DeviceSyncEngine.setCrossVersionDirection(context, direction)
                                            }
                                        },
                                        onSyncNow = { scope.launch { DeviceSyncEngine.syncNowManually() } },
                                    )
                                },
                            ),
                        ),
                    )
                }

                items
            },
        )

        if (showRelayDeploySheet) {
            RelayDeploySheet(
                onDismissRequest = { showRelayDeploySheet = false },
                onConfigureAddress = { showRelayDeploySheet = false },
                existing = watchOwnServer?.let { RelayDeployExisting.WatchParty },
                onUseExisting = watchOwnServer?.let { address ->
                    {
                        relayInput = address
                        scope.launch {
                            if (state.networkMode != DeviceSyncNetworkMode.ANY) {
                                DeviceSyncEngine.setNetworkMode(context, DeviceSyncNetworkMode.ANY)
                            }
                            relayError = !DeviceSyncEngine.setRelayUrl(context, address)
                            showRelayDeploySheet = false
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun NetworkModeRow(
    selected: Boolean,
    title: String,
    hint: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CrossVersionSyncOptions(
    state: DeviceSyncUiState,
    localVariant: String,
    crossPeerCount: Int,
    policyConflict: Boolean,
    onAutoSyncChange: (Boolean) -> Unit,
    onDirectionChange: (DeviceSyncCrossVersionDirection) -> Unit,
    onSyncNow: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium),
    ) {
        Text(stringResource(MR.strings.device_sync_cross_version_info))
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(
                MR.strings.device_sync_cross_version_this_app,
                deviceSyncVariantLabel(localVariant),
            ),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = state.crossVersionAutoSync,
                onCheckedChange = onAutoSyncChange,
            )
            Text(stringResource(MR.strings.device_sync_cross_version_auto))
        }
        Text(stringResource(MR.strings.device_sync_cross_version_direction))
        DeviceSyncCrossVersionDirection.entries.forEach { direction ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = state.crossVersionDirection == direction,
                    onClick = { onDirectionChange(direction) },
                )
                Text(stringResource(crossVersionDirectionLabel(direction)))
            }
        }
        Text(stringResource(MR.strings.device_sync_cross_version_direction_hint))
        if (policyConflict) {
            Text(
                text = stringResource(MR.strings.device_sync_cross_version_conflict),
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(stringResource(MR.strings.device_sync_cross_version_peers, crossPeerCount))
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onSyncNow,
            enabled = !state.syncBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.syncBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.size(8.dp))
                Text(stringResource(MR.strings.device_sync_sync_working))
            } else {
                Text(stringResource(MR.strings.device_sync_cross_version_sync_now))
            }
        }
    }
}

private fun crossVersionDirectionLabel(direction: DeviceSyncCrossVersionDirection) = when (direction) {
    DeviceSyncCrossVersionDirection.BOTH -> MR.strings.device_sync_cross_version_both
    DeviceSyncCrossVersionDirection.STABLE_TO_PREVIEW -> MR.strings.device_sync_cross_version_stable_to_preview
    DeviceSyncCrossVersionDirection.PREVIEW_TO_STABLE -> MR.strings.device_sync_cross_version_preview_to_stable
}

@Composable
internal fun deviceSyncVariantLabel(variant: String): String = when (variant) {
    "stable" -> stringResource(MR.strings.device_sync_variant_stable)
    "preview" -> stringResource(MR.strings.device_sync_variant_preview)
    "debug" -> stringResource(MR.strings.device_sync_variant_debug)
    else -> stringResource(MR.strings.device_sync_variant_unknown)
}
