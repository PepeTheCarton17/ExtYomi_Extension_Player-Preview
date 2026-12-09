package eu.kanade.presentation.reader.settings

import android.view.WindowManager
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.tts.NovelTtsRuntime
import eu.kanade.tachiyomi.ui.reader.viewer.text.TextViewer
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import androidx.compose.runtime.collectAsState as collectFlowAsState

@Composable
fun ReaderSettingsDialog(
    onDismissRequest: () -> Unit,
    onShowMenus: () -> Unit,
    onHideMenus: () -> Unit,
    screenModel: ReaderSettingsScreenModel,
    onTtsReadFromViewport: () -> Unit = {},
    onTtsStop: () -> Unit = {},
) {
    val context = LocalContext.current
    val ttsInstalled by screenModel.preferences.novelTtsModuleInstalled().collectAsState()
    val viewer by screenModel.viewerFlow.collectFlowAsState()
    val showTtsTab = ttsInstalled && viewer is TextViewer

    val baseTabTitles = persistentListOf(
        stringResource(MR.strings.pref_category_reading_mode),
        stringResource(MR.strings.pref_category_general),
        stringResource(MR.strings.custom_filter),
    )
    val tabTitles = if (showTtsTab) {
        baseTabTitles.add(stringResource(AYMR.strings.novel_tts_title))
    } else {
        baseTabTitles
    }
    val pagerState = rememberPagerState { tabTitles.size }

    BoxWithConstraints {
        // Every tab gets the same fixed content height so the bottom sheet opens to a consistent
        // size and doesn't resize when swiping between tabs (which looked broken). Options that
        // don't fit are reached by scrolling inside the page.
        val pageHeight = maxHeight * 0.4f

        TabbedDialog(
            onDismissRequest = {
                onDismissRequest()
                onShowMenus()
            },
            tabTitles = tabTitles,
            pagerState = pagerState,
        ) { page ->
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window

            LaunchedEffect(pagerState.currentPage) {
                if (pagerState.currentPage == 2) {
                    // Color filter page: remove the sheet's dim so the page shows exactly how the
                    // filter looks. Clearing FLAG_DIM_BEHIND (not just setDimAmount(0f)) is what
                    // actually drops the dim layer — on some ROMs the amount change isn't repainted.
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    onHideMenus()
                } else {
                    window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    window?.setDimAmount(0.5f)
                    onShowMenus()
                }
            }

            Column(
                modifier = Modifier
                    .height(pageHeight)
                    .padding(vertical = TabbedDialogPaddings.Vertical)
                    .verticalScroll(rememberScrollState()),
            ) {
                when (page) {
                    0 -> ReadingModePage(screenModel)
                    1 -> GeneralPage(screenModel)
                    2 -> ColorFilterPage(screenModel)
                    else -> if (showTtsTab) {
                        TtsSettingsPage(
                            screenModel = screenModel,
                            onReadFromViewport = onTtsReadFromViewport,
                            onStop = onTtsStop,
                            onUninstallRequested = {
                                onTtsStop()
                                NovelTtsRuntime.setInstalled(screenModel.preferences, false)
                                context.toast(AYMR.strings.novel_tts_removed_toast)
                                // Removing the tab while it is selected would leave the pager on
                                // an index that no longer exists, so close the sheet.
                                onDismissRequest()
                                onShowMenus()
                            },
                        )
                    }
                }
            }
        }
    }
}
