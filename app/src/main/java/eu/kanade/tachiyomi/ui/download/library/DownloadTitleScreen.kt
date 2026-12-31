package eu.kanade.tachiyomi.ui.download.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.download.library.DownloadTitleScreenContent
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity

class DownloadTitleScreen(
    private val kind: DownloadMediaKind,
    private val titleId: Long,
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val screenModel = rememberScreenModel { DownloadTitleScreenModel(kind, titleId) }
        val state by screenModel.state.collectAsState()

        DownloadTitleScreenContent(
            kind = kind,
            state = state,
            onNavigateUp = { navigator.pop() },
            onOpenTitle = {
                navigator.push(
                    if (kind == DownloadMediaKind.ANIME) {
                        AnimeScreen(titleId)
                    } else {
                        MangaScreen(titleId)
                    },
                )
            },
            onOpenEntry = { entry ->
                if (kind == DownloadMediaKind.ANIME) {
                    context.startActivity(PlayerActivity.newIntent(context, titleId, entry.id))
                } else {
                    context.startActivity(ReaderActivity.newIntent(context, titleId, entry.id))
                }
            },
            onDeleteEntries = screenModel::deleteEntries,
            onDeleteAll = screenModel::deleteAll,
            onSetFinished = screenModel::setFinished,
            onSetBookmarked = screenModel::setBookmarked,
            onKeepVideo = screenModel::keepVideos,
            onRetry = screenModel::retry,
        )
    }
}
