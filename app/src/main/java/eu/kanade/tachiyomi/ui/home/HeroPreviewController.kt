package eu.kanade.tachiyomi.ui.home

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import eu.kanade.domain.ui.UiPreferences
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
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.track.anime.interactor.GetAnimeTracks

/**
 * Drives the MPV surface embedded in the Home hero. libmpv is a single process-wide engine,
 * so this controller is only used while [eu.kanade.tachiyomi.ui.player.PlayerActivity] is not
 * running, and it always destroys its instance before the real player starts. Sound starts from
 * the saved preference instead of muted, so the first attach is already audible.
 */
class HeroPreviewController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val advancedPreferences: AdvancedPlayerPreferences,
    // Kept for the screen's constructor call: the hero intentionally ignores the player's AniSkip
    // and opening-skip preferences, which only control the full player.
    private val playerPreferences: PlayerPreferences,
    private val storageManager: StorageManager,
    private val getTracks: GetAnimeTracks,
    private val trackerManager: TrackerManager,
    private val uiPreferences: UiPreferences,
) {
    private var view: AniyomiMPVView? = null

    @Volatile private var started = false

    @Volatile private var pendingKey: String? = null
    private var pendingPreview: StandaloneFeedScreenModel.HeroPreview? = null

    // Start position requested by the caller, so a hero recreated after scrolling resumes where it
    // was instead of restarting the episode.
    private var pendingStartSeconds: Double? = null

    @Volatile private var currentPreview: StandaloneFeedScreenModel.HeroPreview? = null

    @Volatile private var introCheckedFor: String? = null

    @Volatile private var revealedKey: String? = null
    private var soundEnabled = uiPreferences.homeHeroPreviewSound().get()

    // A load that never starts is reported at most once; each new load or release rearms it.
    @Volatile private var failedFor: String? = null

    @Volatile private var loadGeneration = 0

    /**
     * libmpv is a native singleton. Every read/command and the destroy path must be serialized:
     * a background poll calling `MPVLib.getProperty*` while [release] destroys the instance is a
     * native use-after-free (SIGSEGV in mpv_get_property).
     */
    private val mpvLock = Any()

    @Volatile private var pausedLoadKey: String? = null

    /** External audio tracks are added once per loaded file, not on every playback restart. */
    @Volatile private var addedAudioFor: String? = null

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var audioFocusRequest: AudioFocusRequestCompat? = null

    /** Called on the main thread once the first frame is on screen, with the preview key. */
    var onLoaded: ((String) -> Unit)? = null

    /** Called on the main thread when a requested preview never starts playing, with its key. */
    var onFailed: ((String) -> Unit)? = null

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
            if (!started) return
            when (id) {
                MPVLib.mpvEventId.MPV_EVENT_FILE_LOADED -> {
                    // Decoding started; unpause and let mpv reach the first frame before revealing
                    // the surface, otherwise the user sees a black rectangle for a second or two.
                    synchronized(mpvLock) {
                        if (started) MPVLib.setPropertyBoolean("pause", false)
                    }
                    if (addedAudioFor != key) {
                        addedAudioFor = key
                        synchronized(mpvLock) {
                            currentPreview?.audioTracks?.forEachIndexed { index, track ->
                                // `auto` leaves the silent embedded track selected when the hoster
                                // serves video-only; force the first external track to play.
                                val mode = if (index == 0) "select" else "auto"
                                MPVLib.command(arrayOf("audio-add", track.url, mode, track.lang))
                            }
                        }
                    }
                    currentPreview?.let { applyIntroSkip(it) }
                }

                MPVLib.mpvEventId.MPV_EVENT_PLAYBACK_RESTART -> {
                    if (failedFor == key || revealedKey == key) return
                    revealedKey = key
                    // Only reveal once the clock is actually advancing: mpv announces the restart
                    // before the first frame is on screen, and showing the surface that early looked
                    // like black for a few seconds.
                    val generation = loadGeneration
                    scope.launch(Dispatchers.IO) {
                        val before = synchronized(mpvLock) {
                            if (!started || pendingKey != key) return@launch
                            MPVLib.getPropertyDouble("time-pos") ?: 0.0
                        }
                        val target = before + PLAYBACK_START_ADVANCE_SECONDS
                        val deadline = System.currentTimeMillis() + PLAYBACK_START_TIMEOUT_MS
                        while (started && pendingKey == key && System.currentTimeMillis() < deadline) {
                            val snapshot = synchronized(mpvLock) {
                                if (!started || pendingKey != key) return@launch
                                Triple(
                                    MPVLib.getPropertyDouble("time-pos"),
                                    MPVLib.getPropertyBoolean("pause") ?: true,
                                    MPVLib.getPropertyBoolean("paused-for-cache") ?: false,
                                )
                            }
                            val position = snapshot.first
                            val paused = snapshot.second
                            val buffering = snapshot.third
                            if (position != null && position >= target && !paused && !buffering) {
                                Handler(Looper.getMainLooper()).post {
                                    if (
                                        started &&
                                        generation == loadGeneration &&
                                        pendingKey == key &&
                                        failedFor != key
                                    ) {
                                        onLoaded?.invoke(key)
                                    }
                                }
                                return@launch
                            }
                            delay(100)
                        }
                        // Never advanced: report it once so Home can retry, unless this was a pause
                        // (user, scrolling or audio focus), which must not count as a failure.
                        val pausedAtTimeout = synchronized(mpvLock) {
                            if (!started) return@launch
                            MPVLib.getPropertyBoolean("pause") ?: true
                        }
                        Handler(Looper.getMainLooper()).post {
                            if (
                                !started ||
                                generation != loadGeneration ||
                                pendingKey != key ||
                                failedFor == key
                            ) {
                                return@post
                            }
                            if (pausedAtTimeout || pausedLoadKey == key) {
                                // Let the next PLAYBACK_RESTART, emitted on resume, try again.
                                if (revealedKey == key) revealedKey = null
                            } else {
                                reportFailure(key, generation)
                            }
                        }
                    }
                }
            }
        }
    }

    /** Mutes or unmutes the preview and keeps audio focus while it can be heard. */
    fun setSound(enabled: Boolean) {
        soundEnabled = enabled
        synchronized(mpvLock) {
            if (started) MPVLib.setPropertyBoolean("mute", !enabled)
        }
        // Never grab audio focus when there is no preview playing: the real player may own it.
        if (enabled && started) {
            requestAudioFocus()
        } else if (!enabled) {
            abandonAudioFocus()
        }
        logcat(LogPriority.ERROR) {
            "HomeDiag hero: sound enabled=$enabled (started=$started)"
        }
    }

    /**
     * Temporarily mutes for the hand-off to the player. Unlike [setSound], this must not change the
     * preference: coming back from the player has to restore the preview sound.
     */
    fun muteForHandoff() {
        abandonAudioFocus()
        synchronized(mpvLock) {
            if (started) MPVLib.setPropertyBoolean("mute", true)
        }
        logcat(LogPriority.ERROR) { "HomeDiag hero: muted for hand-off (preference kept=$soundEnabled)" }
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
                    // Focus loss is a pause, not a failed load; the reveal timeout must not report it.
                    pausedLoadKey = pendingKey
                    synchronized(mpvLock) {
                        if (started) MPVLib.setPropertyBoolean("pause", true)
                    }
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
        synchronized(mpvLock) {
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
                logcat(LogPriority.ERROR) {
                    "HomeDiag hero: attached (soundEnabled=$soundEnabled)"
                }
                if (attached.holder.surface.isValid) loadPending()
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Hero preview could not start libmpv" }
                started = false
            }
        }
    }

    /**
     * Queues [preview] and loads it as soon as the surface exists. Loading before the SurfaceView
     * has a valid surface makes mpv fail to create its video output.
     */
    fun play(preview: StandaloneFeedScreenModel.HeroPreview, startSeconds: Double? = null) {
        val replacingLoad = pendingKey != null && pendingKey != preview.key
        if (replacingLoad) {
            // Another card replaced this load before it started: its timeout must not report it.
            loadGeneration++
            pendingKey = null
            failedFor = null
            pausedLoadKey = null
        }
        val alreadyQueued = pendingKey == preview.key || pendingPreview?.key == preview.key
        // A retry after a reported failure reuses the card key but carries a new video, so let it
        // through instead of ignoring it as a duplicate recomposition.
        if (alreadyQueued && failedFor != preview.key) return
        pendingPreview = preview
        pendingStartSeconds = startSeconds
        if (started && view?.holder?.surface?.isValid == true) loadPending()
    }

    private fun loadPending() {
        var scheduledKey: String? = null
        var scheduledGeneration = 0
        synchronized(mpvLock) {
            val preview = pendingPreview ?: return
            if (!started) return
            pendingPreview = null
            pendingKey = preview.key
            currentPreview = preview
            introCheckedFor = null
            addedAudioFor = null
            revealedKey = null
            failedFor = null
            pausedLoadKey = null
            val generation = ++loadGeneration
            logcat(LogPriority.INFO) {
                "Hero preview: loading ${preview.episodeLabel} from ${preview.videoUrl.substringBefore('?')}"
            }
            MPVLib.setPropertyBoolean("mute", !soundEnabled)
            // Keep the hero alive until it rotates; an ended file would leave a frozen frame.
            MPVLib.setPropertyString("loop-file", "inf")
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
            scheduledKey = preview.key
            scheduledGeneration = generation
        }
        // FILE_LOADED/PLAYBACK_RESTART may never arrive (dead hoster, demuxer stuck). Keep the
        // cover and tell Home once, instead of waiting forever.
        scheduledKey?.let { scheduleStartupTimeout(it, scheduledGeneration) }
    }

    /** Fails a load that never reaches a first frame; [key] and [generation] pin it to one load. */
    private fun scheduleStartupTimeout(key: String, generation: Int) {
        scope.launch {
            delay(PLAYBACK_START_TIMEOUT_MS)
            if (generation != loadGeneration || !started || pendingKey != key) return@launch
            if (revealedKey == key || failedFor == key) return@launch
            // A pause (user, scrolling, audio focus) is not a failed load; resume rearms this.
            if (pausedLoadKey == key) return@launch
            reportFailure(key, generation)
        }
    }

    fun pause() {
        pausedLoadKey = pendingKey
        synchronized(mpvLock) {
            if (started) MPVLib.setPropertyBoolean("pause", true)
        }
    }

    /** Stops playback and releases audio focus without destroying the instance. */
    fun stopPlayback() {
        pausedLoadKey = pendingKey
        synchronized(mpvLock) {
            if (started) MPVLib.setPropertyBoolean("pause", true)
        }
        abandonAudioFocus()
        logcat(LogPriority.ERROR) { "HomeDiag hero: playback stopped (audio focus released)" }
    }

    fun resume() {
        pausedLoadKey = null
        synchronized(mpvLock) {
            if (!started) return
            MPVLib.setPropertyBoolean("pause", false)
        }
        // A preview paused before its first frame gets a fresh window on resume.
        pendingKey?.let { key ->
            if (revealedKey != key && failedFor != key) scheduleStartupTimeout(key, loadGeneration)
        }
    }

    /** Current playback position in milliseconds, or null when nothing is loaded yet. */
    fun currentPositionMs(): Long? = synchronized(mpvLock) {
        if (!started) return null
        val position = MPVLib.getPropertyDouble("time-pos") ?: return null
        (position * 1000).toLong().takeIf { it > 0 }
    }

    /** Stops playback and releases the surface, so the player can take libmpv over. */
    fun release(owner: AniyomiMPVView? = null) {
        // A page leaving the composition must not destroy the instance another page already owns.
        if (owner != null && view !== owner) return
        loadGeneration++
        val attached = view
        view = null
        pendingKey = null
        pendingPreview = null
        pendingStartSeconds = null
        currentPreview = null
        introCheckedFor = null
        revealedKey = null
        failedFor = null
        pausedLoadKey = null
        abandonAudioFocus()
        val wasStarted = started
        started = false
        if (!wasStarted) {
            synchronized(mpvLock) {
                runCatching { attached?.holder?.removeCallback(surfaceCallback) }
            }
            return
        }
        synchronized(mpvLock) {
            val ownsLibMpv = attached != null && MpvEnvironment.isOwner(attached)
            runCatching { attached?.holder?.removeCallback(surfaceCallback) }
            runCatching { MPVLib.removeObserver(observer) }
            // destroy() stops playback and tears the native instance down; an extra `stop` before it
            // could race the render thread when this happens during the hand-off to the player.
            if (ownsLibMpv) {
                MpvEnvironment.releaseIfOwner(attached)
            }
        }
    }

    /** Reports [key] once as failed, from the main thread, for the load identified by [generation]. */
    private fun reportFailure(key: String, generation: Int) {
        Handler(Looper.getMainLooper()).post {
            if (
                !started ||
                generation != loadGeneration ||
                pendingKey != key ||
                failedFor == key
            ) {
                return@post
            }
            if (pausedLoadKey == key) {
                // A pause raced the failure: do not report it, let the resume restart try again.
                if (revealedKey == key) revealedKey = null
                return@post
            }
            failedFor = key
            logcat(LogPriority.WARN) { "Hero preview: playback did not start for $key" }
            onFailed?.invoke(key)
        }
    }

    /**
     * Skips the opening of the hero preview automatically, with no skip button at all.
     *
     * This is deliberately independent from the player's AniSkip/opening-skip preferences: those
     * control the full player, while the hero always trims opening-like chapters (opening, mixed
     * opening and recap) so a muted loop starts on actual content. Endings are never skipped.
     */
    private fun applyIntroSkip(preview: StandaloneFeedScreenModel.HeroPreview) {
        if (introCheckedFor == preview.key) return
        introCheckedFor = preview.key
        val key = preview.key
        val generation = loadGeneration
        scope.launch(Dispatchers.IO) {
            // mpv publishes `duration` a moment after FILE_LOADED. A zero here is not final, so
            // keep polling instead of giving up on the skip.
            var duration = 0
            val deadline = System.currentTimeMillis() + HERO_INTRO_DURATION_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                duration = synchronized(mpvLock) {
                    if (!started || pendingKey != key || generation != loadGeneration) return@launch
                    MPVLib.getPropertyInt("duration") ?: 0
                }
                if (duration > 0) break
                delay(HERO_INTRO_DURATION_POLL_MS)
            }
            if (duration <= 0) {
                logcat(LogPriority.DEBUG) { "Hero preview: duration unknown for $key, opening kept" }
                return@launch
            }
            val episodeNumber = episodeNumberFor(preview) ?: run {
                logcat(LogPriority.DEBUG) {
                    "Hero preview: no episode number for '${preview.episodeLabel}', opening kept"
                }
                return@launch
            }
            val opening = aniSkipOpening(preview, episodeNumber, duration.toLong()) ?: return@launch
            val position = synchronized(mpvLock) {
                if (!started || pendingKey != key || generation != loadGeneration) return@launch
                MPVLib.getPropertyDouble("time-pos") ?: return@launch
            }
            if (position >= opening.start && position < opening.end) {
                synchronized(mpvLock) {
                    if (!started || pendingKey != key || generation != loadGeneration) return@launch
                    logcat(LogPriority.INFO) {
                        "Hero preview: skipping opening ${opening.start}-${opening.end}s at ${position}s"
                    }
                    MPVLib.command(arrayOf("seek", opening.end.toString(), "absolute"))
                }
            }
        }
    }

    /** Episode number for AniSkip; labels from extensions often carry it when the field is -1. */
    private fun episodeNumberFor(preview: StandaloneFeedScreenModel.HeroPreview): Int? {
        preview.episodeNumber.toInt().takeIf { it > 0 }?.let { return it }
        return HERO_EPISODE_LABEL_REGEX.find(preview.episodeLabel)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?.takeIf { it > 0 }
    }

    /**
     * Resolves the MAL id like the player does (MAL track, AniList→MAL) and falls back to an
     * AniList title lookup when the anime has no tracker. [preview.animeTitle] is that fallback.
     */
    private suspend fun aniSkipOpening(
        preview: StandaloneFeedScreenModel.HeroPreview,
        episodeNumber: Int,
        duration: Long,
    ): TimeStamp? {
        val api = AniSkipApi()
        val malIds = linkedSetOf<Int>()
        val tracks = runCatching { getTracks.await(preview.animeId) }.getOrNull().orEmpty()
        for (track in tracks) {
            val malId = when (val tracker = trackerManager.get(track.trackerId)) {
                is MyAnimeList -> track.remoteId
                is Anilist -> api.getMalIdFromAL(track.remoteId)
                else -> null
            } ?: continue
            if (malId > 0) malIds += malId.toInt()
        }
        for (malId in malIds) {
            api.getResult(malId, episodeNumber, duration)
                ?.firstOrNull { it.type in HERO_OPENING_LIKE_TYPES }
                ?.let { return it }
        }
        if (malIds.isEmpty() && preview.animeTitle.isNotBlank()) {
            logcat(LogPriority.DEBUG) {
                "Hero preview: no tracker for ${preview.animeId}, AniSkip by title '${preview.animeTitle}'"
            }
            val malId = api.findMalId(preview.animeTitle)
            if (malId > 0) {
                api.getResult(malId.toInt(), episodeNumber, duration)
                    ?.firstOrNull { it.type in HERO_OPENING_LIKE_TYPES }
                    ?.let { return it }
            }
        }
        return null
    }
}

private const val PLAYBACK_START_ADVANCE_SECONDS = 0.25
private const val PLAYBACK_START_TIMEOUT_MS = 30_000L
private const val HERO_INTRO_DURATION_TIMEOUT_MS = 15_000L
private const val HERO_INTRO_DURATION_POLL_MS = 250L

// The player's opening-like set: opening, mixed opening and recap. Endings (including mixed
// endings) are deliberately absent so the hero never auto-skips them.
private val HERO_OPENING_LIKE_TYPES = setOf(
    ChapterType.Opening,
    ChapterType.MixedOp,
    ChapterType.Recap,
)

// "Ep. 12", "Episode 12", "Ep12", "Cap 5", "Capítulo 5": the labels extensions expose when the
// numeric episode field is -1.
private val HERO_EPISODE_LABEL_REGEX = Regex(
    """(?i)\b(?:episode|episodio|cap[ií]tulo|chapter|cap|ch|ep)\.?\s*[#:]?\s*(\d{1,5})\b""",
)
