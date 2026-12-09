package eu.kanade.tachiyomi.ui.reader.tts

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder

/**
 * Thin client for [NovelTtsPlaybackService]. Calls made before the service is bound are queued and
 * replayed in order, so the viewer can configure and start playback in one go right after the user
 * presses play.
 */
internal class NovelTtsController(
    private val context: Context,
    private val callbacks: Callbacks,
) : NovelTtsPlaybackService.Callbacks {
    private var service: NovelTtsPlaybackService? = null
    private val pending = ArrayDeque<NovelTtsPlaybackService.() -> Unit>()
    private var destroyed = false

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (destroyed) return
                service = (binder as? NovelTtsPlaybackService.LocalBinder)
                    ?.service
                    ?.also { it.attach(this@NovelTtsController) }
                service?.let { connected ->
                    while (pending.isNotEmpty()) pending.removeFirst().invoke(connected)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
                if (!destroyed) callbacks.onPlaybackChanged(false)
            }
        }

    init {
        context.bindService(
            Intent(context, NovelTtsPlaybackService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        )
    }

    val isPlaying: Boolean get() = service?.isPlaying == true
    val isPaused: Boolean get() = service?.isPaused == true
    val hasActivePlayback: Boolean get() = service?.hasActivePlayback == true
    val currentParagraphIndex: Int get() = service?.currentParagraphIndex ?: 0

    fun configure(
        enginePackage: String,
        speed: Float,
        pitch: Float,
        voiceName: String,
        languageTag: String,
        allowBackground: Boolean,
    ) = whenReady { configure(enginePackage, speed, pitch, voiceName, languageTag, allowBackground) }

    fun setChapter(chapterKey: String, novelTitle: String, chapterTitle: String) =
        whenReady { setChapter(chapterKey, novelTitle, chapterTitle) }

    fun setParagraphs(paragraphs: List<String>, startParagraph: Int? = null) =
        whenReady { setParagraphs(paragraphs, startParagraph) }

    fun replaceParagraphs(paragraphs: List<String>, startParagraph: Int = currentParagraphIndex) =
        whenReady { replaceParagraphs(paragraphs, startParagraph) }

    fun toggle() = whenReady { toggle() }

    fun play() = whenReady { play() }

    fun pause() = service?.pause() ?: Unit

    fun nextParagraph() = service?.nextParagraph() ?: Unit

    fun previousParagraph() = service?.previousParagraph() ?: Unit

    // Queued like the rest so a stop issued while the service is still binding runs after the
    // queued start instead of being dropped.
    fun stop() = whenReady { stopPlayback() }

    fun destroy() {
        destroyed = true
        service?.detach(this)
        runCatching { context.unbindService(connection) }
        service = null
        pending.clear()
    }

    private fun whenReady(action: NovelTtsPlaybackService.() -> Unit) {
        if (destroyed) return
        val connected = service
        if (connected != null) connected.action() else pending.addLast(action)
    }

    private fun dispatch(action: () -> Unit) = callbacks.runOnUiThread { if (!destroyed) action() }

    override fun onParagraphChanged(index: Int) = dispatch { callbacks.onParagraphChanged(index) }

    override fun onHighlightCleared() = dispatch(callbacks::onHighlightCleared)

    override fun onPlaybackChanged(playing: Boolean) = dispatch { callbacks.onPlaybackChanged(playing) }

    override fun onChapterCompleted() = dispatch(callbacks::onChapterCompleted)

    override fun onError(message: String) = dispatch { callbacks.onError(message) }

    interface Callbacks {
        fun onParagraphChanged(index: Int)
        fun onHighlightCleared()
        fun onPlaybackChanged(playing: Boolean)
        fun onChapterCompleted()
        fun onError(message: String)
        fun runOnUiThread(action: () -> Unit)
    }
}
