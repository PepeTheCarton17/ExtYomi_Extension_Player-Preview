package eu.kanade.presentation.more.settings.screen.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.reader.settings.NovelFontManagerDialog
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.reader.viewer.text.NovelFontStore
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Locale
import java.util.MissingResourceException

object PlayerSettingsSubtitleScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = AYMR.strings.pref_player_subtitle

    @Composable
    override fun getPreferences(): List<Preference> {
        val subtitlePreferences = remember { Injekt.get<SubtitlePreferences>() }

        val langPref = subtitlePreferences.preferredSubLanguages()
        val whitelist = subtitlePreferences.subtitleWhitelist()
        val blacklist = subtitlePreferences.subtitleBlacklist()

        val context = LocalContext.current
        val fontStore = remember(context) { NovelFontStore(context.applicationContext) }
        var showFontManager by remember { mutableStateOf(false) }
        val currentSubtitleFont by subtitlePreferences.subtitleFont().collectAsState()
        val selectedFontId = remember(showFontManager, currentSubtitleFont) {
            if (!showFontManager) {
                ""
            } else {
                fontStore.allFonts()
                    .firstOrNull { fontStore.mpvFamilyName(it) == currentSubtitleFont }
                    ?.id
                    .orEmpty()
            }
        }

        if (showFontManager) {
            NovelFontManagerDialog(
                selectedFontId = selectedFontId,
                fontStore = fontStore,
                onSelect = { font ->
                    subtitlePreferences.subtitleFont().set(fontStore.mpvFamilyName(font))
                    showFontManager = false
                },
                onDismiss = { showFontManager = false },
                titleRes = AYMR.strings.pref_player_subtitle_fonts,
            )
        }

        return listOf(
            Preference.PreferenceItem.SwitchPreference(
                preference = subtitlePreferences.autoSubtitles(),
                title = stringResource(AYMR.strings.pref_player_auto_subtitles),
                subtitle = stringResource(AYMR.strings.pref_player_auto_subtitles_summary),
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(AYMR.strings.pref_player_subtitle_fonts),
                subtitle = currentSubtitleFont,
                onClick = { showFontManager = true },
            ),
            Preference.PreferenceItem.EditTextInfoPreference(
                preference = langPref,
                dialogSubtitle = stringResource(AYMR.strings.pref_player_subtitle_lang_info),
                title = stringResource(AYMR.strings.pref_player_subtitle_lang),
                validate = { pref ->
                    val langs = pref.split(",").filter(String::isNotEmpty).map(String::trim)
                    langs.forEach {
                        try {
                            val locale = Locale.forLanguageTag(it)
                            if (locale.isO3Language == locale.language &&
                                locale.language == locale.getDisplayName(Locale.ENGLISH)
                            ) {
                                throw MissingResourceException("", "", "")
                            }
                        } catch (_: MissingResourceException) {
                            return@EditTextInfoPreference false
                        }
                    }

                    true
                },
                errorMessage = { pref ->
                    val langs = pref.split(",").filter(String::isNotEmpty).map(String::trim)
                    langs.forEach {
                        try {
                            val locale = Locale.forLanguageTag(it)
                            if (locale.isO3Language == locale.language &&
                                locale.language == locale.getDisplayName(Locale.ENGLISH)
                            ) {
                                throw MissingResourceException("", "", "")
                            }
                        } catch (_: MissingResourceException) {
                            return@EditTextInfoPreference stringResource(
                                AYMR.strings.pref_player_subtitle_invalid_lang,
                                it,
                            )
                        }
                    }
                    ""
                },
            ),
            Preference.PreferenceItem.EditTextInfoPreference(
                preference = whitelist,
                dialogSubtitle = stringResource(AYMR.strings.pref_player_subtitle_whitelist_info),
                title = stringResource(AYMR.strings.pref_player_subtitle_whitelist),
            ),
            Preference.PreferenceItem.EditTextInfoPreference(
                preference = blacklist,
                dialogSubtitle = stringResource(AYMR.strings.pref_player_subtitle_blacklist_info),
                title = stringResource(AYMR.strings.pref_player_subtitle_blacklist),
            ),
        )
    }
}
