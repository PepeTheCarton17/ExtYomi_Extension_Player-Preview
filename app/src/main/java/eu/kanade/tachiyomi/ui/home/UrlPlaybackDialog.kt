package eu.kanade.tachiyomi.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.main.MainNavigation
import eu.kanade.tachiyomi.ui.player.external.ExternalEpubPlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalImagePlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalPlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalResolverClient
import eu.kanade.tachiyomi.ui.player.external.ExternalUrlKind
import eu.kanade.tachiyomi.ui.player.external.ExternalUrlRouter
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.launch
import mihon.domain.extensionrepo.anime.interactor.CreateAnimeExtensionRepo
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Dialog opened from More > Play URL. */
@Composable
fun UrlPlaybackDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val createAnimeExtensionRepo = remember { Injekt.get<CreateAnimeExtensionRepo>() }
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var resolverMissing by remember { mutableStateOf(false) }
    val invalidUrl = stringResource(AYMR.strings.url_player_invalid)
    val unsupported = stringResource(AYMR.strings.url_player_unsupported)
    val genericError = stringResource(AYMR.strings.url_player_error)

    fun open() {
        val normalized = ExternalUrlRouter.normalize(url)
        if (normalized == null) {
            error = invalidUrl
            return
        }
        when (ExternalUrlRouter.kind(normalized)) {
            ExternalUrlKind.IMAGE -> {
                loading = true
                error = null
                scope.launch {
                    val prepared = ExternalImagePlayback.prepare(normalized)
                    loading = false
                    if (prepared == null) {
                        error = genericError
                        return@launch
                    }
                    onDismiss()
                    context.startActivity(
                        ReaderActivity.newIntent(context, prepared.mangaId, prepared.chapterId),
                    )
                }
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
            ExternalUrlKind.EPUB -> {
                loading = true
                error = null
                scope.launch {
                    val prepared = ExternalEpubPlayback.prepare(context, normalized)
                    loading = false
                    if (prepared == null) {
                        error = genericError
                        return@launch
                    }
                    onDismiss()
                    context.startActivity(
                        ReaderActivity.newIntent(context, prepared.mangaId, prepared.chapterId),
                    )
                }
            }
            ExternalUrlKind.UNSUPPORTED -> {
                if (!ExternalResolverClient.isInstalled(context)) {
                    resolverMissing = true
                    error = unsupported
                } else {
                    resolverMissing = false
                    loading = true
                    error = null
                    scope.launch {
                        val resolved = ExternalResolverClient.resolve(context, normalized)
                        loading = false
                        val media = resolved.getOrNull()
                        if (media == null) {
                            error = resolved.exceptionOrNull()?.message ?: genericError
                            return@launch
                        }
                        val prepared = ExternalPlayback.prepareUrl(
                            url = media.url,
                            title = media.title,
                            headers = media.headers,
                            sourceUrl = normalized,
                        )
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
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(AYMR.strings.url_player_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        error = null
                        resolverMissing = false
                    },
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
                TextButton(
                    onClick = {
                        url = clipboard.getText()?.text.orEmpty()
                        error = null
                        resolverMissing = false
                    },
                ) {
                    Text(stringResource(AYMR.strings.url_player_paste))
                }
                if (resolverMissing) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    createAnimeExtensionRepo.await(ExternalResolverClient.REPO_URL)
                                }
                                MainNavigation.openAnimeExtensions.trySend(Unit)
                                onDismiss()
                            }
                        },
                    ) {
                        Text(stringResource(AYMR.strings.url_player_module_install))
                    }
                }
            }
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
