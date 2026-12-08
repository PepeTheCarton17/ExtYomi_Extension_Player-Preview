package eu.kanade.tachiyomi.ui.home

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.MpvEnvironment
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipMode
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.track.anime.interactor.GetAnimeTracks

/**
 * Drives the muted MPV surface embedded in the Home hero. libmpv is a single process-wide engine,
 * so this controller is only used while [eu.kanade.tachiyomi.ui.player.PlayerActivity] is not
 * running, and it always destroys its instance before the real player starts.
 */
class HeroPreviewController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val advancedPreferences: AdvancedPlayerPreferences,
    private val playerPreferences: PlayerPreferences,
    private val storageManager: StorageManager,
    private val getTracks: GetAnimeTracks,
    private val trackerManager: TrackerManager,
) {
    private var view: AniyomiMPVView? = null
    private var started = false
    private var pendingKey: String? = null
    private var pendingPreview: StandaloneFeedScreenModel.HeroPreview? = null
    private var currentPreview: StandaloneFeedScreenModel.HeroPreview? = null
    private var introCheckedFor: String? = null

    /** Called on the main thread once the file has loaded, with the preview key. */
    var onLoaded: ((String) -> Unit)? = null

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) = loadPending()

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

        override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
    }

    private val observer = object : MPVLib.EventObserver {
        override fun eventProperty(property: String) = Unit
        override fun eventProperty(property: String, value: Long) = Unit
        override fun eventProperty(property: String, value: Boolean) = Unit
        override fun eventProperty(property: String, value: Double) = Unit
        override fun eventProperty(property: String, value: String) = Unit
        override fun efEvent(event: String) = Unit

        override fun event(id: Int) {
            if (id != MPVLib.mpvEventId.MPV_EVENT_FILE_LOADED) return
            val key = pendingKey ?: return
            MPVLib.setPropertyBoolean("pause", false)
            currentPreview?.let { applyIntroSkip(it) }
            // The observer runs on libmpv's thread; Compose state must be updated on the main one.
            Handler(Looper.getMainLooper()).post { onLoaded?.invoke(key) }
        }
    }

    /** Attaches a freshly inflated MPV surface and starts libmpv for it. */
    fun attach(attached: AniyomiMPVView) {
        if (view === attached && started) return
        release()
        view = attached
        pendingKey = null
        pendingPreview = null
        try {
            val configDir = MpvEnvironment.prepare(context, advancedPreferences, storageManager)
            MpvEnvironment.start(attached, context, configDir, verboseLogging = false)
            MPVLib.setPropertyBoolean("mute", true)
            MPVLib.addObserver(observer)
            attached.holder.addCallback(surfaceCallback)
            started = true
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "Hero preview could not start libmpv" }
            started = false
        }
    }

    /**
     * Queues [preview] and loads it as soon as the surface exists. Loading before the SurfaceView
     * has a valid surface makes mpv fail to create its video output.
     */
    fun play(preview: StandaloneFeedScreenModel.HeroPreview) {
        if (!started) return
        if (pendingKey == preview.key || pendingPreview?.key == preview.key) return
        pendingPreview = preview
        if (view?.holder?.surface?.isValid == true) loadPending()
    }

    private fun loadPending() {
        val preview = pendingPreview ?: return
        if (!started) return
        pendingPreview = null
        pendingKey = preview.key
        currentPreview = preview
        introCheckedFor = null
        logcat(LogPriority.INFO) {
            "Hero preview: loading ${preview.episodeLabel} from ${preview.videoUrl.substringBefore('?')}"
        }
        MPVLib.setPropertyBoolean("mute", true)
        MPVLib.command(arrayOf("set", "start", preview.startSeconds.toString()))
        preview.httpHeaders?.let { MPVLib.setOptionString("http-header-fields", it) }
        preview.mpvArgs.forEach { (option, value) -> MPVLib.setOptionString(option, value) }
        MPVLib.command(arrayOf("loadfile", preview.videoUrl, "replace"))
    }

    fun pause() {
        if (started) MPVLib.setPropertyBoolean("pause", true)
    }

    fun resume() {
        if (started) MPVLib.setPropertyBoolean("pause", false)
    }

    /** Stops playback and releases the surface, so the player can take libmpv over. */
    fun release() {
        val attached = view
        view = null
        pendingKey = null
        pendingPreview = null
        currentPreview = null
        introCheckedFor = null
        if (!started) {
            return
        }
        started = false
        runCatching { attached?.holder?.removeCallback(surfaceCallback) }
        runCatching { MPVLib.removeObserver(observer) }
        runCatching { MPVLib.command(arrayOf("stop")) }
            .onFailure { logcat(LogPriority.WARN, it) { "Hero preview stop failed" } }
        attached?.let { runCatching { it.destroy() } }
    }

    /**
     * Skips the opening with AniSkip once the duration is known, as long as the viewer is still
     * inside it. Uses the same tracker ids the player uses and honours the player's AniSkip switch.
     */
    private fun applyIntroSkip(preview: StandaloneFeedScreenModel.HeroPreview) {
        if (!playerPreferences.aniSkipEnabled().get()) return
        if (playerPreferences.openingSkipMode().get() == ChapterSkipMode.Off) return
        if (introCheckedFor == preview.key) return
        introCheckedFor = preview.key
        scope.launch(Dispatchers.IO) {
            delay(700)
            val duration = MPVLib.getPropertyInt("duration") ?: return@launch
            if (duration <= 0) return@launch
            val opening = aniSkipStamps(preview, duration.toLong())
                ?.firstOrNull { it.type == ChapterType.Opening }
                ?: return@launch
            val position = MPVLib.getPropertyInt("time-pos") ?: return@launch
            val start = opening.start.toInt()
            val end = opening.end.toInt()
            if (position + 1 >= start && position < end) {
                MPVLib.command(arrayOf("seek", end.toString(), "absolute"))
            }
        }
    }

    private suspend fun aniSkipStamps(
        preview: StandaloneFeedScreenModel.HeroPreview,
        duration: Long,
    ): List<TimeStamp>? {
        val episodeNumber = preview.episodeNumber.toInt()
        if (episodeNumber <= 0) return null
        val tracks = runCatching { getTracks.await(preview.animeId) }.getOrNull() ?: return null
        for (track in tracks) {
            val malId = when (val tracker = trackerManager.get(track.trackerId)) {
                is MyAnimeList -> track.remoteId
                is Anilist -> withContext(Dispatchers.IO) { AniSkipApi().getMalIdFromAL(track.remoteId) }
                else -> null
            } ?: continue
            if (malId <= 0) continue
            val stamps = withContext(Dispatchers.IO) {
                AniSkipApi().getResult(malId.toInt(), episodeNumber, duration)
            }
            if (!stamps.isNullOrEmpty()) return stamps
        }
        return null
    }
}
