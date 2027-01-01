package eu.kanade.tachiyomi.ui.updates

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ViewHeadline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.UpdatesDesign
import eu.kanade.presentation.components.AppBar
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Toolbar button that switches the Updates tabs between the detailed cards and the compact rows. */
@Composable
fun updatesLayoutAction(): AppBar.Action {
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val preference = remember(uiPreferences) { uiPreferences.updatesDesign() }
    val design by preference.collectAsState()
    val target = when (design) {
        UpdatesDesign.DETAILED -> UpdatesDesign.COMPACT
        UpdatesDesign.COMPACT, UpdatesDesign.SYSTEM_DEFAULT -> UpdatesDesign.DETAILED
    }
    return when (target) {
        UpdatesDesign.DETAILED -> AppBar.Action(
            title = stringResource(TLMR.strings.updates_show_cards),
            icon = Icons.Outlined.GridView,
            onClick = { preference.set(UpdatesDesign.DETAILED) },
        )

        UpdatesDesign.COMPACT, UpdatesDesign.SYSTEM_DEFAULT -> AppBar.Action(
            title = stringResource(TLMR.strings.updates_show_compact),
            icon = Icons.Outlined.ViewHeadline,
            onClick = { preference.set(UpdatesDesign.COMPACT) },
        )
    }
}
