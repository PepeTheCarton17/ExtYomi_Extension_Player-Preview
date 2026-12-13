package eu.kanade.tachiyomi.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.external.ExternalImageActivity
import eu.kanade.tachiyomi.ui.player.external.ExternalPlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalUrlKind
import eu.kanade.tachiyomi.ui.player.external.ExternalUrlRouter
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.LocalNavigationBarPadding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Adds the Home "play a URL" entry (floating link button + dialog) without changing each Home
 * layout. Covers the improved feed, the classic feed, Explore's Inicio page and standalone homes.
 */
@Composable
fun UrlPlaybackOverlay(content: @Composable () -> Unit) {
    var showDialog by remember { mutableStateOf(false) }
    val navBarPadding = LocalNavigationBarPadding.current
    Box(modifier = Modifier.fillMaxSize()) {
        content()
        FloatingActionButton(
            onClick = { showDialog = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = 16.dp,
                    bottom = navBarPadding.calculateBottomPadding() + 16.dp,
                ),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = stringResource(AYMR.strings.url_player_fab),
            )
        }
    }

    if (showDialog) {
        UrlPlaybackDialog(onDismiss = { showDialog = false })
    }
}

@Composable
private fun UrlPlaybackDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val invalidUrl = stringResource(AYMR.strings.url_player_invalid)
    val unsupported = stringResource(AYMR.strings.url_player_unsupported)
    val genericError = stringResource(AYMR.strings.url_player_error)
    val youtubeTitle = stringResource(AYMR.strings.url_player_youtube_title)

    fun open() {
        val normalized = ExternalUrlRouter.normalize(url)
        if (normalized == null) {
            error = invalidUrl
            return
        }
        when (ExternalUrlRouter.kind(normalized)) {
            ExternalUrlKind.YOUTUBE -> {
                val embed = ExternalUrlRouter.youtubeEmbedUrl(normalized)
                if (embed == null) {
                    error = invalidUrl
                    return
                }
                context.startActivity(
                    WebViewActivity.newIntent(
                        context,
                        embed,
                        title = youtubeTitle,
                    ),
                )
                onDismiss()
            }
            ExternalUrlKind.IMAGE -> {
                context.startActivity(ExternalImageActivity.newIntent(context, normalized))
                onDismiss()
            }
            ExternalUrlKind.VIDEO -> {
                loading = true
                error = null
                scope.launch {
                    val prepared = ExternalPlayback.prepareUrl(normalized)
                    loading = false
                    if (prepared == null) {
                        error = genericError
                        return@launch
                    }
                    onDismiss()
                    MainActivity.startPlayerActivity(
                        context = context,
                        animeId = prepared.animeId,
                        episodeId = prepared.episodeId,
                        extPlayer = false,
                        position = prepared.positionMs,
                    )
                }
            }
            ExternalUrlKind.UNSUPPORTED -> error = unsupported
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(AYMR.strings.url_player_title)) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = {
                    url = it
                    error = null
                },
                modifier = Modifier,
                label = { Text(stringResource(AYMR.strings.url_player_hint)) },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { message -> { Text(message) } },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { open() }),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { open() },
                enabled = url.isNotBlank() && !loading,
            ) {
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(AYMR.strings.url_player_open))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}
