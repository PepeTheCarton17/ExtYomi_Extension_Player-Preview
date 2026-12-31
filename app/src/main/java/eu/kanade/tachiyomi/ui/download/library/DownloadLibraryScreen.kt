package eu.kanade.tachiyomi.ui.download.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.download.library.DownloadLibraryScreenContent
import eu.kanade.presentation.download.library.components.DownloadsCastMiniPlayer
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.download.DownloadsTab
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastDialogs
import eu.kanade.tachiyomi.ui.entries.anime.cast.rememberAnimeCastController

class DownloadLibraryScreen(
    private val initialKind: DownloadMediaKind = DownloadMediaKind.ANIME,
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val screenModel = rememberScreenModel { DownloadLibraryScreenModel() }
        val state by screenModel.state.collectAsState()
        val refreshing by screenModel.refreshing.collectAsState()
        val queueCount by screenModel.queueCount.collectAsState()
        var kind by rememberSaveable { mutableStateOf(initialKind) }
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val cast = if (kind == DownloadMediaKind.ANIME) rememberAnimeCastController() else null
        val castActions = cast?.let { controller ->
            remember(controller, context, scope) { DownloadsCastActions(controller, context, scope) }
        }
        if (cast != null) AnimeCastDialogs(cast)
        val castForMiniPlayer = castActions?.miniPlayer
        val castMiniPlayer: (@Composable () -> Unit)? = if (castForMiniPlayer != null) {
            { DownloadsCastMiniPlayer(castForMiniPlayer) }
        } else {
            null
        }

        DownloadLibraryScreenContent(
            state = state,
            kind = kind,
            refreshing = refreshing,
            queueCount = queueCount,
            onSelectKind = { kind = it },
            onRefresh = screenModel::refresh,
            onDeleteTitles = screenModel::deleteTitles,
            onOpenTitle = { mediaKind, id -> navigator.push(DownloadTitleScreen(mediaKind, id)) },
            onOpenQueue = { navigator.push(DownloadsTab) },
            onNavigateUp = { navigator.pop() },
            castMiniPlayer = castMiniPlayer,
            castConnected = castActions?.connected,
            onCastMenuClick = castActions?.takeIf { it.enabled }?.let { actions -> actions::openCast },
            onCastSelected = castActions?.takeIf { it.enabled }?.let { actions ->
                { ids, onDispatched ->
                    if (ids.isNotEmpty()) {
                        actions.cast(
                            resolveSelection = { screenModel.downloadedSelection(ids) },
                            resolveDownloads = screenModel::castDownloads,
                            askSingle = true,
                            onDispatched = onDispatched,
                        )
                    }
                }
            },
        )
    }
}
