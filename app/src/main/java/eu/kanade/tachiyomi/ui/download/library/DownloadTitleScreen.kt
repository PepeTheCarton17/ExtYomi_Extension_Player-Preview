package eu.kanade.tachiyomi.ui.download.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.download.library.DownloadEntryMetadataReader
import eu.kanade.presentation.download.library.DownloadTitleScreenContent
import eu.kanade.presentation.download.library.components.DownloadsCastMiniPlayer
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.download.library.domain.DownloadOpenTarget
import eu.kanade.tachiyomi.ui.download.library.domain.downloadOpenTarget
import eu.kanade.tachiyomi.ui.download.library.model.DownloadEntry
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastDialogs
import eu.kanade.tachiyomi.ui.entries.anime.cast.rememberAnimeCastController
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.tail.TLMR

class DownloadTitleScreen(
    private val kind: DownloadMediaKind,
    private val titleId: Long,
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val screenModel = rememberScreenModel { DownloadTitleScreenModel(kind, titleId) }
        val state by screenModel.state.collectAsState()
        val cast = if (kind == DownloadMediaKind.ANIME) rememberAnimeCastController() else null
        val castActions = cast?.let { controller ->
            remember(controller, context, scope) { DownloadsCastActions(controller, context, scope) }
        }
        if (cast != null) AnimeCastDialogs(cast)
        val metadataReader = remember(screenModel) {
            DownloadEntryMetadataReader(
                readDuration = screenModel::videoDuration,
                readVideoMetadata = screenModel::videoMetadata,
                readChapterPageCount = screenModel::chapterPageCount,
                readThumbnail = screenModel::downloadedThumbnail,
                getCachedThumbnail = screenModel::cachedThumbnail,
            )
        }
        val castForMiniPlayer = castActions?.miniPlayer
        val castMiniPlayer: (@Composable () -> Unit)? = if (castForMiniPlayer != null) {
            { DownloadsCastMiniPlayer(castForMiniPlayer) }
        } else {
            null
        }
        val openEntry: (DownloadEntry) -> Unit = { entry ->
            if (kind == DownloadMediaKind.ANIME) {
                if (entry.videoUri == null) {
                    context.toast(TLMR.strings.downloads_file_missing)
                } else if (
                    castActions != null &&
                    downloadOpenTarget(
                        anime = true,
                        externalPlayer = null,
                        castsTappedEpisodes = castActions.castsTappedEpisodes,
                    ) == DownloadOpenTarget.Cast
                ) {
                    castActions.castTapped(titleId, entry.id, screenModel::castDownloads)
                } else {
                    context.startActivity(PlayerActivity.newIntent(context, titleId, entry.id))
                }
            } else {
                context.startActivity(ReaderActivity.newIntent(context, titleId, entry.id))
            }
        }

        DownloadTitleScreenContent(
            kind = kind,
            state = state,
            metadataReader = metadataReader,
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
            onOpenEntry = openEntry,
            onOpenInternally = { entry ->
                if (entry.videoUri == null) {
                    context.toast(TLMR.strings.downloads_file_missing)
                } else {
                    context.startActivity(PlayerActivity.newIntent(context, titleId, entry.id))
                }
            },
            onOpenEntryExternally = { entry ->
                if (kind == DownloadMediaKind.ANIME) {
                    if (entry.videoUri == null) {
                        context.toast(TLMR.strings.downloads_file_missing)
                    } else {
                        scope.launchIO {
                            MainActivity.startPlayerActivity(
                                context = context,
                                animeId = titleId,
                                episodeId = entry.id,
                                extPlayer = true,
                            )
                        }
                    }
                }
            },
            onDeleteEntries = screenModel::deleteEntries,
            onDeleteAll = screenModel::deleteAll,
            onSetFinished = screenModel::setFinished,
            onSetBookmarked = screenModel::setBookmarked,
            onKeepVideo = screenModel::keepVideos,
            onRetry = screenModel::retry,
            onCastEntry = castActions?.takeIf { it.enabled }?.let { actions ->
                { entry ->
                    actions.cast(
                        resolveSelection = { mapOf(titleId to listOf(entry.id)) },
                        resolveDownloads = screenModel::castDownloads,
                        askSingle = true,
                    )
                }
            },
            onCastAll = castActions?.takeIf { it.enabled }?.let { actions ->
                { ids ->
                    if (ids.isNotEmpty()) {
                        actions.cast(
                            resolveSelection = { mapOf(titleId to ids) },
                            resolveDownloads = screenModel::castDownloads,
                            askSingle = false,
                        )
                    }
                }
            },
            onCastSelected = castActions?.takeIf { it.enabled }?.let { actions ->
                { ids, onDispatched ->
                    if (ids.isNotEmpty()) {
                        actions.cast(
                            resolveSelection = { mapOf(titleId to ids) },
                            resolveDownloads = screenModel::castDownloads,
                            askSingle = true,
                            onDispatched = onDispatched,
                        )
                    }
                }
            },
            castMiniPlayer = castMiniPlayer,
        )
    }
}
