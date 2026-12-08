package eu.kanade.presentation.reader.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import eu.kanade.tachiyomi.ui.reader.viewer.text.GoogleFont
import eu.kanade.tachiyomi.ui.reader.viewer.text.NovelFont
import eu.kanade.tachiyomi.ui.reader.viewer.text.NovelFontStore
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.IconItem
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The font manager: built-in families, fonts the reader imported or downloaded (with a delete
 * action), the SAF import and a Google Fonts browser. Picking a family reports it through
 * [onSelect]; the caller stores it in `ReaderPreferences.novelFontId`.
 */
@Composable
internal fun NovelFontManagerDialog(
    selectedFontId: String,
    fontStore: NovelFontStore,
    onSelect: (NovelFont) -> Unit,
    onDismiss: () -> Unit,
) {
    var showGoogleFonts by remember { mutableStateOf(false) }
    var installed by remember { mutableStateOf(fontStore.installedFonts()) }
    var pendingDelete by remember { mutableStateOf<NovelFont?>(null) }
    var importFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        installed = fontStore.installedFonts()
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val font = fontStore.importFromUri(uri)
            importFailed = font == null
            if (font != null) {
                refresh()
                onSelect(font)
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        BoxWithConstraints {
            // Leave the dialog room for its header and the system bars on short screens.
            val contentHeight = maxHeight * 0.55f
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(modifier = Modifier.padding(vertical = MaterialTheme.padding.small)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MaterialTheme.padding.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showGoogleFonts) {
                            IconButton(onClick = { showGoogleFonts = false }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = stringResource(MR.strings.action_close),
                                )
                            }
                        }
                        Text(
                            text = stringResource(
                                if (showGoogleFonts) AYMR.strings.novel_font_google else AYMR.strings.novel_fonts,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = MaterialTheme.padding.small),
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(MR.strings.action_close),
                            )
                        }
                    }

                    if (showGoogleFonts) {
                        GoogleFontsContent(
                            fontStore = fontStore,
                            installedFonts = installed,
                            onSelect = onSelect,
                            onInstalled = ::refresh,
                            modifier = Modifier.height(contentHeight),
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = contentHeight)) {
                            item { HeadingItem(AYMR.strings.novel_font_builtin) }
                            items(fontStore.builtInFonts(), key = { it.id }) { font ->
                                FontRow(
                                    font = font,
                                    selected = font.id == selectedFontId,
                                    fontStore = fontStore,
                                    onSelect = { onSelect(font) },
                                )
                            }

                            if (installed.isNotEmpty()) {
                                item {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(
                                            horizontal = SettingsItemsPaddings.Horizontal,
                                            vertical = MaterialTheme.padding.extraSmall,
                                        ),
                                    )
                                }
                                items(installed, key = { it.id }) { font ->
                                    FontRow(
                                        font = font,
                                        selected = font.id == selectedFontId,
                                        fontStore = fontStore,
                                        onSelect = { onSelect(font) },
                                        onDelete = { pendingDelete = font },
                                    )
                                }
                            }

                            item {
                                HorizontalDivider(
                                    modifier = Modifier.padding(
                                        horizontal = SettingsItemsPaddings.Horizontal,
                                        vertical = MaterialTheme.padding.extraSmall,
                                    ),
                                )
                            }
                            item {
                                IconItem(
                                    label = stringResource(AYMR.strings.novel_font_import),
                                    icon = Icons.Outlined.FileUpload,
                                    onClick = { importLauncher.launch(FONT_MIME_TYPES) },
                                )
                            }
                            item {
                                IconItem(
                                    label = stringResource(AYMR.strings.novel_font_google),
                                    icon = Icons.Outlined.Download,
                                    onClick = { showGoogleFonts = true },
                                )
                            }
                            if (importFailed) {
                                item {
                                    Text(
                                        text = stringResource(AYMR.strings.novel_font_failed),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(
                                            horizontal = SettingsItemsPaddings.Horizontal,
                                            vertical = MaterialTheme.padding.extraSmall,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { font ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(text = stringResource(AYMR.strings.novel_font_delete_title)) },
            text = { Text(text = stringResource(AYMR.strings.novel_font_delete_message, font.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        fontStore.delete(font)
                        refresh()
                        pendingDelete = null
                        // The deleted font can no longer be resolved, so fall back to the built-in one.
                        if (font.id == selectedFontId) onSelect(NovelFontStore.SERIF)
                    },
                ) {
                    Text(text = stringResource(MR.strings.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun FontRow(
    font: NovelFont,
    selected: Boolean,
    fontStore: NovelFontStore,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    // Show the name in its own typeface so a font can be judged before applying it. Loading the
    // typeface once per row is cheap and only happens for installed fonts.
    val family = remember(font.id) {
        when (font.id) {
            "serif" -> FontFamily.Serif
            "sans" -> FontFamily.SansSerif
            "mono" -> FontFamily.Monospace
            else -> fontStore.typeface(font)?.let { FontFamily(it) } ?: FontFamily.Default
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = MaterialTheme.padding.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        // The whole row is clickable, so the radio is only the selection indicator.
        RadioButton(selected = selected, onClick = null)
        Text(
            text = font.displayName(),
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = family,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onDelete != null) {
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(AYMR.strings.novel_font_delete),
                )
            }
        }
    }
}

@Composable
private fun GoogleFontsContent(
    fontStore: NovelFontStore,
    installedFonts: List<NovelFont>,
    onSelect: (NovelFont) -> Unit,
    onInstalled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    var fonts by remember { mutableStateOf(emptyList<GoogleFont>()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var downloadingFamily by remember { mutableStateOf<String?>(null) }
    var downloadFailed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reloadKey) {
        loading = true
        failed = false
        val loaded = fontStore.googleFonts(refresh = reloadKey > 0)
        fonts = loaded
        failed = loaded.isEmpty()
        loading = false
    }

    val installedByName = remember(installedFonts) { installedFonts.associateBy { it.name } }
    val filtered = remember(fonts, query) {
        val term = query.trim()
        if (term.isEmpty()) fonts else fonts.filter { it.family.contains(term, ignoreCase = true) }
    }

    fun download(font: GoogleFont) {
        if (downloadingFamily != null) return
        downloadingFamily = font.family
        downloadFailed = false
        scope.launch {
            val downloaded = fontStore.downloadGoogleFont(font)
            downloadingFamily = null
            if (downloaded != null) {
                onInstalled()
                onSelect(downloaded)
            } else {
                downloadFailed = true
            }
        }
    }

    Column(modifier = modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text(text = stringResource(AYMR.strings.novel_font_google_search)) },
            leadingIcon = {
                Icon(imageVector = Icons.Outlined.Search, contentDescription = null)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SettingsItemsPaddings.Horizontal),
        )

        when {
            loading -> Row(
                modifier = Modifier.padding(
                    horizontal = SettingsItemsPaddings.Horizontal,
                    vertical = MaterialTheme.padding.medium,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(MaterialTheme.padding.large))
                Text(
                    text = stringResource(AYMR.strings.novel_font_google_loading),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            failed -> Row(
                modifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(AYMR.strings.novel_font_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { reloadKey++ }) {
                    Text(text = stringResource(MR.strings.action_reset))
                }
            }

            else -> LazyColumn(modifier = Modifier.weight(1f)) {
                items(filtered, key = { it.family }) { font ->
                    GoogleFontRow(
                        font = font,
                        installed = installedByName[font.family],
                        downloading = downloadingFamily == font.family,
                        onClick = {
                            val alreadyInstalled = installedByName[font.family]
                            if (alreadyInstalled != null) onSelect(alreadyInstalled) else download(font)
                        },
                    )
                }
            }
        }

        if (downloadFailed) {
            Text(
                text = stringResource(AYMR.strings.novel_font_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(
                    horizontal = SettingsItemsPaddings.Horizontal,
                    vertical = MaterialTheme.padding.extraSmall,
                ),
            )
        } else if (downloadingFamily != null) {
            Text(
                text = stringResource(AYMR.strings.novel_font_downloading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = SettingsItemsPaddings.Horizontal,
                    vertical = MaterialTheme.padding.extraSmall,
                ),
            )
        }
    }
}

@Composable
private fun GoogleFontRow(
    font: GoogleFont,
    installed: NovelFont?,
    downloading: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = MaterialTheme.padding.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(
            text = font.family,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        when {
            downloading -> CircularProgressIndicator(modifier = Modifier.size(MaterialTheme.padding.large))
            installed != null -> Icon(imageVector = Icons.Outlined.Check, contentDescription = null)
            else -> Icon(imageVector = Icons.Outlined.Download, contentDescription = null)
        }
    }
}

@Composable
internal fun NovelFont.displayName(): String = when (id) {
    "serif" -> stringResource(AYMR.strings.pref_novel_font_serif)
    "sans" -> stringResource(AYMR.strings.pref_novel_font_sans)
    "mono" -> stringResource(AYMR.strings.pref_novel_font_mono)
    else -> name
}

// Some document providers report .ttf/.otf files as generic binaries, so they are accepted too.
private val FONT_MIME_TYPES = arrayOf(
    "font/*",
    "application/x-font-ttf",
    "application/x-font-opentype",
    "application/octet-stream",
)
