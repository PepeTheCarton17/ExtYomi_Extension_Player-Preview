package eu.kanade.presentation.more.settings.screen.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.player.components.HosterPriorityList
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Editor for the player's hoster priority: earlier rows are tried first and unchecked rows are
 * skipped unless nothing else works.
 *
 * Ported from Animetail (Apache-2.0).
 */
@Composable
fun HosterPriorityDialog(
    order: List<String>,
    disabled: Set<String>,
    onDismissRequest: () -> Unit,
    onConfirm: (order: List<String>, disabled: Set<String>) -> Unit,
    onReset: (() -> Unit)? = null,
) {
    var currentOrder by remember { mutableStateOf(order) }
    var currentDisabled by remember { mutableStateOf(disabled) }

    // Servers may finish loading after the dialog opened; take them once without overwriting edits.
    LaunchedEffect(order) {
        if (currentOrder.isEmpty() && order.isNotEmpty()) currentOrder = order
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(AYMR.strings.pref_hosters_priority)) },
        text = {
            Column {
                Text(
                    text = stringResource(AYMR.strings.player_hoster_priority_info),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = MaterialTheme.padding.small),
                )
                if (currentOrder.isEmpty()) {
                    Text(
                        text = stringResource(AYMR.strings.player_hoster_priority_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    HosterPriorityList(
                        order = currentOrder,
                        disabled = currentDisabled,
                        onOrderChange = { currentOrder = it },
                        onDisabledChange = { currentDisabled = it },
                        modifier = Modifier.heightIn(max = 400.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(currentOrder, currentDisabled) },
                enabled = currentOrder.isNotEmpty(),
            ) {
                Text(text = stringResource(MR.strings.action_save))
            }
        },
        dismissButton = {
            Row {
                if (onReset != null) {
                    TextButton(
                        onClick = {
                            onReset()
                            onDismissRequest()
                        },
                    ) {
                        Text(text = stringResource(MR.strings.action_reset))
                    }
                }
                TextButton(onClick = onDismissRequest) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            }
        },
    )
}
