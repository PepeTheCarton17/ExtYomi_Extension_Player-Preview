package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.domain.entries.manga.model.readerOrientation
import eu.kanade.domain.entries.manga.model.readingMode
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.text.NovelFontStore
import eu.kanade.tachiyomi.ui.reader.viewer.text.TextViewer
import eu.kanade.tachiyomi.ui.reader.viewer.text.novelThemeColors
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import eu.kanade.tachiyomi.util.system.isNightMode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.IconItem
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import java.text.NumberFormat

@Composable
internal fun ColumnScope.ReadingModePage(screenModel: ReaderSettingsScreenModel) {
    val viewer by screenModel.viewerFlow.collectAsState()
    // Novels use a dedicated text viewer; the image reading-mode/orientation options don't apply.
    if (viewer is TextViewer) {
        TextViewerSettings(screenModel)
        return
    }

    HeadingItem(MR.strings.pref_category_for_this_series)
    val manga by screenModel.mangaFlow.collectAsState()

    val readingMode = remember(manga) {
        ReadingMode.fromPreference(
            manga?.readingMode?.toInt(),
        )
    }
    SettingsChipRow(MR.strings.pref_category_reading_mode) {
        ReadingMode.entries.map {
            FilterChip(
                selected = it == readingMode,
                onClick = { screenModel.onChangeReadingMode(it) },
                label = { Text(stringResource(it.stringRes)) },
            )
        }
    }

    val orientation = remember(manga) {
        ReaderOrientation.fromPreference(
            manga?.readerOrientation?.toInt(),
        )
    }
    SettingsChipRow(MR.strings.rotation_type) {
        ReaderOrientation.entries.map {
            FilterChip(
                selected = it == orientation,
                onClick = { screenModel.onChangeOrientation(it) },
                label = { Text(stringResource(it.stringRes)) },
            )
        }
    }

    if (viewer is WebtoonViewer) {
        WebtoonViewerSettings(screenModel)
    } else {
        PagerViewerSettings(screenModel)
    }
}

@Composable
private fun ColumnScope.TextViewerSettings(screenModel: ReaderSettingsScreenModel) {
    val numberFormat = remember { NumberFormat.getPercentInstance() }
    val context = LocalContext.current
    val fontStore = remember(context) { NovelFontStore(context.applicationContext) }

    val fontId by screenModel.preferences.novelFontId().collectAsState()
    val legacyFontFamily by screenModel.preferences.novelFontFamily().collectAsState()
    val backgroundPreference by screenModel.preferences.novelBackgroundColor().collectAsState()
    val textPreference by screenModel.preferences.novelTextColor().collectAsState()
    val historyPreference by screenModel.preferences.novelColorHistory().collectAsState()
    val pinnedPreference by screenModel.preferences.novelPinnedColors().collectAsState()
    val readerTheme by screenModel.preferences.readerTheme().collectAsState()

    var showFontManager by remember { mutableStateOf(false) }
    var colorTarget by remember { mutableStateOf<NovelColorTarget?>(null) }

    HeadingItem(AYMR.strings.novel_viewer)

    val textScale by screenModel.preferences.novelTextScale().collectAsState()
    SliderItem(
        value = textScale,
        valueRange = 50..300,
        label = stringResource(AYMR.strings.pref_novel_text_size),
        valueText = numberFormat.format(textScale / 100f),
        onChange = { screenModel.preferences.novelTextScale().set(it) },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    // A single row: the current font (with its own typeface) opens the font manager.
    val currentFont = remember(fontId, legacyFontFamily) {
        fontStore.resolve(fontId) ?: when (legacyFontFamily) {
            1 -> NovelFontStore.SANS
            2 -> NovelFontStore.MONO
            else -> NovelFontStore.SERIF
        }
    }
    HeadingItem(AYMR.strings.novel_fonts)
    IconItem(
        label = currentFont.displayName(),
        icon = Icons.Outlined.FontDownload,
        onClick = { showFontManager = true },
    )

    val lineHeight by screenModel.preferences.novelLineHeight().collectAsState()
    SliderItem(
        value = lineHeight,
        valueRange = 100..250,
        label = stringResource(AYMR.strings.pref_novel_line_height),
        valueText = numberFormat.format(lineHeight / 100f),
        onChange = { screenModel.preferences.novelLineHeight().set(it) },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    val margin by screenModel.preferences.novelMargin().collectAsState()
    SliderItem(
        value = margin,
        valueRange = 0..64,
        label = stringResource(AYMR.strings.pref_novel_margin),
        valueText = "$margin",
        onChange = { screenModel.preferences.novelMargin().set(it) },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    CheckboxItem(
        label = stringResource(AYMR.strings.pref_novel_justify),
        pref = screenModel.preferences.novelJustify(),
    )

    // Colors: the resolved values (theme color when the reader hasn't picked one) drive the swatches.
    // The night mode is read once; the "automatic" theme colors only change with the configuration.
    val isNightMode = context.isNightMode()
    val (themeBackground, themeText) = novelThemeColors(readerTheme, isNightMode)
    val resolvedBackground = if (backgroundPreference != 0L) backgroundPreference.toInt() else themeBackground
    val resolvedText = if (textPreference != 0L) textPreference.toInt() else themeText
    val history = remember(historyPreference) { NovelColorPalette.parse(historyPreference) }
    val pinned = remember(pinnedPreference) { NovelColorPalette.parse(pinnedPreference) }

    HeadingItem(AYMR.strings.novel_colors)
    ColorSettingRow(
        label = stringResource(AYMR.strings.novel_color_background),
        color = resolvedBackground,
        onClick = { colorTarget = NovelColorTarget.Background },
    )
    ColorSettingRow(
        label = stringResource(AYMR.strings.novel_color_text),
        color = resolvedText,
        onClick = { colorTarget = NovelColorTarget.Text },
    )
    Column(modifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal)) {
        Text(
            text = stringResource(AYMR.strings.novel_color_saved_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = {
                screenModel.preferences.novelBackgroundColor().set(0L)
                screenModel.preferences.novelTextColor().set(0L)
            },
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(text = stringResource(AYMR.strings.novel_color_reset))
        }
    }

    // Auto-scroll speed (shared with the webtoon reader; drives the reader's auto-scroll button).
    val autoScrollSpeed by screenModel.preferences.webtoonAutoScrollSpeed().collectAsState()
    SliderItem(
        value = autoScrollSpeed,
        valueRange = 1..10,
        label = stringResource(AYMR.strings.pref_auto_scroll_speed),
        valueText = "$autoScrollSpeed",
        onChange = { screenModel.preferences.webtoonAutoScrollSpeed().set(it) },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    if (showFontManager) {
        NovelFontManagerDialog(
            selectedFontId = fontId,
            fontStore = fontStore,
            onSelect = { font -> screenModel.preferences.novelFontId().set(font.id) },
            onDismiss = { showFontManager = false },
        )
    }

    colorTarget?.let { target ->
        val themeColors = listOf(0, 1, 2, 4)
            .map { theme ->
                val (themeBackgroundColor, themeTextColor) = novelThemeColors(theme, isNightMode)
                if (target == NovelColorTarget.Background) themeBackgroundColor else themeTextColor
            }
            .distinct()
        NovelColorPickerDialog(
            target = target,
            currentBackground = resolvedBackground,
            currentText = resolvedText,
            historyColors = history,
            pinnedColors = pinned,
            themeColors = themeColors,
            onTogglePin = { color ->
                val updated = NovelColorPalette.togglePin(pinned, color)
                screenModel.preferences.novelPinnedColors().set(NovelColorPalette.encode(updated))
            },
            onConfirm = { color ->
                val targetPreference = when (target) {
                    NovelColorTarget.Background -> screenModel.preferences.novelBackgroundColor()
                    NovelColorTarget.Text -> screenModel.preferences.novelTextColor()
                }
                targetPreference.set(NovelColorPalette.toPreference(color))
                screenModel.preferences.novelColorHistory().set(
                    NovelColorPalette.encode(NovelColorPalette.withHistory(history, pinned, color)),
                )
                colorTarget = null
            },
            onDismiss = { colorTarget = null },
        )
    }
}

@Composable
private fun ColorSettingRow(
    label: String,
    color: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = SettingsItemsPaddings.Vertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Box(
            modifier = Modifier
                .size(MaterialTheme.padding.large)
                .clip(CircleShape)
                .background(Color(color))
                .border(width = 1.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = CircleShape),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.PagerViewerSettings(screenModel: ReaderSettingsScreenModel) {
    HeadingItem(MR.strings.pager_viewer)

    val navigationModePager by screenModel.preferences.navigationModePager().collectAsState()
    val pagerNavInverted by screenModel.preferences.pagerNavInverted().collectAsState()
    TapZonesItems(
        selected = navigationModePager,
        onSelect = screenModel.preferences.navigationModePager()::set,
        invertMode = pagerNavInverted,
        onSelectInvertMode = screenModel.preferences.pagerNavInverted()::set,
    )

    val imageScaleType by screenModel.preferences.imageScaleType().collectAsState()
    SettingsChipRow(MR.strings.pref_image_scale_type) {
        ReaderPreferences.ImageScaleType.mapIndexed { index, it ->
            FilterChip(
                selected = imageScaleType == index + 1,
                onClick = { screenModel.preferences.imageScaleType().set(index + 1) },
                label = { Text(stringResource(it)) },
            )
        }
    }

    val zoomStart by screenModel.preferences.zoomStart().collectAsState()
    SettingsChipRow(MR.strings.pref_zoom_start) {
        ReaderPreferences.ZoomStart.mapIndexed { index, it ->
            FilterChip(
                selected = zoomStart == index + 1,
                onClick = { screenModel.preferences.zoomStart().set(index + 1) },
                label = { Text(stringResource(it)) },
            )
        }
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_crop_borders),
        pref = screenModel.preferences.cropBorders(),
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_landscape_zoom),
        pref = screenModel.preferences.landscapeZoom(),
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_navigate_pan),
        pref = screenModel.preferences.navigateToPan(),
    )

    val dualPageSplitPaged by screenModel.preferences.dualPageSplitPaged().collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_dual_page_split),
        pref = screenModel.preferences.dualPageInvertPaged(),
    )

    if (dualPageSplitPaged) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_dual_page_invert),
            pref = screenModel.preferences.dualPageRotateToFitInvert(),
        )
    }

    val dualPageRotateToFit by screenModel.preferences.dualPageRotateToFit().collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_page_rotate),
        pref = screenModel.preferences.dualPageRotateToFit(),
    )

    if (dualPageRotateToFit) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_page_rotate_invert),
            pref = screenModel.preferences.dualPageRotateToFitInvert(),
        )
    }
}

@Composable
private fun ColumnScope.WebtoonViewerSettings(screenModel: ReaderSettingsScreenModel) {
    val numberFormat = remember { NumberFormat.getPercentInstance() }

    HeadingItem(MR.strings.webtoon_viewer)

    val navigationModeWebtoon by screenModel.preferences.navigationModeWebtoon().collectAsState()
    val webtoonNavInverted by screenModel.preferences.webtoonNavInverted().collectAsState()
    TapZonesItems(
        selected = navigationModeWebtoon,
        onSelect = screenModel.preferences.navigationModeWebtoon()::set,
        invertMode = webtoonNavInverted,
        onSelectInvertMode = screenModel.preferences.webtoonNavInverted()::set,
    )

    val webtoonSidePadding by screenModel.preferences.webtoonSidePadding().collectAsState()
    SliderItem(
        value = webtoonSidePadding,
        valueRange = ReaderPreferences.let { it.WEBTOON_PADDING_MIN..it.WEBTOON_PADDING_MAX },
        label = stringResource(MR.strings.pref_webtoon_side_padding),
        valueText = numberFormat.format(webtoonSidePadding / 100f),
        onChange = {
            screenModel.preferences.webtoonSidePadding().set(it)
        },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    val autoScrollSpeed by screenModel.preferences.webtoonAutoScrollSpeed().collectAsState()
    SliderItem(
        value = autoScrollSpeed,
        valueRange = 1..10,
        label = stringResource(AYMR.strings.pref_auto_scroll_speed),
        valueText = "$autoScrollSpeed",
        onChange = {
            screenModel.preferences.webtoonAutoScrollSpeed().set(it)
        },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_crop_borders),
        pref = screenModel.preferences.cropBordersWebtoon(),
    )

    val dualPageSplitWebtoon by screenModel.preferences.dualPageSplitWebtoon().collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_dual_page_split),
        pref = screenModel.preferences.dualPageSplitWebtoon(),
    )

    if (dualPageSplitWebtoon) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_dual_page_invert),
            pref = screenModel.preferences.dualPageInvertWebtoon(),
        )
    }

    val dualPageRotateToFitWebtoon by screenModel.preferences.dualPageRotateToFitWebtoon().collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_page_rotate),
        pref = screenModel.preferences.dualPageRotateToFitWebtoon(),
    )

    if (dualPageRotateToFitWebtoon) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_page_rotate_invert),
            pref = screenModel.preferences.dualPageRotateToFitInvertWebtoon(),
        )
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_double_tap_zoom),
        pref = screenModel.preferences.webtoonDoubleTapZoomEnabled(),
    )
    CheckboxItem(
        label = stringResource(MR.strings.pref_webtoon_disable_zoom_out),
        pref = screenModel.preferences.webtoonDisableZoomOut(),
    )
}

@Composable
private fun ColumnScope.TapZonesItems(
    selected: Int,
    onSelect: (Int) -> Unit,
    invertMode: ReaderPreferences.TappingInvertMode,
    onSelectInvertMode: (ReaderPreferences.TappingInvertMode) -> Unit,
) {
    SettingsChipRow(MR.strings.pref_viewer_nav) {
        ReaderPreferences.TapZones.mapIndexed { index, it ->
            FilterChip(
                selected = selected == index,
                onClick = { onSelect(index) },
                label = { Text(stringResource(it)) },
            )
        }
    }

    if (selected != 5) {
        SettingsChipRow(MR.strings.pref_read_with_tapping_inverted) {
            ReaderPreferences.TappingInvertMode.entries.map {
                FilterChip(
                    selected = it == invertMode,
                    onClick = { onSelectInvertMode(it) },
                    label = { Text(stringResource(it.titleRes)) },
                )
            }
        }
    }
}
