package eu.kanade.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.data.relay.AppRelay
import eu.kanade.tachiyomi.ui.watchparty.components.PartySheet
import eu.kanade.tachiyomi.util.system.DeviceCapabilities
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/** Where an already-configured relay can be reused from. */
enum class RelayDeployExisting { DeviceSync, WatchParty }

/**
 * Guide to deploy the BYOW Worker and, when one is already configured, reuse it.
 */
@Composable
fun RelayDeploySheet(
    onDismissRequest: () -> Unit,
    onConfigureAddress: () -> Unit,
    modifier: Modifier = Modifier,
    existing: RelayDeployExisting? = null,
    onUseExisting: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val isWsa = DeviceCapabilities.isWindowsSubsystemForAndroid

    PartySheet(
        title = stringResource(MR.strings.relay_deploy_title),
        onDismissRequest = onDismissRequest,
        subtitle = stringResource(MR.strings.relay_deploy_intro),
        modifier = modifier,
    ) {
        Text(
            text = stringResource(MR.strings.relay_deploy_steps_title),
            style = MaterialTheme.typography.titleMedium,
        )
        DEPLOY_STEPS.forEachIndexed { index, step ->
            DeployStep(number = index + 1, text = stringResource(step))
        }

        if (isWsa) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Text(
                    text = stringResource(MR.strings.relay_deploy_wsa_note),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(MaterialTheme.padding.mediumSmall),
                )
            }
            Button(
                onClick = { context.copyToClipboard(AppRelay.DEPLOY_WORKER_URL, AppRelay.DEPLOY_WORKER_URL) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Text(
                    text = stringResource(MR.strings.relay_deploy_copy_link),
                    modifier = Modifier.padding(start = ButtonDefaults.IconSpacing),
                )
            }
        } else {
            Button(
                onClick = { context.openInBrowser(AppRelay.DEPLOY_WORKER_URL) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Text(
                    text = stringResource(MR.strings.relay_deploy_open_browser),
                    modifier = Modifier.padding(start = ButtonDefaults.IconSpacing),
                )
            }
            OutlinedButton(
                onClick = { context.copyToClipboard(AppRelay.DEPLOY_WORKER_URL, AppRelay.DEPLOY_WORKER_URL) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Text(
                    text = stringResource(MR.strings.relay_deploy_copy_link),
                    modifier = Modifier.padding(start = ButtonDefaults.IconSpacing),
                )
            }
        }

        if (existing != null && onUseExisting != null) {
            Text(
                text = stringResource(MR.strings.relay_deploy_existing_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onUseExisting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        when (existing) {
                            RelayDeployExisting.DeviceSync -> MR.strings.relay_deploy_use_existing_sync
                            RelayDeployExisting.WatchParty -> MR.strings.relay_deploy_use_existing_watch
                        },
                    ),
                )
            }
        }

        OutlinedButton(
            onClick = onConfigureAddress,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(MR.strings.relay_deploy_configure_address))
        }
        Text(
            text = stringResource(MR.strings.relay_deploy_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DeployStep(number: Int, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(
                    horizontal = MaterialTheme.padding.small,
                    vertical = MaterialTheme.padding.extraSmall,
                ),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

private val DEPLOY_STEPS = listOf(
    MR.strings.relay_deploy_step_open,
    MR.strings.relay_deploy_step_name,
    MR.strings.relay_deploy_step_copy,
)
