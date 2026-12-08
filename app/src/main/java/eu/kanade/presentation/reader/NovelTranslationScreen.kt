package eu.kanade.presentation.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.reader.translation.NovelTranslationController
import eu.kanade.tachiyomi.ui.reader.translation.NovelTranslationController.State
import eu.kanade.tachiyomi.ui.reader.translation.NovelTranslationLanguage
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Full-screen layer that shows a novel chapter translated on device.
 *
 * It is drawn on top of the text viewer instead of replacing it, so the reading position, the
 * reader menu and the viewers stay untouched. The original text is available from the same overlay
 * through the translate/eye action in the bar.
 *
 * Stateless: the controller state and both paragraph lists come from
 * [eu.kanade.tachiyomi.ui.reader.translation.NovelTranslationController].
 */
@Composable
fun NovelTranslationScreen(
    state: NovelTranslationController.State,
    targetLanguage: NovelTranslationLanguage,
    translatedParagraphs: List<String>,
    originalParagraphs: List<String>,
    showOriginal: Boolean,
    onSelectLanguage: (NovelTranslationLanguage) -> Unit,
    onToggleOriginal: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    textScale: Int,
    lineHeightPercent: Int,
    marginDp: Int,
    modifier: Modifier = Modifier,
) {
    val textStyle = rememberReaderTextStyle(textScale, lineHeightPercent)
    val preparingMessage = stringResource(AYMR.strings.novel_translate_preparing)
    val scrimInteractionSource = remember { MutableInteractionSource() }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        // The layer sits over the live viewer: consume anything the text doesn't use (taps on the
        // margins, bar background) so gestures don't reach the page/webview underneath.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = scrimInteractionSource,
                    indication = null,
                ) {},
        ) {
            TranslationTopBar(
                targetLanguage = targetLanguage,
                showOriginal = showOriginal,
                canToggleOriginal = originalParagraphs.isNotEmpty(),
                onSelectLanguage = onSelectLanguage,
                onToggleOriginal = onToggleOriginal,
                onClose = onClose,
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.TopCenter,
            ) {
                if (showOriginal && originalParagraphs.isNotEmpty()) {
                    TranslationParagraphs(
                        paragraphs = originalParagraphs,
                        textStyle = textStyle,
                        marginDp = marginDp,
                    )
                } else {
                    when (state) {
                        is State.Done -> TranslationParagraphs(
                            paragraphs = translatedParagraphs,
                            textStyle = textStyle,
                            marginDp = marginDp,
                        )

                        is State.Working -> TranslationStatus(
                            message = stringResource(AYMR.strings.novel_translate_working),
                            progress = if (state.totalBlocks > 0) {
                                state.translatedBlocks.toFloat() / state.totalBlocks
                            } else {
                                null
                            },
                        )

                        is State.Error -> TranslationError(message = state.message, onRetry = onRetry)

                        State.EmptyChapter -> TranslationError(message = null, onRetry = onRetry)

                        State.Idle, State.Preparing -> TranslationStatus(message = preparingMessage)
                    }
                }
            }
        }
    }
}

@Composable
private fun TranslationTopBar(
    targetLanguage: NovelTranslationLanguage,
    showOriginal: Boolean,
    canToggleOriginal: Boolean,
    onSelectLanguage: (NovelTranslationLanguage) -> Unit,
    onToggleOriginal: () -> Unit,
    onClose: () -> Unit,
) {
    var languageMenuVisible by remember { mutableStateOf(false) }

    TopAppBar(
        title = {
            Box {
                Column(
                    modifier = Modifier
                        .heightIn(min = MaterialTheme.padding.extraLarge + MaterialTheme.padding.medium)
                        .clickable(
                            onClickLabel = stringResource(AYMR.strings.novel_translate_target),
                            role = Role.Button,
                        ) { languageMenuVisible = true }
                        .padding(vertical = MaterialTheme.padding.extraSmall),
                ) {
                    Text(
                        text = stringResource(AYMR.strings.novel_translate_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Translate,
                            contentDescription = null,
                            modifier = Modifier.height(MaterialTheme.padding.medium),
                        )
                        Text(
                            text = targetLanguage.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = MaterialTheme.padding.extraSmall),
                        )
                        Icon(
                            imageVector = Icons.Outlined.ArrowDropDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                DropdownMenu(
                    expanded = languageMenuVisible,
                    onDismissRequest = { languageMenuVisible = false },
                ) {
                    NovelTranslationLanguage.entries.forEach { language ->
                        DropdownMenuItem(
                            text = { Text(language.label) },
                            onClick = {
                                languageMenuVisible = false
                                onSelectLanguage(language)
                            },
                        )
                    }
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(MR.strings.action_close),
                )
            }
        },
        actions = {
            IconButton(
                onClick = onToggleOriginal,
                enabled = canToggleOriginal,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = stringResource(
                        if (showOriginal) AYMR.strings.novel_translate_on else AYMR.strings.novel_translate_off,
                    ),
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp),
        ),
    )
    HorizontalDivider()
}

@Composable
private fun TranslationParagraphs(
    paragraphs: List<String>,
    textStyle: TextStyle,
    marginDp: Int,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = marginDp.dp,
            end = marginDp.dp,
            top = MaterialTheme.padding.medium,
            bottom = MaterialTheme.padding.extraLarge,
        ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
    ) {
        itemsIndexed(
            items = paragraphs,
            key = { index, _ -> index },
        ) { _, paragraph ->
            SelectionContainer {
                Text(
                    text = paragraph,
                    style = textStyle,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun TranslationStatus(
    message: String,
    progress: Float? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaterialTheme.padding.large, vertical = MaterialTheme.padding.extraLarge),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            CircularProgressIndicator()
        }

        Spacer(modifier = Modifier.height(MaterialTheme.padding.medium))

        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(MaterialTheme.padding.small))

        Text(
            text = stringResource(AYMR.strings.novel_translate_model_download),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TranslationError(
    message: String?,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaterialTheme.padding.large, vertical = MaterialTheme.padding.extraLarge),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(AYMR.strings.novel_translate_failed),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )

        message?.takeIf { it.isNotBlank() }?.let {
            Spacer(modifier = Modifier.height(MaterialTheme.padding.small))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = MAX_ERROR_MESSAGE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(MaterialTheme.padding.small))

        TextButton(onClick = onRetry) {
            Text(text = stringResource(MR.strings.action_retry))
        }
    }
}

/** Reader typography (body size + line height from the novel reader preferences), still scalable. */
@Composable
private fun rememberReaderTextStyle(textScalePercent: Int, lineHeightPercent: Int): TextStyle {
    val base = MaterialTheme.typography.bodyLarge
    return remember(base, textScalePercent, lineHeightPercent) {
        val fontSize = base.fontSize * (textScalePercent.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) / 100f)
        val lineHeight = fontSize * (lineHeightPercent.coerceIn(MIN_LINE_HEIGHT, MAX_LINE_HEIGHT) / 100f)
        base.copy(fontSize = fontSize, lineHeight = lineHeight)
    }
}

private const val MAX_ERROR_MESSAGE_LINES = 4
private const val MIN_TEXT_SCALE = 50
private const val MAX_TEXT_SCALE = 300
private const val MIN_LINE_HEIGHT = 100
private const val MAX_LINE_HEIGHT = 300
