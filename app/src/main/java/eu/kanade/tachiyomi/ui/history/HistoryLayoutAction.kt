// Ported from Animetail (Apache-2.0).
package eu.kanade.tachiyomi.ui.history

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewHeadline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.HistoryDesign
import eu.kanade.presentation.components.AppBar
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Toolbar button that switches between the detailed and the compact history, for anime and manga alike. */
@Composable
fun historyLayoutAction(): AppBar.Action {
    val preference = remember { Injekt.get<UiPreferences>() }.historyDesign()
    val design by preference.collectAsState()
    val target = when (design) {
        HistoryDesign.DETAILED -> HistoryDesign.COMPACT
        HistoryDesign.COMPACT, HistoryDesign.SYSTEM_DEFAULT -> HistoryDesign.DETAILED
    }
    return when (target) {
        HistoryDesign.DETAILED -> AppBar.Action(
            title = stringResource(MR.strings.history_layout_detailed),
            icon = Icons.Outlined.ViewAgenda,
            onClick = { preference.set(HistoryDesign.DETAILED) },
        )

        HistoryDesign.COMPACT, HistoryDesign.SYSTEM_DEFAULT -> AppBar.Action(
            title = stringResource(MR.strings.history_layout_compact),
            icon = Icons.Outlined.ViewHeadline,
            onClick = { preference.set(HistoryDesign.COMPACT) },
        )
    }
}
