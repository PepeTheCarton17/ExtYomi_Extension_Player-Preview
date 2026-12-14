package eu.kanade.presentation.more.settings.screen.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.ui.main.MainNavigation
import eu.kanade.tachiyomi.ui.player.external.ExternalResolverClient
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import kotlinx.coroutines.launch
import mihon.domain.extensionrepo.anime.interactor.CreateAnimeExtensionRepo
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object PlayerSettingsAdvancedScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = AYMR.strings.pref_player_advanced

    @Composable
    override fun getPreferences(): List<Preference> {
        val advancedPlayerPreferences = remember { Injekt.get<AdvancedPlayerPreferences>() }
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val createAnimeExtensionRepo = remember { Injekt.get<CreateAnimeExtensionRepo>() }

        val enableUserFiles = advancedPlayerPreferences.mpvUserFiles()
        val mpvConf = advancedPlayerPreferences.mpvConf()
        val mpvInput = advancedPlayerPreferences.mpvInput()
        val resolverVersion = remember(context) { ExternalResolverClient.installedVersion(context) }
        val resolverSubtitle = if (resolverVersion != null) {
            stringResource(AYMR.strings.pref_external_resolver_installed, resolverVersion)
        } else {
            stringResource(AYMR.strings.pref_external_resolver_missing)
        }

        return listOf(
            Preference.PreferenceItem.SwitchPreference(
                preference = enableUserFiles,
                title = stringResource(AYMR.strings.pref_mpv_user_files),
                subtitle = stringResource(AYMR.strings.pref_mpv_user_files_summary),
            ),
            Preference.PreferenceItem.MPVConfPreference(
                preference = mpvConf,
                scope = scope,
                context = context,
                fileName = "mpv.conf",
                title = stringResource(AYMR.strings.pref_mpv_conf),
            ),
            Preference.PreferenceItem.MPVConfPreference(
                preference = mpvInput,
                scope = scope,
                context = context,
                fileName = "input.conf",
                title = stringResource(AYMR.strings.pref_mpv_input),
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(AYMR.strings.pref_external_resolver),
                subtitle = resolverSubtitle,
                onClick = {
                    if (resolverVersion != null) {
                        if (!ExternalResolverClient.openModule(context)) {
                            MainNavigation.openAnimeExtensions.trySend(Unit)
                            navigator.popUntilRoot()
                        }
                    } else {
                        scope.launch {
                            runCatching {
                                createAnimeExtensionRepo.await(ExternalResolverClient.REPO_URL)
                            }
                            MainNavigation.openAnimeExtensions.trySend(Unit)
                            navigator.popUntilRoot()
                        }
                    }
                },
            ),
        )
    }
}
