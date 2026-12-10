package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.translation.NovelTranslationLanguage
import eu.kanade.tachiyomi.ui.reader.translation.NovelTranslationRuntime
import eu.kanade.tachiyomi.ui.reader.viewer.text.TextViewer
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import androidx.compose.runtime.collectAsState as collectFlowAsState

private val themes = listOf(
    MR.strings.black_background to 1,
    MR.strings.gray_background to 2,
    MR.strings.white_background to 0,
    MR.strings.automatic_background to 3,
    AYMR.strings.reader_theme_beige to 4,
)

private val flashColors = listOf(
    MR.strings.pref_flash_style_black to ReaderPreferences.FlashColor.BLACK,
    MR.strings.pref_flash_style_white to ReaderPreferences.FlashColor.WHITE,
    MR.strings.pref_flash_style_white_black to ReaderPreferences.FlashColor.WHITE_BLACK,
)

@Composable
internal fun ColumnScope.GeneralPage(screenModel: ReaderSettingsScreenModel) {
    val readerTheme by screenModel.preferences.readerTheme().collectAsState()

    val flashPageState by screenModel.preferences.flashOnPageChange().collectAsState()

    val flashMillisPref = screenModel.preferences.flashDurationMillis()
    val flashMillis by flashMillisPref.collectAsState()

    val flashIntervalPref = screenModel.preferences.flashPageInterval()
    val flashInterval by flashIntervalPref.collectAsState()

    val flashColorPref = screenModel.preferences.flashColor()
    val flashColor by flashColorPref.collectAsState()

    SettingsChipRow(MR.strings.pref_reader_theme) {
        themes.map { (labelRes, value) ->
            FilterChip(
                selected = readerTheme == value,
                onClick = { screenModel.preferences.readerTheme().set(value) },
                label = { Text(stringResource(labelRes)) },
            )
        }
    }

    // Novel-only custom background/text colors live next to the reader theme, as requested.
    val viewer by screenModel.viewerFlow.collectFlowAsState()
    if (viewer is TextViewer) {
        NovelColorsSection(screenModel)

        // Per-series translation: enabling it here only affects the novel currently open.
        val manga by screenModel.mangaFlow.collectFlowAsState()
        val seriesKey = manga?.let { it.id?.toString() ?: it.url?.takeIf(String::isNotBlank) }
        if (!seriesKey.isNullOrBlank()) {
            HeadingItem(AYMR.strings.novel_translate)
            val globalAuto by screenModel.preferences.novelAutoTranslate().collectAsState()
            var seriesAuto by remember(seriesKey) {
                mutableStateOf(screenModel.preferences.isAutoTranslateEnabled(seriesKey))
            }
            CheckboxItem(
                label = stringResource(AYMR.strings.pref_novel_auto_translate),
                checked = globalAuto,
                onClick = {
                    screenModel.preferences.novelAutoTranslate().set(!globalAuto)
                    seriesAuto = screenModel.preferences.isAutoTranslateEnabled(seriesKey)
                    NovelTranslationRuntime.updateEnabled(
                        screenModel.preferences.isAutoTranslateEnabled(seriesKey),
                    )
                    (viewer as? TextViewer)?.reloadTranslation()
                },
            )
            CheckboxItem(
                label = stringResource(AYMR.strings.pref_novel_auto_translate_series),
                checked = seriesAuto,
                onClick = {
                    val enabled = !seriesAuto
                    seriesAuto = enabled
                    screenModel.preferences.novelAutoTranslateSeries().getAndSet { series ->
                        if (enabled) series + seriesKey else series - seriesKey
                    }
                    screenModel.preferences.novelAutoTranslateDisabledSeries().getAndSet { series ->
                        if (enabled) series - seriesKey else series + seriesKey
                    }
                    NovelTranslationRuntime.updateEnabled(
                        screenModel.preferences.isAutoTranslateEnabled(seriesKey),
                    )
                    (viewer as? TextViewer)?.reloadTranslation()
                },
            )
            val seriesLanguage by screenModel.preferences.novelTranslationLanguageForKey(seriesKey)
                .collectAsState()
            SettingsChipRow(AYMR.strings.pref_novel_translation_language) {
                FilterChip(
                    selected = seriesLanguage.isBlank(),
                    onClick = {
                        screenModel.preferences.novelTranslationLanguageForKey(seriesKey).set("")
                        NovelTranslationRuntime.updateLanguage(NovelTranslationLanguage.default())
                        if (screenModel.preferences.isAutoTranslateEnabled(seriesKey)) {
                            (viewer as? TextViewer)?.reloadTranslation()
                        }
                    },
                    label = { Text(stringResource(MR.strings.automatic_background)) },
                )
                NovelTranslationLanguage.entries.forEach { language ->
                    FilterChip(
                        selected = seriesLanguage == language.code,
                        onClick = {
                            screenModel.preferences.novelTranslationLanguageForKey(seriesKey)
                                .set(language.code)
                            NovelTranslationRuntime.updateLanguage(language)
                            if (screenModel.preferences.isAutoTranslateEnabled(seriesKey)) {
                                (viewer as? TextViewer)?.reloadTranslation()
                            }
                        },
                        label = { Text(language.label) },
                    )
                }
            }
        }
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_show_page_number),
        pref = screenModel.preferences.showPageNumber(),
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_fullscreen),
        pref = screenModel.preferences.fullscreen(),
    )

    if (screenModel.hasDisplayCutout && screenModel.preferences.fullscreen().get()) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_cutout_short),
            pref = screenModel.preferences.cutoutShort(),
        )
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_keep_screen_on),
        pref = screenModel.preferences.keepScreenOn(),
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_read_with_long_tap),
        pref = screenModel.preferences.readWithLongTap(),
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_always_show_chapter_transition),
        pref = screenModel.preferences.alwaysShowChapterTransition(),
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_page_transitions),
        pref = screenModel.preferences.pageTransitions(),
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_flash_page),
        pref = screenModel.preferences.flashOnPageChange(),
    )
    if (flashPageState) {
        SliderItem(
            value = flashMillis / ReaderPreferences.MILLI_CONVERSION,
            valueRange = 1..15,
            label = stringResource(MR.strings.pref_flash_duration),
            valueText = stringResource(MR.strings.pref_flash_duration_summary, flashMillis),
            onChange = { flashMillisPref.set(it * ReaderPreferences.MILLI_CONVERSION) },
            pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        SliderItem(
            value = flashInterval,
            valueRange = 1..10,
            label = stringResource(MR.strings.pref_flash_page_interval),
            valueText = pluralStringResource(MR.plurals.pref_pages, flashInterval, flashInterval),
            onChange = {
                flashIntervalPref.set(it)
            },
            pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        SettingsChipRow(MR.strings.pref_flash_with) {
            flashColors.map { (labelRes, value) ->
                FilterChip(
                    selected = flashColor == value,
                    onClick = { flashColorPref.set(value) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }
}
