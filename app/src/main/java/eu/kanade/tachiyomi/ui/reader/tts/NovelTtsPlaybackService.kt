package eu.kanade.tachiyomi.ui.reader.tts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import eu.kanade.tachiyomi.R
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.aniyomi.AYMR
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Bound (optionally foreground) service that owns the device [TextToSpeech] engine for the novel
 * reader. The heavy lifting lives here so playback survives the WebView reloading a page, and so
 * the optional background mode can keep a notification with playback controls.
 *
 * With `allowBackground = false` no notification and no foreground state is ever used; the service
 * only exists while the reader is bound. With `true`, [play] promotes it to a foreground service
 * with a media-style notification (the manifest declares the service and its permissions).
 */
class NovelTtsPlaybackService : Service() {

    inner class LocalBinder : Binder() {
        val service: NovelTtsPlaybackService get() = this@NovelTtsPlaybackService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val queue = NovelTtsQueue()
    private var callbacks = WeakReference<Callbacks>(null)

    private var engine: TextToSpeech? = null
    private var engineRequest = 0
    private var enginePackage = ""
    private var initialized = false
    private var destroyed = false
    private var playWhenReady = false
    private var foregroundStarted = false

    private var paused = false
    private var playing = false
    private var allowBackground = false
    private var speed = 1f
    private var pitch = 1f
    private var voiceName = ""
    private var languageTag = ""
    private var configurationError: String? = null
    private var generation = 0
    private var activeUtterance: String? = null

    private var chapterKey = ""
    private var novelTitle = ""
    private var chapterTitle = ""

    val isPlaying: Boolean get() = initialized && playing && !paused
    val isPaused: Boolean get() = initialized && paused && queue.chunks.isNotEmpty()
    val hasActivePlayback: Boolean get() = queue.chunks.isNotEmpty() && (playing || paused)
    val currentParagraphIndex: Int get() = queue.paragraphIndex

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // Do not bind the system engine here: the reader configures the real engine right after
        // binding. Creating the default first caused a spurious "language unavailable" error on WSA
        // (Microsoft engine without an English voice) before HayaiTTS was selected.
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (queue.chunks.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_TOGGLE -> toggle()
            ACTION_PREVIOUS -> previousParagraph()
            ACTION_NEXT -> nextParagraph()
            ACTION_STOP -> stopPlayback()
        }
        return START_NOT_STICKY
    }

    private fun createEngine(packageName: String) {
        val request = ++engineRequest
        engine?.shutdown()
        engine = null
        initialized = false
        val listener = TextToSpeech.OnInitListener { status ->
            mainHandler.post {
                if (!destroyed && request == engineRequest) initializeEngine(status)
            }
        }
        engine = try {
            if (packageName.isBlank()) {
                TextToSpeech(applicationContext, listener)
            } else {
                TextToSpeech(applicationContext, listener, packageName)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not create the TTS engine", t)
            null
        }
        if (engine == null) {
            mainHandler.post { if (!destroyed && request == engineRequest) initializeEngine(TextToSpeech.ERROR) }
        }
    }

    private fun initializeEngine(status: Int) {
        if (destroyed) return
        initialized = status == TextToSpeech.SUCCESS
        if (!initialized) {
            reportError(stringResource(AYMR.strings.novel_tts_unavailable))
            return
        }
        engine?.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = withUtterance(utteranceId) {
                    callbacks.get()?.onParagraphChanged(queue.paragraphIndex)
                }

                override fun onDone(utteranceId: String?) = withUtterance(utteranceId, ::advance)

                @Deprecated("Deprecated by Android")
                override fun onError(utteranceId: String?) = withUtterance(utteranceId) {
                    reportError(stringResource(AYMR.strings.novel_tts_passage_error))
                }

                override fun onError(utteranceId: String?, errorCode: Int) = withUtterance(utteranceId) {
                    reportError(stringResource(AYMR.strings.novel_tts_engine_error, errorCode))
                }
            },
        )
        applyConfiguration()
        if (playWhenReady) {
            playWhenReady = false
            play()
        }
    }

    private fun withUtterance(id: String?, action: () -> Unit) {
        mainHandler.post {
            if (!destroyed && id != null && id == activeUtterance) action()
        }
    }

    fun attach(callbacks: Callbacks) {
        this.callbacks = WeakReference(callbacks)
        callbacks.onPlaybackChanged(isPlaying)
    }

    fun detach(callbacks: Callbacks) {
        if (this.callbacks.get() === callbacks) this.callbacks.clear()
    }

    fun configure(
        enginePackage: String,
        speed: Float,
        pitch: Float,
        voiceName: String,
        languageTag: String,
        allowBackground: Boolean,
    ) {
        val normalizedPackage = enginePackage.trim()
        val engineChanged = normalizedPackage != this.enginePackage
        this.enginePackage = normalizedPackage
        this.speed = speed.coerceIn(0.5f, 6f)
        this.pitch = pitch.coerceIn(0.5f, 6f)
        this.voiceName = voiceName
        this.languageTag = languageTag
        this.allowBackground = allowBackground
        if (engineChanged || engine == null) {
            // Recreating the engine means losing the current utterance; remember whether the user
            // was listening so playback resumes once the new engine reports ready.
            val resume = isPlaying
            playWhenReady = playWhenReady || resume
            playing = false
            paused = false
            stopEngine(clearNotification = true)
            createEngine(normalizedPackage)
        } else if (initialized) {
            val wasPlaying = isPlaying
            applyConfiguration()
            if (wasPlaying) {
                configurationError?.let(::reportError)
                if (configurationError == null) {
                    // setLanguage/voice on most engines invalidates the utterance that is already
                    // being synthesized. Re-speak the current chunk so the new voice is heard now
                    // instead of after a manual pause/engine switch.
                    engine?.stop()
                    speakCurrent(flush = true)
                }
            }
        }
    }

    fun setChapter(chapterKey: String, novelTitle: String, chapterTitle: String) {
        if (this.chapterKey != chapterKey) {
            stopPlayback()
            queue.update(chapterKey, emptyList(), TextToSpeech.getMaxSpeechInputLength() - 100)
        }
        this.chapterKey = chapterKey
        this.novelTitle = novelTitle
        this.chapterTitle = chapterTitle
    }

    fun setParagraphs(paragraphs: List<String>, startParagraph: Int?) {
        if (!queue.update(chapterKey, paragraphs, TextToSpeech.getMaxSpeechInputLength() - 100, startParagraph)) return
        stopEngine(clearNotification = true)
        playing = false
        paused = false
    }

    fun replaceParagraphs(paragraphs: List<String>, startParagraph: Int) {
        val resume = isPlaying
        val remainPaused = paused
        setParagraphs(paragraphs, startParagraph)
        when {
            resume -> play()
            remainPaused && queue.chunks.isNotEmpty() -> paused = true
        }
    }

    fun toggle() {
        if (isPlaying) pause() else play()
    }

    fun play() {
        val tts = engine
        if (tts == null || !initialized) {
            playWhenReady = true
            return
        }
        if (queue.chunks.isEmpty()) return reportError(stringResource(AYMR.strings.novel_tts_no_text))
        configurationError?.let { return reportError(it) }
        queue.restartIfCompleted()
        paused = false
        playing = true
        if (allowBackground) startForegroundPlayback()
        speakCurrent(flush = true)
        if (isPlaying) callbacks.get()?.onPlaybackChanged(true)
    }

    fun pause() {
        playWhenReady = false
        invalidate()
        engine?.stop()
        paused = true
        playing = false
        callbacks.get()?.onPlaybackChanged(false)
        if (allowBackground && foregroundStarted) {
            // Keep the media notification so the user can resume; a paused FGS is still valid.
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIFICATION_ID, notification())
        }
    }

    fun nextParagraph() = seekParagraph(1)

    fun previousParagraph() = seekParagraph(-1)

    fun stopPlayback() {
        playWhenReady = false
        paused = false
        playing = false
        stopEngine(clearNotification = true)
        callbacks.get()?.onPlaybackChanged(false)
        callbacks.get()?.onHighlightCleared()
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        engineRequest++
        callbacks.clear()
        mainHandler.removeCallbacksAndMessages(null)
        stopPlayback()
        engine?.shutdown()
        engine = null
        super.onDestroy()
    }

    private fun seekParagraph(delta: Int) {
        val target = queue.seekParagraph(delta) ?: return
        if (isPlaying) speakCurrent(flush = true) else callbacks.get()?.onParagraphChanged(target)
    }

    private fun advance() {
        if (paused) return
        queue.advance()
        if (queue.current != null) {
            // Do not flush: some engines click/pop when the queue is cleared between utterances.
            speakCurrent(flush = false)
        } else {
            playing = false
            stopEngine(clearNotification = true)
            callbacks.get()?.onPlaybackChanged(false)
            callbacks.get()?.onHighlightCleared()
            callbacks.get()?.onChapterCompleted()
            stopSelf()
        }
    }

    private fun speakCurrent(flush: Boolean) {
        val chunk = queue.current ?: return
        val tts = engine ?: return reportError(stringResource(AYMR.strings.novel_tts_unavailable))
        generation += 1
        activeUtterance = "extyomi-tts-$generation-${queue.position}"
        val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        if (tts.speak(chunk.text, queueMode, Bundle(), activeUtterance) == TextToSpeech.ERROR) {
            reportError(stringResource(AYMR.strings.novel_tts_passage_error))
            return
        }
        if (allowBackground && foregroundStarted) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification())
        }
    }

    private fun stopEngine(clearNotification: Boolean) {
        invalidate()
        engine?.stop()
        if (clearNotification) removeForeground()
    }

    private fun invalidate() {
        generation += 1
        activeUtterance = null
    }

    private fun startForegroundPlayback() {
        if (foregroundStarted) return
        runCatching { startService(Intent(this, NovelTtsPlaybackService::class.java)) }
            .onFailure { Log.w(TAG, "Could not keep the TTS service started", it) }
        try {
            startForeground(NOTIFICATION_ID, notification())
            foregroundStarted = true
        } catch (t: Throwable) {
            // A missing manifest declaration/foreground type must not crash playback; the service
            // then keeps running while the reader is bound and the notification is simply skipped.
            Log.w(TAG, "Could not promote the TTS service to foreground", t)
        }
    }

    private fun removeForeground() {
        if (!foregroundStarted) return
        foregroundStarted = false
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun applyConfiguration(retry: Int = 0) {
        val tts = engine ?: return
        configurationError = null
        tts.setSpeechRate(speed)
        tts.setPitch(pitch)
        val requestedLocale = languageTag
            .takeIf(String::isNotBlank)
            ?.let { runCatching { Locale.forLanguageTag(it) }.getOrNull() }
            ?.takeIf { it.language.isNotBlank() }
            ?: Locale.getDefault()

        fun voicesNow(): List<android.speech.tts.Voice> =
            runCatching { tts.voices?.toList().orEmpty() }.getOrDefault(emptyList())

        fun voiceForRequestedLanguage(voices: List<android.speech.tts.Voice>) =
            voices.firstOrNull { voice ->
                voice.name == voiceName && voice.locale.language.equals(requestedLocale.language, true)
            } ?: voices.firstOrNull { voice ->
                voice.locale.language.equals(requestedLocale.language, true)
            }

        // HayaiTTS (and some sherpa engines) expose voices but report LANG_MISSING_DATA from
        // setLanguage(). Select a real installed voice first; only report an error when there is
        // no voice for the language and setLanguage also fails.
        val installedVoice = voiceForRequestedLanguage(voicesNow())
        if (installedVoice != null) {
            runCatching { tts.voice = installedVoice }
            return
        }
        if (tts.setLanguage(requestedLocale) < TextToSpeech.LANG_AVAILABLE) {
            val afterLanguageChange = voiceForRequestedLanguage(voicesNow())
            if (afterLanguageChange != null) {
                runCatching { tts.voice = afterLanguageChange }
                return
            }
            // Some engines (notably WSA's Microsoft engine) answer LANG_MISSING_DATA even for the
            // locale of a voice they actually ship. Use that voice instead of failing playback.
            val fallbackVoice = voicesNow().firstOrNull()
            if (fallbackVoice != null) {
                runCatching { tts.voice = fallbackVoice }
                return
            }
            val fallback = Locale.getDefault()
            if (tts.setLanguage(fallback) < TextToSpeech.LANG_AVAILABLE) {
                if (retry < MAX_VOICE_RETRIES) {
                    mainHandler.postDelayed(
                        {
                            if (!destroyed && initialized && engine === tts) {
                                applyConfiguration(retry + 1)
                            }
                        },
                        VOICE_RETRY_DELAY_MS,
                    )
                    return
                }
                configurationError = stringResource(
                    AYMR.strings.novel_tts_language_unavailable,
                    requestedLocale.displayName,
                )
                return
            }
        }
        val preferredVoice = tts.voices?.firstOrNull { it.name == voiceName }
        if (preferredVoice != null) {
            runCatching { tts.voice = preferredVoice }
        }
    }

    private fun reportError(message: String) {
        playWhenReady = false
        playing = false
        paused = queue.current != null
        stopEngine(clearNotification = true)
        callbacks.get()?.onPlaybackChanged(false)
        callbacks.get()?.onHighlightCleared()
        callbacks.get()?.onError(message)
        stopSelf()
    }

    private fun notification(): android.app.Notification {
        val stateLabel = stringResource(
            if (isPlaying) AYMR.strings.novel_tts_play else AYMR.strings.novel_tts_pause,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_play_arrow_24dp)
            .setContentTitle(novelTitle.ifBlank { stringResource(AYMR.strings.novel_tts_title) })
            .setContentText(
                stringResource(
                    AYMR.strings.novel_tts_status,
                    stateLabel,
                    queue.paragraphIndex + 1,
                ),
            )
            .setContentIntent(contentIntent())
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_skip_previous_24dp,
                stringResource(AYMR.strings.novel_tts_previous),
                serviceAction(ACTION_PREVIOUS, 1),
            )
            .addAction(
                if (isPlaying) R.drawable.ic_pause_24dp else R.drawable.ic_play_arrow_24dp,
                stringResource(if (isPlaying) AYMR.strings.novel_tts_pause else AYMR.strings.novel_tts_play),
                serviceAction(ACTION_TOGGLE, 2),
            )
            .addAction(
                R.drawable.ic_skip_next_24dp,
                stringResource(AYMR.strings.novel_tts_next),
                serviceAction(ACTION_NEXT, 3),
            )
            .addAction(
                R.drawable.ic_close_24dp,
                stringResource(AYMR.strings.novel_tts_stop),
                serviceAction(ACTION_STOP, 4),
            )
        if (chapterTitle.isNotBlank()) builder.setSubText(chapterTitle)
        return builder.build()
    }

    private fun serviceAction(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, NovelTtsPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun contentIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    stringResource(AYMR.strings.novel_tts_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = stringResource(AYMR.strings.novel_tts_channel_description)
                },
            )
        }
    }

    interface Callbacks {
        fun onParagraphChanged(index: Int)
        fun onHighlightCleared()
        fun onPlaybackChanged(playing: Boolean)
        fun onChapterCompleted()
        fun onError(message: String)
    }

    private companion object {
        const val TAG = "NovelTtsService"
        const val CHANNEL_ID = "extyomi_novel_tts"
        const val NOTIFICATION_ID = 7104
        const val ACTION_TOGGLE = "eu.kanade.tachiyomi.novel.tts.TOGGLE"
        const val ACTION_PREVIOUS = "eu.kanade.tachiyomi.novel.tts.PREVIOUS"
        const val ACTION_NEXT = "eu.kanade.tachiyomi.novel.tts.NEXT"
        const val ACTION_STOP = "eu.kanade.tachiyomi.novel.tts.STOP"
        const val MAX_VOICE_RETRIES = 6
        const val VOICE_RETRY_DELAY_MS = 300L
    }
}
