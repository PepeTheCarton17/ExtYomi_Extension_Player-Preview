package eu.kanade.tachiyomi.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.main.MainNavigation
import eu.kanade.tachiyomi.ui.player.external.ExternalEpubPlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalImagePlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalPlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalResolverClient
import eu.kanade.tachiyomi.ui.player.external.ExternalUrlKind
import eu.kanade.tachiyomi.ui.player.external.ExternalUrlRouter
import eu.kanade.tachiyomi.ui.player.external.PreparedExternalImage
import eu.kanade.tachiyomi.ui.player.external.PreparedExternalPlayback
import eu.kanade.tachiyomi.ui.player.external.ResolverErrorKind
import eu.kanade.tachiyomi.ui.player.external.resolverErrorKind
import eu.kanade.tachiyomi.ui.player.external.toPlaybackItem
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

private data class MixedPlaybackChoice(
    val label: String,
    val gallery: PreparedExternalImage,
    val playlist: PreparedExternalPlayback,
)

/** Dialog opened from More > Play URL. */
@Composable
fun UrlPlaybackDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var resolverMissing by remember { mutableStateOf(false) }
    var mixedChoice by remember { mutableStateOf<MixedPlaybackChoice?>(null) }
    val invalidUrl = stringResource(AYMR.strings.url_player_invalid)
    val unsupported = stringResource(AYMR.strings.url_player_unsupported)
    val urlUnsupported = stringResource(AYMR.strings.url_player_url_unsupported)
    val extensionUpdate = stringResource(AYMR.strings.url_player_extension_update)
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
            ExternalUrlKind.VIDEO, ExternalUrlKind.AUDIO -> {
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
                            when (resolverErrorKind(resolved.exceptionOrNull())) {
                                ResolverErrorKind.EXTENSION_UPDATE -> {
                                    error = extensionUpdate
                                    resolverMissing = true
                                }
                                ResolverErrorKind.UNSUPPORTED_URL -> {
                                    error = urlUnsupported
                                    resolverMissing = false
                                }
                                ResolverErrorKind.GENERIC -> {
                                    error = genericError
                                    resolverMissing = false
                                }
                            }
                            return@launch
                        }
                        if (media.isGallery) {
                            val gallery = ExternalImagePlayback.prepareGallery(
                                url = normalized,
                                title = media.title,
                                images = media.images,
                                audio = media.audio,
                            )
                            val playlist = if (media.videos.isNotEmpty()) {
                                ExternalPlayback.preparePlaylist(
                                    sourceUrl = normalized,
                                    title = media.title,
                                    items = media.videos.map { it.toPlaybackItem() },
                                )
                            } else {
                                null
                            }
                            when {
                                gallery != null && playlist != null -> {
                                    mixedChoice = MixedPlaybackChoice(
                                        label = normalized,
                                        gallery = gallery,
                                        playlist = playlist,
                                    )
                                }
                                gallery != null -> {
                                    onDismiss()
                                    context.startActivity(
                                        ReaderActivity.newIntent(context, gallery.mangaId, gallery.chapterId),
                                    )
                                }
                                playlist != null -> {
                                    onDismiss()
                                    MainActivity.startPlayerActivity(
                                        context = context,
                                        animeId = playlist.animeId,
                                        episodeId = playlist.episodeId,
                                        extPlayer = false,
                                        position = playlist.positionMs,
                                    )
                                }
                                else -> error = genericError
                            }
                            return@launch
                        }
                        if (media.items.isNotEmpty()) {
                            val prepared = ExternalPlayback.preparePlaylist(
                                sourceUrl = normalized,
                                title = media.title,
                                items = media.items.map { it.toPlaybackItem() },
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
                            return@launch
                        }
                        val mediaUrl = media.url
                        if (mediaUrl == null) {
                            error = genericError
                            return@launch
                        }
                        val prepared = ExternalPlayback.prepareUrl(
                            url = mediaUrl,
                            title = media.title,
                            headers = media.headers,
                            audio = media.audio,
                            sourceUrl = normalized,
                            thumbnail = media.thumbnail,
                            qualities = media.qualities,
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

    val choice = mixedChoice
    if (choice != null) {
        AlertDialog(
            onDismissRequest = { mixedChoice = null },
            title = { Text(stringResource(AYMR.strings.external_share_mixed_title)) },
            text = {
                Text(
                    text = choice.label,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                    TextButton(
                        onClick = {
                            mixedChoice = null
                            onDismiss()
                            context.startActivity(
                                ReaderActivity.newIntent(
                                    context,
                                    choice.gallery.mangaId,
                                    choice.gallery.chapterId,
                                ),
                            )
                        },
                    ) {
                        Text(stringResource(AYMR.strings.external_share_open_images))
                    }
                    TextButton(
                        onClick = {
                            mixedChoice = null
                            onDismiss()
                            scope.launch {
                                MainActivity.startPlayerActivity(
                                    context = context,
                                    animeId = choice.playlist.animeId,
                                    episodeId = choice.playlist.episodeId,
                                    extPlayer = false,
                                    position = choice.playlist.positionMs,
                                )
                            }
                        },
                    ) {
                        Text(stringResource(AYMR.strings.external_share_open_video))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { mixedChoice = null }) {
                    Text(stringResource(MR.strings.action_cancel))
                }
            },
        )
        return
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
                        scope.launch {
                            val clipEntry = clipboard.getClipEntry()
                            url = clipEntry?.clipData
                                ?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                .orEmpty()
                            error = null
                            resolverMissing = false
                        }
                    },
                ) {
                    Text(stringResource(AYMR.strings.url_player_paste))
                }
                if (resolverMissing) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                runCatching { ExternalResolverClient.ensureExtensionRepo(context) }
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
