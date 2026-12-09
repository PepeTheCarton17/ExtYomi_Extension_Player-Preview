package eu.kanade.tachiyomi.ui.home

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.MpvEnvironment
import eu.kanade.tachiyomi.ui.player.PlayerActivity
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

    // Start position requested by the caller, so a hero recreated after scrolling resumes where it
    // was instead of restarting the episode.
    private var pendingStartSeconds: Double? = null
    private var currentPreview: StandaloneFeedScreenModel.HeroPreview? = null
    private var introCheckedFor: String? = null
    private var revealedKey: String? = null
    private var soundEnabled = false

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var audioFocusRequest: AudioFocusRequestCompat? = null

    /** Called on the main thread once the first frame is on screen, with the preview key. */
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
            val key = pendingKey ?: return
            when (id) {
                MPVLib.mpvEventId.MPV_EVENT_FILE_LOADED -> {
                    // Decoding started; unpause and let mpv reach the first frame before revealing
                    // the surface, otherwise the user sees a black rectangle for a second or two.
                    MPVLib.setPropertyBoolean("pause", false)
                    currentPreview?.let { applyIntroSkip(it) }
                }

                MPVLib.mpvEventId.MPV_EVENT_PLAYBACK_RESTART -> {
                    if (revealedKey == key) return
                    revealedKey = key
                    // Only reveal once the clock is actually advancing: mpv announces the restart
                    // before the first frame is on screen, and showing the surface that early looked
                    // like black for a few seconds.
                    scope.launch(Dispatchers.IO) {
                        val before = MPVLib.getPropertyDouble("time-pos") ?: 0.0
                        val target = before + PLAYBACK_START_ADVANCE_SECONDS
                        val deadline = System.currentTimeMillis() + PLAYBACK_START_TIMEOUT_MS
                        while (started && pendingKey == key && System.currentTimeMillis() < deadline) {
                            val position = MPVLib.getPropertyDouble("time-pos")
                            val paused = MPVLib.getPropertyBoolean("pause") ?: true
                            val buffering = MPVLib.getPropertyBoolean("paused-for-cache") ?: false
                            if (position != null && position >= target && !paused && !buffering) {
                                Handler(Looper.getMainLooper()).post {
                                    if (pendingKey == key) onLoaded?.invoke(key)
                                }
                                return@launch
                            }
                            delay(100)
                        }
                        // Never started: keep the cover instead of exposing a black surface.
                    }
                }
            }
        }
    }

    /** Mutes or unmutes the preview and keeps audio focus while it can be heard. */
    fun setSound(enabled: Boolean) {
        soundEnabled = enabled
        if (started) MPVLib.setPropertyBoolean("mute", !enabled)
        if (enabled) requestAudioFocus() else abandonAudioFocus()
    }

    private fun requestAudioFocus() {
        if (audioManager == null || audioFocusRequest != null) return
        val request = AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN).apply {
            setAudioAttributes(
                AudioAttributesCompat.Builder()
                    .setUsage(AudioAttributesCompat.USAGE_MEDIA)
                    .setContentType(AudioAttributesCompat.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    MPVLib.setPropertyBoolean("pause", true)
                }
            }
        }.build()
        if (AudioManagerCompat.requestAudioFocus(audioManager, request) ==
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        ) {
            audioFocusRequest = request
        }
    }

    private fun abandonAudioFocus() {
        audioFocusRequest?.let { AudioManagerCompat.abandonAudioFocusRequest(audioManager, it) }
        audioFocusRequest = null
    }

    /** Attaches a freshly inflated MPV surface and starts libmpv for it. */
    fun attach(attached: AniyomiMPVView) {
        // The real player owns the engine while it runs; never initialize over it.
        if (PlayerActivity.playerRunning) {
            started = false
            return
        }
        if (view === attached && started) return
        release()
        view = attached
        pendingKey = null
        pendingPreview = null
        pendingStartSeconds = null
        revealedKey = null
        try {
            val configDir = MpvEnvironment.prepare(context, advancedPreferences, storageManager)
            val startedNow = MpvEnvironment.start(
                view = attached,
                context = context,
                configDir = configDir,
                verboseLogging = false,
            )
            if (!startedNow) {
                // Another surface (the real player) owns libmpv. Never initialize over it.
                logcat(LogPriority.WARN) { "Hero preview: libmpv is owned by another surface" }
                view = null
                started = false
                return
            }
            MPVLib.setPropertyBoolean("mute", !soundEnabled)
            MPVLib.addObserver(observer)
            attached.holder.addCallback(surfaceCallback)
            started = true
            if (soundEnabled) requestAudioFocus()
            if (attached.holder.surface.isValid) loadPending()
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "Hero preview could not start libmpv" }
            started = false
        }
    }

    /**
     * Queues [preview] and loads it as soon as the surface exists. Loading before the SurfaceView
     * has a valid surface makes mpv fail to create its video output.
     */
    fun play(preview: StandaloneFeedScreenModel.HeroPreview, startSeconds: Double? = null) {
        if (pendingKey == preview.key || pendingPreview?.key == preview.key) return
        pendingPreview = preview
        pendingStartSeconds = startSeconds
        if (started && view?.holder?.surface?.isValid == true) loadPending()
    }

    private fun loadPending() {
        val preview = pendingPreview ?: return
        if (!started) return
        pendingPreview = null
        pendingKey = preview.key
        currentPreview = preview
        introCheckedFor = null
        revealedKey = null
        logcat(LogPriority.INFO) {
            "Hero preview: loading ${preview.episodeLabel} from ${preview.videoUrl.substringBefore('?')}"
        }
        MPVLib.setPropertyBoolean("mute", !soundEnabled)
        val start = pendingStartSeconds ?: preview.startSeconds
        pendingStartSeconds = null
        MPVLib.command(arrayOf("set", "start", start.toString()))
        // Reset headers as well: a previous hoster's headers must not leak into this load.
        MPVLib.setOptionString("http-header-fields", preview.httpHeaders.orEmpty())
        // Per-file options, exactly like the full player. Setting these globally (hwdec, vo,
        // demuxer overrides...) can leave the hero surface black on devices where the hoster
        // asks for a decoder the embedded surface cannot use; the full player only applies them
        // to this load.
        val videoOptions = preview.mpvArgs.joinToString(",") { (option, value) ->
            "$option=\"$value\""
        }
        MPVLib.command(arrayOf("loadfile", preview.videoUrl, "replace", "0", videoOptions))
    }

    fun pause() {
        if (started) MPVLib.setPropertyBoolean("pause", true)
    }

    fun resume() {
        if (started) MPVLib.setPropertyBoolean("pause", false)
    }

    /** Current playback position in milliseconds, or null when nothing is loaded yet. */
    fun currentPositionMs(): Long? {
        if (!started) return null
        val position = MPVLib.getPropertyDouble("time-pos") ?: return null
        return (position * 1000).toLong().takeIf { it > 0 }
    }

    /** Stops playback and releases the surface, so the player can take libmpv over. */
    fun release(owner: AniyomiMPVView? = null) {
        // A page leaving the composition must not destroy the instance another page already owns.
        if (owner != null && view !== owner) return
        val attached = view
        view = null
        pendingKey = null
        pendingPreview = null
        pendingStartSeconds = null
        currentPreview = null
        introCheckedFor = null
        revealedKey = null
        abandonAudioFocus()
        if (!started) {
            return
        }
        started = false
        val ownsLibMpv = attached != null && MpvEnvironment.isOwner(attached)
        runCatching { attached?.holder?.removeCallback(surfaceCallback) }
        runCatching { MPVLib.removeObserver(observer) }
        // destroy() stops playback and tears the native instance down; an extra `stop` before it
        // could race the render thread when this happens during the hand-off to the player.
        if (ownsLibMpv) {
            MpvEnvironment.releaseIfOwner(attached)
        }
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

private const val PLAYBACK_START_ADVANCE_SECONDS = 0.25
private const val PLAYBACK_START_TIMEOUT_MS = 30_000L
