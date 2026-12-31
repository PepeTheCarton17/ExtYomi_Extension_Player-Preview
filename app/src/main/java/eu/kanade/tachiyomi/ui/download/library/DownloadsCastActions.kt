package eu.kanade.tachiyomi.ui.download.library

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastController
import eu.kanade.tachiyomi.ui.player.cast.DownloadedCastEpisode
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.tail.TLMR

/**
 * Sends downloaded episodes to the cast device, from the downloads library and the title screen.
 * Keeps the cast button, the mini player and the busy state of those screens in one place.
 */
@Stable
internal class DownloadsCastActions(
    private val cast: AnimeCastController,
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private var running by mutableStateOf(false)

    val enabled get() = cast.canSendEpisodes

    /** Whether a cast device is connected, or null when cast is off. */
    val connected get() = cast.takeIf { it.showsButton }?.isConnected

    /** The mini player to show while connected, or null when it's hidden. */
    val miniPlayer get() = cast.takeIf { it.showsMiniPlayer }

    val castsTappedEpisodes get() = cast.castsTappedEpisodes

    val busy get() = running ||
        cast.showDevicePicker ||
        cast.sendState.pending != null ||
        cast.sendState.isQueueingDownloads

    /** Picks a cast device, or opens the controls of the connected one. */
    fun openCast() = cast.onCastButtonClicked()

    /**
     * Sends the downloaded episodes resolved from [resolveSelection].
     * With [askSingle] a single episode asks play now or queue; otherwise episodes are queued.
     */
    fun cast(
        resolveSelection: suspend () -> Map<Long, List<Long>>,
        resolveDownloads: suspend (Map<Long, List<Long>>) -> List<DownloadedCastEpisode>,
        askSingle: Boolean = true,
        onDispatched: () -> Unit = {},
    ) {
        if (!enabled || busy) return
        cast.whenConnected {
            perform {
                val selection = resolveSelection()
                if (selection.values.sumOf { it.size } == 0) {
                    context.toast(TLMR.strings.downloads_file_missing)
                    return@perform
                }
                if (askSingle) {
                    sendToCast(
                        selection = selection,
                        resolveDownloads = resolveDownloads,
                        ask = true,
                        onDispatched = onDispatched,
                    )
                } else {
                    queueOnCast(selection, resolveDownloads, onDispatched)
                }
            }
        }
    }

    /** Sends one tapped downloaded episode, respecting the saved send mode. */
    fun castTapped(
        titleId: Long,
        episodeId: Long,
        resolveDownloads: suspend (Map<Long, List<Long>>) -> List<DownloadedCastEpisode>,
    ) {
        if (!enabled) return
        cast.whenConnected {
            perform {
                sendToCast(
                    selection = mapOf(titleId to listOf(episodeId)),
                    resolveDownloads = resolveDownloads,
                    ask = false,
                    onDispatched = {},
                )
            }
        }
    }

    private suspend fun sendToCast(
        selection: Map<Long, List<Long>>,
        resolveDownloads: suspend (Map<Long, List<Long>>) -> List<DownloadedCastEpisode>,
        ask: Boolean,
        onDispatched: () -> Unit,
    ) {
        if (selection.values.sumOf { it.size } != 1) {
            queueOnCast(selection, resolveDownloads, onDispatched)
            return
        }
        val single = resolveDownloads(selection).singleOrNull()
        if (single == null) {
            context.toast(TLMR.strings.downloads_file_missing)
            return
        }
        cast.sendState.send(
            anime = single.anime,
            episodes = listOf(single.episode),
            video = single.video,
            ask = ask,
            onDispatched = onDispatched,
        )
    }

    private suspend fun queueOnCast(
        selection: Map<Long, List<Long>>,
        resolveDownloads: suspend (Map<Long, List<Long>>) -> List<DownloadedCastEpisode>,
        onDispatched: () -> Unit,
    ) {
        val requested = selection.values.sumOf { it.size }
        val downloads = resolveDownloads(selection)
        if (downloads.isEmpty() || downloads.size != requested) {
            context.toast(TLMR.strings.downloads_file_missing)
            return
        }
        cast.sendState.enqueueDownloads(downloads, requested, onQueued = onDispatched)
    }

    private fun perform(action: suspend () -> Unit) {
        if (running) return
        running = true
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logcat(LogPriority.ERROR, error) { "Couldn't cast downloaded episodes" }
                context.toast(TLMR.strings.downloads_open_error)
            } finally {
                running = false
            }
        }
    }
}
