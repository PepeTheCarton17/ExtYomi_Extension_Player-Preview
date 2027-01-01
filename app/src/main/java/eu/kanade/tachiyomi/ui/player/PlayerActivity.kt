/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * Code is a mix between PlayerActivity from mpvKt and the former
 * PlayerActivity from Aniyomi.
 */

package eu.kanade.tachiyomi.ui.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Rational
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.withStarted
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import aniyomi.core.common.torrent.TorrentPreferences
import aniyomi.core.common.torrent.TorrentServerApi
import aniyomi.core.common.torrent.TorrentServerUtils
import com.hippo.unifile.UniFile
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.serialize
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.data.torrent.service.TorrentServerService
import eu.kanade.tachiyomi.databinding.PlayerLayoutBinding
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.source.anime.ExternalVideoSource
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.home.HeroPreviewRegistry
import eu.kanade.tachiyomi.ui.player.cache.VideoCacheProxy
import eu.kanade.tachiyomi.ui.player.carousel.CarouselLauncher
import eu.kanade.tachiyomi.ui.player.carousel.CarouselOverlayHost
import eu.kanade.tachiyomi.ui.player.controls.PlayerControls
import eu.kanade.tachiyomi.ui.player.external.ExternalPlayback
import eu.kanade.tachiyomi.ui.player.network.NetworkStreamRequest
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.transcode.Av1PlaybackProbe
import eu.kanade.tachiyomi.ui.player.transcode.Av1ProbeResult
import eu.kanade.tachiyomi.ui.player.transcode.Av1TranscodeSession
import eu.kanade.tachiyomi.ui.player.transcode.DeviceAv1Support
import eu.kanade.tachiyomi.ui.player.utils.AniSkipResult
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.ui.player.utils.DownloadSegmentStamps
import eu.kanade.tachiyomi.ui.player.utils.episodeDurationSecondsFromMillis
import eu.kanade.tachiyomi.ui.reader.viewer.text.NovelFontStore
import eu.kanade.tachiyomi.ui.watchparty.player.PlayerWatchParty
import eu.kanade.tachiyomi.util.system.DeviceCapabilities
import eu.kanade.tachiyomi.util.system.powerManager
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.app.di.appGraph
import okhttp3.Headers
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.launchUI
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.custombuttons.model.CustomButton
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.ensureDirectory
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.tail.TLMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class PlayerActivity : BaseActivity() {
    private val viewModel by viewModels<PlayerViewModel>(factoryProducer = { PlayerViewModelProviderFactory(this) })
    private val binding by lazy { PlayerLayoutBinding.inflate(layoutInflater) }
    private val playerObserver by lazy { PlayerObserver(this) }
    val player by lazy { binding.player }
    val windowInsetsController by lazy { WindowCompat.getInsetsController(window, window.decorView) }
    val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    private var mediaSession: MediaSession? = null

    /** Second (in ms) the hero preview was at when the player opened; used once. */
    private var requestedStartPositionMs: Long? = null

    /** This instance was opened by another app with a shared video URL. */
    private var externalPlayback = false
    private var externalReturnResult = false
    private var externalResultSent = false
    private var resumeCarouselOnResume = false

    @Volatile
    private var currentPlaybackId = 0

    // Playback id whose file mpv actually started opening; errors/eof from an earlier file that
    // arrive after handing over the next quality are ignored instead of killing the new one.
    @Volatile
    private var currentFileStartedPlaybackId = -1

    // FIFO of playback ids handed to mpv with loadfile. START_FILE events are matched in order so
    // a queued event from the previous file can never be attributed to the new quality.
    private val playbackHandoffLock = Any()
    private val playbackHandoffIds = ArrayDeque<Int>()
    private val playbackPaths = HashMap<Int, String>()

    // Serializes the native loadfile calls with the FIFO order above. Deliberately separate from
    // playbackHandoffLock: MPV.command is a synchronous native call, and event() on the UI thread
    // must never wait for it while handling START_FILE/FILE_LOADED.
    private val playbackCommandLock = Any()

    @Volatile
    private var currentMpvPlaybackId = -1

    // Async work tied to the file currently handed to mpv. Cancelled as soon as another file is
    // handed over so a slow quality/AniSkip response can never merge stale chapters afterwards.
    @Volatile
    private var fileLoadedJob: Job? = null

    @Volatile
    private var aniSkipJob: Job? = null

    @Volatile
    private var chaptersReadyPlaybackId = -1

    @Volatile
    private var aniSkipRequestedPlaybackId = -1

    @Volatile
    private var aniSkipUsedPlayerDuration = false

    @Volatile
    private var aniSkipRequestGeneration = 0L

    private val networkHelper: NetworkHelper = Injekt.get()
    private val av1PlaybackProbe by lazy { Av1PlaybackProbe(networkHelper.client) }

    // Main-thread scope for live conversion work; setVideo may be called from an IO coroutine, so
    // lifecycleScope (which registers a lifecycle observer) must not be touched from there.
    private val transcodeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Live AV1 conversion state. The offset is where the episode's current local stream starts;
    // mpv positions are relative to it and must be offset when reported as episode positions.
    @Volatile
    private var transcodeJob: Job? = null

    @Volatile
    private var transcodeSession: Av1TranscodeSession? = null

    @Volatile
    private var transcodeSource: TranscodeSource? = null

    @Volatile
    private var transcodeStartOffsetMs = 0L

    // loadfile commands wait until the SurfaceView has a surface: mpv's MediaCodec decoder fails
    // with "Both surface and native_window are NULL" if a file is opened before the surface exists.
    private val pendingMpvCommands = ArrayDeque<Array<String>>()
    private val pendingMpvCommandsLock = Any()

    /** Server an extension started for the video currently playing, stopped on the next video. */
    private var httpServer: HttpServer? = null
    private val gesturePreferences: GesturePreferences by lazy { viewModel.gesturePreferences }
    private val playerPreferences: PlayerPreferences by lazy { viewModel.playerPreferences }
    private val audioPreferences: AudioPreferences = Injekt.get()
    private val advancedPlayerPreferences: AdvancedPlayerPreferences = Injekt.get()
    private val networkPreferences: NetworkPreferences = Injekt.get()
    private val storageManager: StorageManager = Injekt.get()
    private val torrentServerApi: TorrentServerApi = Injekt.get()
    private val torrentServerUtils: TorrentServerUtils = Injekt.get()
    private val torrentPreferences: TorrentPreferences = Injekt.get()
    private val downloadSegmentStamps: DownloadSegmentStamps by lazy {
        DownloadSegmentStamps(this, Injekt.get())
    }

    private val preferenceStore: PreferenceStore = Injekt.get()
    private val castManagerState by lazy { mutableStateOf(CastManager(this, preferenceStore)) }
    val castManager: CastManager get() = castManagerState.value

    private var audioFocusRequest: AudioFocusRequestCompat? = null
    private var restoreAudioFocus: () -> Unit = {}

    private var pipRect: Rect? = null
    private var isInPipMode by mutableStateOf(false)
    val isPipSupportedAndEnabled by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            playerPreferences.enablePip().get()
    }

    private var pipReceiver: BroadcastReceiver? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        var initialized = false
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                viewModel.pause()
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    companion object {
        private const val WINDOW_CHANGE_MILLIS = 1_500L

        fun newIntent(
            context: Context,
            animeId: Long?,
            episodeId: Long?,
            hostList: List<Hoster>? = null,
            hostIndex: Int? = null,
            vidIndex: Int? = null,
            position: Long? = null,
        ): Intent {
            return Intent(context, PlayerActivity::class.java).apply {
                putExtra("animeId", animeId)
                putExtra("episodeId", episodeId)
                hostIndex?.let { putExtra("hostIndex", it) }
                vidIndex?.let { putExtra("vidIndex", it) }
                hostList?.let { putExtra("hostList", it.serialize()) }
                position?.let { putExtra("position", it) }
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        fun newStreamIntent(
            context: Context,
            request: NetworkStreamRequest,
        ): Intent {
            return Intent(context, PlayerActivity::class.java).apply {
                putExtra(NetworkStreamRequest.EXTRA_KEY, Json.encodeToString(request))
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        /** Plays [queue], pairs of anime and episode ids, one after another. */
        internal fun newQueueIntent(context: Context, queue: List<Pair<Long, Long>>): Intent {
            val (animeId, episodeId) = queue.first()
            return newIntent(context, animeId, episodeId)
                .putExtra(PLAYBACK_QUEUE, queue.flatMap { (title, item) -> listOf(title, item) }.toLongArray())
        }

        private const val PLAYBACK_QUEUE = "playback_queue"
        internal const val MPV_DIR = MpvEnvironment.MPV_DIR
        private const val MPV_SCRIPTS_DIR = "scripts"

        /**
         * True while a player instance exists, in the foreground or in PiP. libmpv is a single
         * process-wide instance, so the Home hero preview only plays when this is false.
         */
        @Volatile
        var playerRunning = false
            private set

        // In a source-fallback session, mpv reporting eof within this many seconds of the (claimed) end
        // while the episode is still "loading" means the stream never really played — advance sources.
        private const val FALLBACK_END_TOLERANCE_SECONDS = 5f
        private const val CAROUSEL_VIDEO_ASPECT = 9f / 16f
        private const val LARGE_WINDOW_MIN_WIDTH_DP = 600f
        private const val AV1_PROBE_TIMEOUT_MS = 6_500L
        private const val AV1_TRANSCODE_START_TIMEOUT_MS = 20_000L
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        val networkStreamPayload = intent.getStringExtra(NetworkStreamRequest.EXTRA_KEY)
        if (networkStreamPayload != null) {
            val request = runCatching {
                Json.decodeFromString<NetworkStreamRequest>(networkStreamPayload)
            }.getOrElse { error ->
                logcat(LogPriority.ERROR, error) { "Failed to parse network stream payload" }
                toast(MR.strings.internal_error)
                null
            }
            intent.removeExtra(NetworkStreamRequest.EXTRA_KEY)
            setIntent(intent)
            if (request != null) {
                if (appGraph.watchPartyManager.mayOpen(request)) {
                    handleNetworkStreamIntent(request)
                } else {
                    refuseToOpen()
                }
            }
            return
        }

        // Another app (Aniyomi and its forks, a browser, a file manager) shared a video. Turn it
        // into a hidden Anime+Episode pair first, so the normal player path keeps History,
        // subtitles and downloads working.
        val external = ExternalPlayback.fromIntent(intent)
        if (external != null) {
            externalPlayback = true
            externalReturnResult = external.returnResult
            lifecycleScope.launch {
                val prepared = ExternalPlayback.prepare(external)
                if (prepared == null) {
                    externalPlayback = false
                    toast("No se pudo abrir el video externo")
                    finish()
                    return@launch
                }
                if (isFinishing || isDestroyed) return@launch
                intent.putExtra("animeId", prepared.animeId)
                intent.putExtra("episodeId", prepared.episodeId)
                prepared.positionMs?.let { intent.putExtra("position", it) }
                setIntent(intent)
                handlePlayerIntent(intent)
            }
            return
        }

        handlePlayerIntent(intent)
    }

    /** The host of the watch party keeps everyone on what the room watches. */
    private fun refuseToOpen() {
        toast(TLMR.strings.watch_party_only_host_chooses)
        if (viewModel.currentEpisode.value == null) finish()
    }

    private fun handlePlayerIntent(intent: Intent) {
        val animeId = intent.extras?.getLong("animeId") ?: -1
        val episodeId = intent.extras?.getLong("episodeId") ?: -1
        val hostList = intent.extras?.getString("hostList") ?: ""
        val hostIndex = intent.extras?.getInt("hostIndex") ?: -1
        val vidIndex = intent.extras?.getInt("vidIndex") ?: -1
        val queue = intent.getLongArrayExtra(PLAYBACK_QUEUE)
            ?.asList()?.chunked(2)?.mapNotNull { pair -> if (pair.size == 2) pair[0] to pair[1] else null }
            .orEmpty()
        val carouselSourceId = intent.getLongExtra(CarouselLauncher.EXTRA_CAROUSEL_SOURCE_ID, -1L)
        val carouselEntryAnimeId = intent.getLongExtra(CarouselLauncher.EXTRA_CAROUSEL_ENTRY_ANIME_ID, -1L)
        if (carouselSourceId != -1L) {
            // Apply carousel orientation as soon as the intent arrives, not only after the first
            // video reaches fileLoaded (loading/error screens must not stay landscape).
            applyCarouselOrientation()
        }
        // A hero preview hands off the exact second it was showing.
        requestedStartPositionMs = intent.extras?.getLong("position", -1L)?.takeIf { it >= 0 }

        // A normal episode intent arriving while the carousel is active must leave carousel mode
        // first so the loop/overlay does not leak into classic playback.
        val leavingCarousel = carouselSourceId == -1L && viewModel.isCarouselMode.value
        if (leavingCarousel) {
            viewModel.saveCurrentEpisodeWatchingProgress()
            viewModel.stopCarousel()
            setupPlayerOrientation()
        }

        // Direct carousel launch from the Sources entry: no local anime/episode IDs yet.
        if (carouselSourceId != -1L &&
            (carouselEntryAnimeId == -1L || animeId == -1L || episodeId == -1L)
        ) {
            lifecycleScope.launch {
                if (!appGraph.watchPartyManager.mayOpen(animeId, episodeId)) {
                    refuseToOpen()
                    return@launch
                }
                viewModel.saveCurrentEpisodeWatchingProgress()
                lifecycleScope.launchNonCancellable {
                    viewModel.startCarousel(carouselSourceId)
                }
            }
            return
        }

        if (animeId == -1L || episodeId == -1L) {
            finish()
            return
        }
        NotificationReceiver.dismissNotification(
            this,
            animeId.hashCode(),
            Notifications.ID_NEW_EPISODES,
        )
        val asksForMore = hostList.isNotEmpty() || intent.hasExtra(PLAYBACK_QUEUE)
        if (!asksForMore && appGraph.watchPartyManager.isOpenInPlayer(episodeId)) return
        setIntent(intent)

        lifecycleScope.launch {
            if (!appGraph.watchPartyManager.mayOpen(animeId, episodeId)) {
                refuseToOpen()
                return@launch
            }
            if (!leavingCarousel) {
                viewModel.saveCurrentEpisodeWatchingProgress()
            }
            lifecycleScope.launchNonCancellable {
                viewModel.updateIsLoadingEpisode(true)
                viewModel.updateIsLoadingHosters(true)

                val initResult = viewModel.init(animeId, episodeId, hostList, hostIndex, vidIndex, queue)
                val initSucceeded = initResult.second.getOrDefault(false)
                if (!initSucceeded) {
                    val exception = initResult.second.exceptionOrNull() ?: IllegalStateException(
                        "Unknown error",
                    )
                    withUIContext {
                        setInitialEpisodeError(exception)
                    }
                } else if (carouselSourceId != -1L && carouselEntryAnimeId != -1L) {
                    viewModel.startCarouselEntry(animeId, episodeId, carouselSourceId)
                }

                viewModel.updateIsLoadingHosters(false)

                lifecycleScope.launch {
                    viewModel.loadHosters(
                        source = viewModel.currentSource.value!!,
                        hosterList = initResult.first.hosterList ?: emptyList(),
                        hosterIndex = initResult.first.videoIndex.first,
                        videoIndex = initResult.first.videoIndex.second,
                    )
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        registerSecureActivity(this)
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContentView(binding.root)

        // Install this before mpv initializes so a native-load failure is visible instead of
        // closing the activity silently.
        Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
            runOnUiThread {
                // Exceptions like NullPointerException have no message; never show an empty toast.
                toast(throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName)
            }
            logcat(LogPriority.ERROR, throwable)
            finish()
        }

        // The hero preview may still own the global libmpv instance if the player was opened from
        // a notification or another entry point; free it before creating ours.
        HeroPreviewRegistry.releaseCurrent()
        setupPlayerMPV()
        setupPlayerAudio()
        setupMediaSession()
        if (intent.getLongExtra(CarouselLauncher.EXTRA_CAROUSEL_SOURCE_ID, -1L) != -1L) {
            applyCarouselOrientation()
        } else {
            setupPlayerOrientation()
        }
        playerRunning = true

        lifecycleScope.launch {
            PlayerWatchParty(
                viewModel,
                appGraph.watchPartyManager,
                appGraph.partyEntries,
                isOnScreen = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
                isChangingWindow = { SystemClock.elapsedRealtime() - windowChangedAt < WINDOW_CHANGE_MILLIS },
            ).attach()
        }
        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_RESUME) onWindowChanging()
            },
        )
        lifecycleScope.launch {
            appGraph.watchPartyManager.episodeChanges.collectLatest { episode ->
                lifecycle.withStarted {
                    // The room may have moved on, or be over, by the time this is on screen again.
                    if (appGraph.watchPartyManager.isStillWanted(episode)) {
                        onNewIntent(newIntent(this@PlayerActivity, episode.animeId, episode.episodeId))
                    }
                }
            }
        }
        lifecycleScope.launch {
            appGraph.watchPartyManager.hostVideoChanges.collectLatest { request ->
                lifecycle.withStarted {
                    if (appGraph.watchPartyManager.isStillWanted(request)) handleNetworkStreamIntent(request)
                }
            }
        }

        viewModel.eventFlow
            .onEach { event ->
                when (event) {
                    is PlayerViewModel.Event.SavedImage -> {
                        onSaveImageResult(event.result)
                    }
                    is PlayerViewModel.Event.ShareImage -> {
                        onShareImageResult(event.uri, event.seconds)
                    }
                    is PlayerViewModel.Event.SetArtResult -> {
                        onSetAsArtResult(event.result, event.artType)
                    }
                    is PlayerViewModel.Event.ChangeQueueTitle -> {
                        if (viewModel.isLoadingEpisode.value) return@onEach
                        viewModel.sheetShown.update { _ -> Sheets.None }
                        viewModel.panelShown.update { _ -> Panels.None }
                        viewModel.pause()
                        viewModel.isLoading.update { _ -> true }
                        resetFilePlaybackJobs()
                        viewModel.resetState()
                        viewModel.cancelHosterVideoLinksJob()
                        onNewIntent(
                            newIntent(this@PlayerActivity, event.animeId, event.episodeId)
                                .putExtra(PLAYBACK_QUEUE, intent.getLongArrayExtra(PLAYBACK_QUEUE)),
                        )
                    }
                }
            }
            .launchIn(lifecycleScope)

        binding.controls.setContent {
            TachiyomiTheme {
                val carouselMode by viewModel.isCarouselMode.collectAsState()
                Box(Modifier.fillMaxSize()) {
                    PlayerControls(
                        viewModel = viewModel,
                        castManager = castManager,
                        onBackPress = {
                            if (isPipSupportedAndEnabled &&
                                player.paused == false &&
                                playerPreferences.pipOnExit().get()
                            ) {
                                enterPictureInPictureMode(createPipParams())
                            } else {
                                finish()
                            }
                        },
                        modifier = Modifier.onGloballyPositioned {
                            pipRect = run {
                                val boundsInWindow = it.boundsInWindow()
                                Rect(
                                    boundsInWindow.left.toInt(),
                                    boundsInWindow.top.toInt(),
                                    boundsInWindow.right.toInt(),
                                    boundsInWindow.bottom.toInt(),
                                )
                            }
                        },
                        carouselMode = carouselMode,
                    )
                    if (carouselMode && !isInPipMode) {
                        CarouselOverlayHost(
                            viewModel = viewModel,
                            activity = this@PlayerActivity,
                            onBack = { onBackPressedDispatcher.onBackPressed() },
                            onSwitchToClassic = {
                                binding.player.translationY = 0f
                                viewModel.stopCarousel()
                                applyCarouselSystemBars(false)
                                applyCarouselVideoBounds(false)
                                setupPlayerOrientation()
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        viewModel.isCarouselMode
            .drop(1)
            .onEach { carouselMode ->
                applyCarouselSystemBars(carouselMode)
                applyCarouselVideoBounds(carouselMode)
            }
            .launchIn(lifecycleScope)

        // Cast -->
        // The settings can be opened while the player floats in picture-in-picture.
        playerPreferences.castBackend().changes()
            .distinctUntilChanged()
            .drop(1)
            .onEach {
                castManager.release()
                viewModel.isCasting.value = false
                castManagerState.value = CastManager(this, preferenceStore)
            }
            .launchIn(lifecycleScope)

        snapshotFlow { castManager }
            .flatMapLatest { it.castState }
            .onEach { viewModel.isCasting.value = it == CastManager.CastState.CONNECTED }
            .launchIn(lifecycleScope)
        // <-- Cast

        val savedState = savedInstanceState
        val savedQueue = savedState?.getLongArray(PLAYBACK_QUEUE)
        val playbackIntent = if (savedState != null && savedQueue != null) {
            newIntent(this, savedState.getLong("animeId"), savedState.getLong("episodeId"))
                .putExtra(PLAYBACK_QUEUE, savedQueue)
        } else {
            intent
        }
        onNewIntent(playbackIntent)
    }

    override fun finish() {
        sendExternalResult()
        super.finish()
    }

    /**
     * Aniyomi expects position/duration back from its external player. Send them before the
     * activity disappears, whether the user backed out or playback completed.
     */
    private fun sendExternalResult() {
        if (!externalPlayback || !externalReturnResult || externalResultSent) return
        externalResultSent = true
        val position = currentEpisodePositionSeconds()?.coerceAtLeast(0f)?.toLong() ?: 0L
        val knownDuration = currentEpisodeDurationSeconds()
            ?: viewModel.effectiveDurationSeconds().takeIf { it > 0f }
        val duration = knownDuration?.coerceAtLeast(0f)?.toLong() ?: 0L
        val ended = duration > 0 && position >= duration - 2
        setResult(
            RESULT_OK,
            Intent().apply {
                putExtra("end_by", if (ended) "playback_completion" else "")
                putExtra("position", position)
                putExtra("duration", duration)
                putExtra("extra_position", position)
                putExtra("extra_duration", duration)
            },
        )
    }

    override fun onDestroy() {
        if (viewModel.isCarouselMode.value) {
            viewModel.onCarouselHostPaused()
        }
        binding.player.translationY = 0f
        sendExternalResult()
        player.isExiting = true
        stopTranscode()
        transcodeScope.cancel()
        player.onSurfaceAvailable = null
        synchronized(pendingMpvCommandsLock) { pendingMpvCommands.clear() }

        audioFocusRequest?.let {
            AudioManagerCompat.abandonAudioFocusRequest(audioManager, it)
        }
        audioFocusRequest = null

        mediaSession?.let {
            it.isActive = false
            it.release()
        }

        if (noisyReceiver.initialized) {
            unregisterReceiver(noisyReceiver)
            noisyReceiver.initialized = false
        }

        MPVLib.removeLogObserver(playerObserver)
        MPVLib.removeObserver(playerObserver)
        // Clears MpvEnvironment's owner too, so the Home hero preview can initialize after this.
        MpvEnvironment.releaseIfOwner(player)
        httpServer?.stop()
        httpServer = null
        viewModel.stopHttpServer()
        castManager.cleanup()
        // Only now is libmpv free for another surface, such as the Home hero preview.
        playerRunning = false

        super.onDestroy()
    }

    override fun onPause() {
        if (viewModel.isCarouselMode.value) {
            viewModel.onCarouselHostPaused()
            if (!isInPictureInPictureMode) {
                resumeCarouselOnResume = !viewModel.paused.value
            }
        }
        viewModel.saveCurrentEpisodeWatchingProgress()

        if (isInPictureInPictureMode) {
            super.onPause()
            return
        }

        player.isExiting = true
        viewModel.suspendStallWatchdog()
        if (isFinishing) {
            viewModel.deletePendingEpisodes()
            MPVLib.command(arrayOf("stop"))
        } else {
            viewModel.pause()
        }

        super.onPause()
    }

    override fun onStop() {
        window.attributes.screenBrightness.let {
            if (playerPreferences.rememberPlayerBrightness().get() && it != -1f) {
                playerPreferences.playerBrightnessValue().set(it)
            }
        }

        if (isInPictureInPictureMode && powerManager.isInteractive) {
            viewModel.deletePendingEpisodes()
        }

        super.onStop()
    }

    override fun onUserLeaveHint() {
        if (isPipSupportedAndEnabled && player.paused == false && playerPreferences.pipOnExit().get()) {
            enterPictureInPictureMode()
        }
        super.onUserLeaveHint()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (viewModel.isCarouselMode.value) {
            val carousel = viewModel.carouselState.value
            if (carousel.profileVisible) {
                viewModel.onCarouselProfileClose()
                return
            }
            if (carousel.search.visible) {
                viewModel.onCarouselSearchClose()
                return
            }
        }
        if (isPipSupportedAndEnabled && player.paused == false && playerPreferences.pipOnExit().get()) {
            if (viewModel.sheetShown.value == Sheets.None &&
                viewModel.panelShown.value == Panels.None &&
                viewModel.dialogShown.value == Dialogs.None
            ) {
                enterPictureInPictureMode()
            }
        } else {
            super.onBackPressed()
        }
    }

    override fun onStart() {
        super.onStart()
        setPictureInPictureParams(createPipParams())
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        val carouselLaunch = intent.getLongExtra(CarouselLauncher.EXTRA_CAROUSEL_SOURCE_ID, -1L) != -1L
        applyCarouselSystemBars(viewModel.isCarouselMode.value || carouselLaunch)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = if (playerPreferences.playerFullscreen().get()) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }
        }

        if (playerPreferences.rememberPlayerBrightness().get()) {
            playerPreferences.playerBrightnessValue().get().let {
                if (it != -1f) viewModel.changeBrightnessTo(it)
            }
        }

        castManager.apply {
            registerSessionListener()
            if (castState.value == CastManager.CastState.CONNECTED) {
                updateCastState(CastManager.CastState.CONNECTED)
            }
        }
    }

    private fun executeMPVCommand(commands: Array<String>) {
        if (!player.isExiting) {
            MPVLib.command(commands)
        }
    }

    private fun setupPlayerMPV() {
        val mpvDir = MpvEnvironment.prepare(applicationContext, advancedPlayerPreferences, storageManager)

        logcat(LogPriority.INFO) { "Initializing mpv for $packageName in ${mpvDir.filePath}" }
        try {
            MpvEnvironment.start(
                view = player,
                context = applicationContext,
                configDir = mpvDir,
                verboseLogging = networkPreferences.verboseLogging().get(),
                // The player always takes the engine over from a preview that is still holding it.
                force = true,
            )
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "mpv initialization failed" }
            throw e
        }
        MPVLib.addLogObserver(playerObserver)
        MPVLib.addObserver(playerObserver)
        player.onSurfaceAvailable = { flushPendingMpvCommands() }
        flushPendingMpvCommands()
        copyFontsDirectory(mpvDir)
    }

    private fun copyFontsDirectory(mpvDir: UniFile) {
        // TODO: I think this is a bad hack.
        //  We need to find a way to let MPV directly access our fonts directory.
        CoroutineScope(Dispatchers.IO).launchIO {
            try {
                val fontsDirectory = MpvEnvironment.fontsDirectory(mpvDir)

                val legacyFiles = runCatching {
                    storageManager.getFontsDirectory()?.listFiles()?.toList().orEmpty()
                }.onFailure {
                    logcat(LogPriority.WARN, it) { "Failed to list mpv-config fonts" }
                }.getOrDefault(emptyList())
                val storedFiles = runCatching {
                    NovelFontStore(applicationContext).storedFontFiles()
                }.onFailure {
                    logcat(LogPriority.WARN, it) { "Failed to list stored fonts" }
                }.getOrDefault(emptyList())

                val wantedNames = HashSet<String>()
                legacyFiles.forEach { font -> font.name?.let(wantedNames::add) }
                storedFiles.forEach { file -> wantedNames.add(file.name) }

                // The fonts dir is an internal copy: drop files whose source font was deleted.
                runCatching {
                    fontsDirectory.listFiles().orEmpty().forEach { existing ->
                        if (existing.name?.let { it in wantedNames } != true) {
                            existing.delete()
                        }
                    }
                }.onFailure {
                    logcat(LogPriority.WARN, it) { "Failed to clean stale mpv fonts" }
                }

                legacyFiles.forEach { font ->
                    val name = font.name ?: return@forEach
                    runCatching {
                        val outFile = fontsDirectory.createFile(name) ?: return@runCatching
                        font.openInputStream().use { input ->
                            outFile.openOutputStream().use { output -> input.copyTo(output) }
                        }
                    }.onFailure {
                        logcat(LogPriority.WARN, it) { "Failed to copy font $name" }
                    }
                }

                storedFiles.forEach { file ->
                    runCatching {
                        val outFile = fontsDirectory.createFile(file.name) ?: return@runCatching
                        file.inputStream().use { input ->
                            outFile.openOutputStream().use { output -> input.copyTo(output) }
                        }
                    }.onFailure {
                        logcat(LogPriority.WARN, it) { "Failed to copy stored font ${file.name}" }
                    }
                }

                fontsDirectory.filePath?.let { path ->
                    MPVLib.setPropertyString("sub-fonts-dir", path)
                    MPVLib.setPropertyString("osd-fonts-dir", path)
                }
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Failed to copy fonts directory" }
            }
        }
    }

    fun setupCustomButtons(buttons: List<CustomButton>) {
        CoroutineScope(Dispatchers.IO).launchIO {
            val scriptsDir = {
                UniFile.fromFile(applicationContext.filesDir)
                    ?.ensureDirectory(MPV_DIR)
                    ?.ensureDirectory(MPV_SCRIPTS_DIR)
            }

            val primaryButtonId = viewModel.primaryButton.value?.id ?: 0L

            val customButtonsContent = buildString {
                append(
                    """
                        local lua_modules = mp.find_config_file('scripts')
                        if lua_modules then
                            package.path = package.path .. ';' .. lua_modules .. '/?.lua;' .. lua_modules .. '/?/init.lua;' .. '${scriptsDir()!!.filePath}' .. '/?.lua'
                        end
                        local aniyomi = require 'aniyomi'
                    """.trimIndent(),
                )

                buttons.forEach { button ->
                    append(
                        """
                            ${button.getButtonOnStartup(primaryButtonId)}
                            function button${button.id}()
                                ${button.getButtonContent(primaryButtonId)}
                            end
                            mp.register_script_message('call_button_${button.id}', button${button.id})
                            function button${button.id}long()
                                ${button.getButtonLongPressContent(primaryButtonId)}
                            end
                            mp.register_script_message('call_button_${button.id}_long', button${button.id}long)
                        """.trimIndent(),
                    )
                }
            }

            val file = scriptsDir()?.createFile("custombuttons.lua")
            file?.openOutputStream()?.bufferedWriter()?.use {
                it.write(customButtonsContent)
            }

            file?.let {
                MPVLib.command(arrayOf("load-script", it.filePath))
            }
        }
    }

    private fun setupPlayerAudio() {
        with(audioPreferences) {
            audioChannels().get().let { MPVLib.setPropertyString(it.property, it.value) }

            val request = AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN).also {
                it.setAudioAttributes(
                    AudioAttributesCompat.Builder().setUsage(AudioAttributesCompat.USAGE_MEDIA)
                        .setContentType(AudioAttributesCompat.CONTENT_TYPE_MUSIC).build(),
                )
                it.setOnAudioFocusChangeListener(audioFocusChangeListener)
            }.build()
            AudioManagerCompat.requestAudioFocus(audioManager, request).let {
                if (it == AudioManager.AUDIOFOCUS_REQUEST_FAILED) return@let
                audioFocusRequest = request
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener {
        when (it) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            -> {
                val oldRestore = restoreAudioFocus
                val wasPlayerPaused = player.paused ?: false
                viewModel.pause()
                restoreAudioFocus = {
                    oldRestore()
                    if (!wasPlayerPaused) viewModel.unpause()
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                MPVLib.command(arrayOf("multiply", "volume", "0.5"))
                restoreAudioFocus = {
                    MPVLib.command(arrayOf("multiply", "volume", "2"))
                }
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                restoreAudioFocus()
                restoreAudioFocus = {}
            }

            AudioManager.AUDIOFOCUS_REQUEST_FAILED -> {
                logcat(LogPriority.DEBUG) { "didn't get audio focus" }
            }
        }
    }

    override fun onResume() {
        castManager.apply {
            reconnect()
            registerSessionListener()
        }

        if (!player.isExiting) {
            super.onResume()
            onCarouselActivityResumed()
            return
        }

        player.isExiting = false
        viewModel.resumeStallWatchdog()
        val resumedPosition = currentEpisodePositionSeconds()
        viewModel.onPlayerResumed(resumedPosition)
        ensureCurrentFileLoaded()
        super.onResume()

        viewModel.currentVolume.update {
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).also {
                if (it < viewModel.maxVolume) viewModel.changeMPVVolumeTo(100)
            }
        }
        onCarouselActivityResumed()
    }

    private fun onCarouselActivityResumed() {
        if (!viewModel.isCarouselMode.value || isInPictureInPictureMode) return
        if (resumeCarouselOnResume) {
            resumeCarouselOnResume = false
            if (viewModel.paused.value) {
                viewModel.pauseUnpause()
            }
        }
        if (DeviceCapabilities.isWindowsSubsystemForAndroid) {
            // Recompute the surface after a WSA window resize so a stale frame doesn't stay over
            // the new video position.
            applyCarouselVideoBounds(viewModel.isCarouselMode.value)
        }
        viewModel.onCarouselHostResumed()
    }

    /**
     * Carousel mode keeps the normal system UI (back/home/recents, status bar and the system
     * volume panel) visible; immersive sticky mode is only for classic full-screen playback.
     */
    private fun applyCarouselSystemBars(carouselMode: Boolean) {
        if (carouselMode) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            binding.root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            windowInsetsController.show(WindowInsetsCompat.Type.systemBars())
            windowInsetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            )
            binding.root.systemUiVisibility =
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LOW_PROFILE
            windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
            windowInsetsController.hide(WindowInsetsCompat.Type.navigationBars())
            windowInsetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /**
     * Keeps carousel video at a portrait stage in wide desktop/tablet windows instead of
     * stretching one frame over the whole window. Phones keep the full-screen surface.
     */
    private fun applyCarouselVideoBounds(carouselMode: Boolean) {
        val params = binding.player.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val metrics = resources.displayMetrics
        val widthDp = metrics.widthPixels / metrics.density
        val largeWindow = widthDp > LARGE_WINDOW_MIN_WIDTH_DP ||
            DeviceCapabilities.isWindowsSubsystemForAndroid
        val staged = carouselMode && largeWindow
        if (staged) {
            val stageWidth = minOf(
                metrics.widthPixels,
                (metrics.heightPixels * CAROUSEL_VIDEO_ASPECT).roundToInt(),
            ).coerceAtLeast(1)
            val stageHeight = (stageWidth / CAROUSEL_VIDEO_ASPECT)
                .roundToInt()
                .coerceAtMost(metrics.heightPixels)
            params.width = stageWidth
            params.height = stageHeight
            params.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            params.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        } else {
            params.width = ConstraintLayout.LayoutParams.MATCH_PARENT
            params.height = ConstraintLayout.LayoutParams.MATCH_PARENT
            params.startToStart = ConstraintLayout.LayoutParams.UNSET
            params.endToEnd = ConstraintLayout.LayoutParams.UNSET
            params.topToTop = ConstraintLayout.LayoutParams.UNSET
            params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
        }
        binding.player.layoutParams = params
        binding.player.requestLayout()
        if (staged) {
            viewModel.changeVideoAspect(playerPreferences.aspectState().get())
        }
    }

    /** Translates the real mpv surface while the user swipes vertically; UI chrome stays fixed. */
    fun setCarouselVideoTranslationY(offsetY: Float) {
        // WSA's compositor leaves a stale frame/window when the SurfaceView is translated; keep
        // the surface fixed there and only animate it on real touch devices.
        binding.player.translationY = if (DeviceCapabilities.isWindowsSubsystemForAndroid) 0f else offsetY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (!isInPictureInPictureMode) {
            viewModel.changeVideoAspect(playerPreferences.aspectState().get())
            viewModel.onCarouselConfigurationChanged()
            applyCarouselVideoBounds(viewModel.isCarouselMode.value)
        } else {
            viewModel.hideControls()
        }
        super.onConfigurationChanged(newConfig)
    }

    fun showToast(message: String) {
        runOnUiThread { toast(message) }
    }

    /** Called by the mpv observer when the current video fails; returns whether it was handled. */
    internal fun handlePlaybackError(message: String): Boolean {
        if (player.isExiting) return false
        if (currentFileStartedPlaybackId != currentPlaybackId) {
            logcat(LogPriority.WARN) {
                "Ignoring media error from the previous file (id=$currentPlaybackId): $message"
            }
            return true
        }
        val handled = viewModel.onPlaybackError(currentPlaybackId, message)
        if (handled) stopTranscode()
        return handled
    }

    // A bunch of observers

    internal fun onObserverEvent(property: String, value: Long) {
        if (player.isExiting) return
        when (property) {
            "time-pos" -> {
                if (currentFileStartedPlaybackId != currentPlaybackId) return
                // The local AV1 conversion stream starts at transcodeStartOffsetMs of the episode.
                val position = value.toFloat() + transcodeOffsetSeconds
                // Chapter skipping must not depend on the early-end detector accepting the
                // position: a rejected sample only means "don't save progress", not "ignore
                // chapters" (otherwise AniSkip/auto-skip can go silent for the whole episode).
                viewModel.updatePlayBackPos(position)
                viewModel.setChapter(position)
            }
            "demuxer-cache-time" -> {
                if (currentFileStartedPlaybackId != currentPlaybackId) return
                viewModel.updateReadAhead(value = value)
                viewModel.onLoadingProgress()
            }
            "volume" -> viewModel.setMPVVolume(value.toInt())
            "volume-max" -> viewModel.volumeBoostCap = value.toInt() - 100
            // "chapter" -> viewModel.updateChapter(value)
            "duration" -> {
                if (currentFileStartedPlaybackId != currentPlaybackId) return
                val transcoding = transcodeSource != null
                val knownDuration = value > 0 &&
                    (!transcoding || transcodeSession?.isPlaylistComplete() == true)
                val total = if (knownDuration) value.toFloat() + transcodeOffsetSeconds else 0f
                viewModel.duration.update { total }
                // A late duration may be what lets a chapter skip decide its end (and it also
                // makes the skip planner evaluate the current position again).
                viewModel.setChapter(viewModel.pos.value)
                if (currentPlaybackId == chaptersReadyPlaybackId && total > 0f) {
                    requestAniSkip(currentPlaybackId, total.toInt(), fromPlayer = true)
                }
            }
            "user-data/current-anime/intro-length" -> viewModel.setAnimeSkipIntroLength(value)
        }
    }

    internal fun onObserverEvent(property: String) {
        if (player.isExiting) return
        if (currentFileStartedPlaybackId != currentPlaybackId) return
        when (property) {
            "chapter-list" -> {
                viewModel.loadChapters()
                viewModel.updateChapter(0)
            }
            "track-list" -> viewModel.loadTracks()
        }
    }

    internal fun onObserverEvent(property: String, value: Boolean) {
        if (player.isExiting) return
        when (property) {
            "pause" -> {
                if (value && player.paused == true) {
                    viewModel.pause()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else if (!value && player.paused == false) {
                    viewModel.unpause()
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                runCatching {
                    setPictureInPictureParams(createPipParams())
                }
            }

            "paused-for-cache" -> {
                viewModel.isLoading.update { value }
            }

            "seeking" -> {
                viewModel.isLoading.update { value }
            }

            "eof-reached" -> {
                endFile(value)
            }
        }
    }

    val trackId: (String) -> Int? = {
        when (it) {
            "auto" -> null
            "no" -> -1
            else -> it.toInt()
        }
    }

    internal fun onObserverEvent(property: String, value: String) {
        if (player.isExiting) return
        when (property.substringBeforeLast("/")) {
            "aid" -> trackId(value)?.let { viewModel.updateAudio(it) }
            "sid" -> trackId(value)?.let { viewModel.updateSubtitle(it, viewModel.selectedSubtitles.value.second) }
            "secondary-sid" -> trackId(value)?.let {
                viewModel.updateSubtitle(viewModel.selectedSubtitles.value.first, it)
            }
            "sub-text" -> {
                val start = runCatching { MPVLib.getPropertyDouble("sub-start") }.getOrNull()
                val end = runCatching { MPVLib.getPropertyDouble("sub-end") }.getOrNull()
                viewModel.updateCarouselSubtitle(value, start, end)
            }
            "hwdec", "hwdec-current" -> viewModel.getDecoder()
            "user-data/aniyomi" -> viewModel.handleLuaInvocation(property, value)
        }
    }

    @SuppressLint("NewApi")
    internal fun onObserverEvent(property: String, value: Double) {
        if (player.isExiting) return
        when (property) {
            "speed" -> viewModel.playbackSpeed.update { value.toFloat() }
            "video-params/aspect" -> if (isPipSupportedAndEnabled) createPipParams()
            "sub-start" -> viewModel.updateCarouselSubtitleStart(value)
            "sub-end" -> viewModel.updateCarouselSubtitleEnd(value)
        }
    }

    internal fun event(eventId: Int) {
        if (eventId == MPVLib.mpvEventId.MPV_EVENT_START_FILE) {
            // Always consume the FIFO entry, even while the activity is paused; otherwise a
            // skipped event leaves every following playback id one step behind.
            val startedId = synchronized(playbackHandoffLock) {
                val currentId = currentPlaybackId
                when {
                    playbackHandoffIds.isNotEmpty() -> playbackHandoffIds.removeFirst()
                    playbackPaths.containsKey(currentId) -> currentId
                    else -> null
                }
            }
            if (startedId != null) {
                currentMpvPlaybackId = startedId
                currentFileStartedPlaybackId = startedId
            }
            if (player.isExiting) return
            return
        }
        if (player.isExiting) return
        when (eventId) {
            MPVLib.mpvEventId.MPV_EVENT_FILE_LOADED -> {
                val expectedId = currentPlaybackId
                var playbackId = currentMpvPlaybackId
                if (playbackId != expectedId) {
                    // If mpv coalesced two loadfiles into one START_FILE, resync to the latest
                    // handed file, but only when mpv's actual path matches that file (a late
                    // FILE_LOADED of the previous file must never be applied to the new one).
                    val expectedPath = synchronized(playbackHandoffLock) {
                        playbackPaths[expectedId]
                    }
                    val actualPath = runCatching { MPVLib.getPropertyString("path") }.getOrNull()
                    if (expectedPath.isNullOrEmpty() || actualPath != expectedPath) return
                    val canResync = synchronized(playbackHandoffLock) {
                        if (currentPlaybackId != expectedId ||
                            playbackPaths[expectedId] != actualPath
                        ) {
                            return
                        }
                        if (playbackHandoffIds.contains(expectedId)) {
                            playbackHandoffIds.clear()
                            true
                        } else {
                            playbackHandoffIds.isEmpty()
                        }
                    }
                    if (!canResync) return
                    playbackId = expectedId
                    currentMpvPlaybackId = playbackId
                    currentFileStartedPlaybackId = playbackId
                }
                if (currentPlaybackId != expectedId) return
                currentFileStartedPlaybackId = playbackId
                fileLoadedJob?.cancel()
                fileLoadedJob = viewModel.viewModelScope.launchIO { fileLoaded(playbackId) }
            }
            MPVLib.mpvEventId.MPV_EVENT_SEEK -> viewModel.isLoading.update { true }
            MPVLib.mpvEventId.MPV_EVENT_PLAYBACK_RESTART -> {
                if (currentFileStartedPlaybackId != currentPlaybackId) return
                player.isExiting = false
                val position = currentEpisodePositionSeconds() ?: viewModel.pos.value
                viewModel.onPlaybackRestart(currentPlaybackId, position)
            }
        }
    }

    fun createPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val anime = viewModel.currentAnime.value
            val episode = viewModel.currentEpisode.value

            if (anime != null && episode != null) {
                builder.setTitle(anime.title).setSubtitle(episode.name)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val autoEnter = playerPreferences.pipOnExit().get()
            builder.setAutoEnterEnabled(player.paused == false && autoEnter)
            builder.setSeamlessResizeEnabled(player.paused == false && autoEnter)
        }
        builder.setActions(
            createPipActions(
                context = this,
                isPaused = player.paused ?: true,
                replaceWithPrevious = playerPreferences.pipReplaceWithPrevious().get(),
                playlistCount = viewModel.currentPlaylist.value.size,
                playlistPosition = viewModel.getCurrentEpisodeIndex(),
            ),
        )
        builder.setSourceRectHint(pipRect)
        val videoH = player.videoH
        // getVideoOutAspect() is null until MPV has loaded the file and reported video-params, which
        // can happen after onStart() first builds the PiP params. Skip the aspect ratio until then.
        val aspect = player.getVideoOutAspect()
        if (videoH != null && aspect != null) {
            val width = videoH * aspect
            val rational = Rational(videoH, width.toInt()).toFloat()
            if (rational in 0.42..2.38) builder.setAspectRatio(Rational(width.toInt(), videoH))
        }
        return builder.build()
    }

    private var windowChangedAt = 0L

    /** Going to picture-in-picture and back can stop the video for a moment, which isn't a pause of the user. */
    private fun onWindowChanging() {
        windowChangedAt = SystemClock.elapsedRealtime()
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        onWindowChanging()
        isInPipMode = isInPictureInPictureMode
        if (!isInPictureInPictureMode) {
            pipReceiver?.let {
                unregisterReceiver(pipReceiver)
                pipReceiver = null
            }
        } else {
            setPictureInPictureParams(createPipParams())
            viewModel.hideControls()
            viewModel.hideSeekBar()
            viewModel.isBrightnessSliderShown.update { false }
            viewModel.isVolumeSliderShown.update { false }
            viewModel.sheetShown.update { Sheets.None }
            pipReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent == null || intent.action != PIP_INTENTS_FILTER) return
                    when (intent.getIntExtra(PIP_INTENT_ACTION, 0)) {
                        PIP_PAUSE -> viewModel.pause()
                        PIP_PLAY -> viewModel.unpause()
                        PIP_NEXT -> viewModel.changeEpisode(false)
                        PIP_PREVIOUS -> viewModel.changeEpisode(true)
                        PIP_SKIP -> viewModel.seekBy(10)
                    }
                    setPictureInPictureParams(createPipParams())
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(pipReceiver, IntentFilter(PIP_INTENTS_FILTER), RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(pipReceiver, IntentFilter(PIP_INTENTS_FILTER))
            }
        }

        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
    }

    private fun applyCarouselOrientation() {
        // WSA windows often cannot rotate; forcing portrait leaves the surface buffer sized
        // for a different window and mpv draws an oversized frame. Keep the current window
        // orientation there and use the real window metrics for aspect ratios.
        requestedOrientation = if (DeviceCapabilities.isWindowsSubsystemForAndroid) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    private fun setupPlayerOrientation() {
        if (viewModel.isCarouselMode.value) {
            applyCarouselOrientation()
            return
        }
        if (player.isExiting) return
        requestedOrientation = when (playerPreferences.defaultPlayerOrientationType().get()) {
            PlayerOrientation.Free -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            PlayerOrientation.Video -> if ((player.getVideoOutAspect() ?: 0.0) > 1.0) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }

            PlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            PlayerOrientation.ReversePortrait -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            PlayerOrientation.SensorPortrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            PlayerOrientation.ReverseLandscape -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            PlayerOrientation.SensorLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isCarouselFeedDpadActive(event)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    viewModel.onCarouselNext()
                } else {
                    viewModel.onCarouselPrevious()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isCarouselFeedDpadActive(event: KeyEvent): Boolean {
        if (!viewModel.isCarouselMode.value) return false
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_UP && event.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) {
            return false
        }
        val state = viewModel.carouselState.value
        return !state.profileVisible && !state.search.visible && viewModel.sheetShown.value == Sheets.None
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                viewModel.changeVolumeBy(1)
                viewModel.displayVolumeSlider()
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                viewModel.changeVolumeBy(-1)
                viewModel.displayVolumeSlider()
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.handleLeftDoubleTap()
            KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.handleRightDoubleTap()
            KeyEvent.KEYCODE_SPACE -> viewModel.pauseUnpause()
            KeyEvent.KEYCODE_MEDIA_STOP -> finishAndRemoveTask()

            KeyEvent.KEYCODE_MEDIA_REWIND -> viewModel.handleLeftDoubleTap()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> viewModel.handleRightDoubleTap()

            // other keys should be bound by the user in input.conf ig
            else -> {
                event?.let { player.onKey(it) }
                super.onKeyDown(keyCode, event)
            }
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (player.onKey(event!!)) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun setupMediaSession() {
        val previousAction = gesturePreferences.mediaPreviousGesture().get()
        val playAction = gesturePreferences.mediaPlayPauseGesture().get()
        val nextAction = gesturePreferences.mediaNextGesture().get()

        mediaSession = MediaSession(this, "PlayerActivity").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() {
                        when (playAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {}
                            SingleActionGesture.PlayPause -> {
                                super.onPlay()
                                viewModel.unpause()
                                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaPlay.keyCode))
                            }

                            SingleActionGesture.Switch -> {}
                        }
                    }

                    override fun onPause() {
                        when (playAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {}
                            SingleActionGesture.PlayPause -> {
                                super.onPause()
                                viewModel.pause()
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaPlay.keyCode))
                            }

                            SingleActionGesture.Switch -> {}
                        }
                    }

                    override fun onSkipToPrevious() {
                        when (previousAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {
                                viewModel.leftSeek()
                            }
                            SingleActionGesture.PlayPause -> {
                                viewModel.pauseUnpause()
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaPrevious.keyCode))
                            }

                            SingleActionGesture.Switch -> viewModel.changeEpisode(true)
                        }
                    }

                    override fun onSkipToNext() {
                        when (nextAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {
                                viewModel.rightSeek()
                            }
                            SingleActionGesture.PlayPause -> {
                                viewModel.pauseUnpause()
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaNext.keyCode))
                            }

                            SingleActionGesture.Switch -> viewModel.changeEpisode(false)
                        }
                    }

                    override fun onStop() {
                        super.onStop()
                        isActive = false
                        this@PlayerActivity.onStop()
                    }
                },
            )
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_STOP or
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                            PlaybackState.ACTION_SKIP_TO_NEXT,
                    )
                    .build(),
            )
            isActive = true
        }

        val filter = IntentFilter().apply { addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) }
        registerReceiver(noisyReceiver, filter)
        noisyReceiver.initialized = true
    }

    // ==== END MPVKT ====

    override fun onSaveInstanceState(outState: Bundle) {
        if (!isChangingConfigurations) {
            viewModel.onSaveInstanceStateNonConfigurationChange()
        }
        intent.getLongArrayExtra(PLAYBACK_QUEUE)?.let { queue ->
            outState.putLongArray(PLAYBACK_QUEUE, queue)
            outState.putLong("animeId", intent.getLongExtra("animeId", -1L))
            outState.putLong("episodeId", intent.getLongExtra("episodeId", -1L))
        }
        super.onSaveInstanceState(outState)
    }

    /**
     * Switches to the episode based on [episodeId],
     * @param episodeId id of the episode to switch the player to
     * @param autoPlay whether the episode is switching due to auto play
     */
    internal fun changeEpisode(episodeId: Long?, autoPlay: Boolean = false) {
        lifecycleScope.launch {
            val animeId = viewModel.currentAnime.value?.id
            if (animeId == null || episodeId == null || appGraph.watchPartyManager.mayOpen(animeId, episodeId)) {
                switchToEpisode(episodeId, autoPlay)
            } else if (!autoPlay) {
                toast(TLMR.strings.watch_party_only_host_chooses)
            }
        }
    }

    private fun switchToEpisode(episodeId: Long?, autoPlay: Boolean) {
        viewModel.sheetShown.update { _ -> Sheets.None }
        viewModel.panelShown.update { _ -> Panels.None }
        viewModel.pause()
        viewModel.isLoading.update { _ -> true }
        resetFilePlaybackJobs()
        viewModel.resetState()

        lifecycleScope.launch {
            viewModel.updateIsLoadingEpisode(true)
            viewModel.updateIsLoadingHosters(true)
            viewModel.cancelHosterVideoLinksJob()

            val pipEpisodeToasts = playerPreferences.pipEpisodeToasts().get()
            val switchMethod = viewModel.loadEpisode(episodeId)

            viewModel.updateIsLoadingHosters(false)

            when (switchMethod) {
                null -> {
                    if (viewModel.currentAnime.value != null && !autoPlay) {
                        launchUI { toast(AYMR.strings.no_next_episode) }
                    }
                    viewModel.isLoading.update { _ -> false }
                }

                else -> {
                    if (switchMethod.hosterList != null) {
                        when {
                            switchMethod.hosterList.isEmpty() -> setInitialEpisodeError(
                                PlayerViewModel.ExceptionWithStringResource(
                                    "Hoster list is empty",
                                    AYMR.strings.no_hosters,
                                ),
                            )
                            else -> {
                                viewModel.loadHosters(
                                    source = switchMethod.source,
                                    hosterList = switchMethod.hosterList,
                                    hosterIndex = -1,
                                    videoIndex = -1,
                                )
                            }
                        }
                    } else {
                        logcat(LogPriority.ERROR) { "Error getting links" }
                    }

                    viewModel.updateEpisodeNavigation()
                    if (intent.hasExtra(PLAYBACK_QUEUE) && episodeId != null) {
                        intent.putExtra("episodeId", episodeId)
                    }
                    if (isInPictureInPictureMode && pipEpisodeToasts) {
                        launchUI { toast(switchMethod.episodeTitle) }
                    }
                }
            }
        }
    }

    /** Recovers a FILE_LOADED that was dropped while the activity was in the background. */
    private fun ensureCurrentFileLoaded() {
        val playbackId = currentPlaybackId
        if (player.isExiting || currentFileStartedPlaybackId != playbackId) return
        if (chaptersReadyPlaybackId == playbackId || fileLoadedJob?.isActive == true) return
        fileLoadedJob = viewModel.viewModelScope.launchIO { fileLoaded(playbackId) }
    }

    private fun resetFilePlaybackJobs() {
        synchronized(this) {
            fileLoadedJob?.cancel()
            fileLoadedJob = null
            aniSkipJob?.cancel()
            aniSkipJob = null
            chaptersReadyPlaybackId = -1
            aniSkipRequestedPlaybackId = -1
            aniSkipUsedPlayerDuration = false
            aniSkipRequestGeneration++
            currentFileStartedPlaybackId = -1
            synchronized(playbackHandoffLock) {
                playbackPaths.clear()
            }
        }
    }

    fun setVideo(video: Video?, position: Long? = null) {
        if (player.isExiting) return
        if (video == null) return

        // The previous file's pending setup/AniSkip work must not touch the new video.
        resetFilePlaybackJobs()

        // The server of the previous extension video is no longer needed.
        httpServer?.stop()
        httpServer = null
        viewModel.resetTracksForVideoLoad()

        currentPlaybackId = viewModel.onVideoHandedToPlayer()
        currentFileStartedPlaybackId = -1
        setHttpOptions(video)

        val previousOffsetSeconds = transcodeOffsetSeconds
        var startPositionSeconds = 0f
        if (viewModel.isLoadingEpisode.value) {
            viewModel.currentEpisode.value?.let { episode ->
                val preservePos = playerPreferences.preserveWatchingPosition().get()
                val resumePosition = position
                    ?: requestedStartPositionMs
                    ?: episode.id?.let(appGraph.watchPartyManager::roomPositionMillis)
                    ?: if (episode.seen && !preservePos) {
                        0L
                    } else {
                        episode.last_second_seen
                    }
                requestedStartPositionMs = null
                startPositionSeconds = resumePosition / 1000F
                MPVLib.command(arrayOf("set", "start", "$startPositionSeconds"))
            }
        } else {
            player.timePos?.let {
                startPositionSeconds = it + previousOffsetSeconds
                MPVLib.command(arrayOf("set", "start", "$startPositionSeconds"))
            }
        }
        // The hand-off position only applies to the first video of the new episode.
        requestedStartPositionMs = null
        viewModel.onVideoStartSet(startPositionSeconds)

        val videoOptions = (video.mpvArgs + extensionServerOptions(video)).joinToString(",") { (option, value) ->
            "$option=\"$value\""
        }

        val videoUri = video.videoUrl.toUri()
        logcat(LogPriority.INFO) {
            "Loading video id=$currentPlaybackId title='${video.videoTitle}' " +
                "host=${videoUri.host} scheme=${videoUri.scheme} options=${videoOptions.length}"
        }

        // A new video replaces any live conversion still running for the previous one.
        stopTranscode()

        if (torrentPreferences.torrServerEnable().get() &&
            (
                video.videoUrl.startsWith(torrentServerApi.hostUrl) ||
                    video.videoUrl.startsWith("magnet") ||
                    video.videoUrl.endsWith("torrent")
                )
        ) {
            val playbackId = currentPlaybackId
            launchIO {
                TorrentServerService.start()
                torrentLinkHandler(video.videoUrl, video.videoTitle, videoOptions, playbackId)
            }
        } else {
            var playVideo = video
            var videoUrl = video.videoUrl
            val httpSource = viewModel.currentSource.value as? AnimeHttpSource
            if (video.usesHttpServer() && httpSource != null) {
                val port = try {
                    httpServer = httpSource.createHttpServer()
                    httpServer?.start()
                    httpServer?.listeningPort ?: 0
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to start the extension's http server" }
                    viewModel.onPlaybackError(
                        currentPlaybackId,
                        stringResource(AYMR.strings.http_server_start_failure),
                    )
                    return
                }
                playVideo = video.copyHttpServer(port)
                videoUrl = playVideo.videoUrl
                viewModel.updateVideo(playVideo)
            }
            // The cache proxy is built for extension streams. Direct links shared to ExtYomi can
            // reject the loopback request (Google Storage answered 403), so let mpv fetch them.
            // Network streams (watch party host video / shared links) are relayed outside it too.
            val isExternalVideo = viewModel.currentAnime.value?.source == ExternalVideoSource.ID ||
                viewModel.isNetworkStream
            var playbackUrl = videoUrl
            if (!isExternalVideo &&
                playerPreferences.videoCacheMaxMegabytes().get() > 0 &&
                videoUrl.startsWith("http")
            ) {
                VideoCacheProxy.shared(applicationContext)
                    ?.proxyUrl(videoUrl, viewModel.videoCacheKey(playVideo))
                    ?.let { playbackUrl = it }
            }
            val playbackId = currentPlaybackId
            if (!playerPreferences.av1TranscodeEnabled() || !videoUrl.startsWith("http")) {
                startOriginalPlayback(playbackId, playbackUrl, videoOptions)
                return
            }
            val streamHeaders = playVideo.headers ?: httpSource?.headers ?: Headers.headersOf()
            transcodeJob = transcodeScope.launch {
                val probe = withTimeoutOrNull(AV1_PROBE_TIMEOUT_MS) {
                    av1PlaybackProbe.probe(videoUrl, streamHeaders)
                } ?: Av1ProbeResult.UNKNOWN
                if (playbackId != currentPlaybackId || player.isExiting) return@launch
                if (!probe.isAv1) {
                    startOriginalPlayback(playbackId, playbackUrl, videoOptions)
                    return@launch
                }
                logcat(LogPriority.INFO) { "AV1 stream detected; converting live to H.264" }
                startTranscodePlayback(
                    source = TranscodeSource(
                        playbackId = playbackId,
                        inputUrl = videoUrl,
                        headers = streamHeaders,
                        isHls = probe.isHls,
                        videoOptions = videoOptions,
                        fallbackUrl = playbackUrl,
                        hardwareDecodeAv1 = DeviceAv1Support.hasHardwareAv1Decoder,
                    ),
                    startSeconds = startPositionSeconds,
                )
            }
        }
    }

    private fun startOriginalPlayback(playbackId: Int, url: String, videoOptions: String) {
        if (playbackId != currentPlaybackId || player.isExiting) return
        viewModel.startStallWatchdog(playbackId)
        logcat(LogPriority.INFO) {
            "Playback URL host=${url.toUri().host}"
        }
        handOffLoadFile(playbackId, url, videoOptions)
    }

    private fun handOffLoadFile(playbackId: Int, url: String, videoOptions: String) {
        handOffToMpv(
            playbackId,
            arrayOf(
                "loadfile",
                parseVideoUrl(url) ?: url,
                "replace",
                "0",
                videoOptions,
            ),
        )
    }

    private fun handOffToMpv(playbackId: Int, command: Array<String>) {
        // Keep the FIFO order identical to the order mpv receives the loadfile commands without
        // holding playbackHandoffLock across the synchronous native call.
        synchronized(playbackCommandLock) {
            synchronized(playbackHandoffLock) {
                command.getOrNull(1)?.let { playbackPaths[playbackId] = it }
                playbackHandoffIds.addLast(playbackId)
            }
            if (!player.hasSurface) {
                synchronized(pendingMpvCommandsLock) { pendingMpvCommands.addLast(command) }
                return
            }
            MPVLib.command(command)
        }
    }

    private fun flushPendingMpvCommands() {
        synchronized(playbackCommandLock) {
            if (player.isExiting || !player.hasSurface) return
            val commands = synchronized(pendingMpvCommandsLock) {
                if (pendingMpvCommands.isEmpty()) return
                pendingMpvCommands.toList().also { pendingMpvCommands.clear() }
            }
            commands.forEach { MPVLib.command(it) }
        }
    }

    private suspend fun startTranscodePlayback(source: TranscodeSource, startSeconds: Float) {
        val safeStart = startSeconds.coerceAtLeast(0f)
        val session = Av1TranscodeSession(
            context = applicationContext,
            client = networkHelper.client,
            inputUrl = source.inputUrl,
            headers = source.headers,
            isHls = source.isHls,
            startMs = (safeStart * 1000f).roundToLong(),
            hardwareDecodeAv1 = source.hardwareDecodeAv1,
        )
        transcodeSession = session
        val ready = try {
            withContext(Dispatchers.IO) { session.startAndAwait(AV1_TRANSCODE_START_TIMEOUT_MS) }
        } catch (e: CancellationException) {
            session.stop()
            if (transcodeSession === session) transcodeSession = null
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "AV1 live conversion failed to start" }
            false
        }
        if (source.playbackId != currentPlaybackId || player.isExiting) {
            session.stop()
            if (transcodeSession === session) transcodeSession = null
            return
        }
        val localUrl = if (ready) session.playlistUrl else null
        if (localUrl == null) {
            logcat(LogPriority.WARN) { "AV1 live conversion produced no playlist; playing the original" }
            session.stop()
            transcodeSession = null
            transcodeStartOffsetMs = 0L
            MPVLib.command(arrayOf("set", "start", "$safeStart"))
            startOriginalPlayback(source.playbackId, source.fallbackUrl, source.videoOptions)
            return
        }
        transcodeSession = session
        transcodeSource = source
        transcodeStartOffsetMs = (safeStart * 1000f).roundToLong()
        // FFmpeg already skipped to safeStart; the local playlist starts at zero.
        MPVLib.command(arrayOf("set", "start", "0"))
        viewModel.startStallWatchdog(source.playbackId)
        logcat(LogPriority.INFO) { "Playing converted AV1 stream" }
        handOffLoadFile(source.playbackId, localUrl, transcodeLoadOptions(source.videoOptions))
    }

    // The growing EVENT playlist has no ENDLIST yet, so mpv would treat it as a live stream and
    // start three segments from its end. Start at its first (converted start) segment instead.
    private fun transcodeLoadOptions(videoOptions: String): String {
        val liveStart = """demuxer-lavf-o="live_start_index=0""""
        return if (videoOptions.isBlank()) liveStart else "$videoOptions,$liveStart"
    }

    /**
     * Restarts the live conversion at [targetEpisodeSeconds] and returns true when a conversion
     * is active. mpv's HLS demuxer treats an EVENT playlist without ENDLIST as live, so seeking
     * inside it isn't reliable; a new conversion starting at the target position is.
     */
    fun restartTranscodeIfNeeded(targetEpisodeSeconds: Int): Boolean {
        val source = transcodeSource ?: return false
        val currentSession = transcodeSession ?: return false
        if (source.playbackId != currentPlaybackId || player.isExiting) return false
        val target = targetEpisodeSeconds.coerceAtLeast(0)
        val wasPaused = player.paused == true
        currentFileStartedPlaybackId = -1
        MPVLib.setPropertyBoolean("pause", true)
        transcodeJob?.cancel()
        transcodeJob = transcodeScope.launch {
            restartTranscode(source, currentSession, target, wasPaused)
        }
        return true
    }

    private suspend fun restartTranscode(
        source: TranscodeSource,
        oldSession: Av1TranscodeSession,
        targetSeconds: Int,
        wasPaused: Boolean,
    ) {
        var newSession: Av1TranscodeSession? = null
        try {
            val session = Av1TranscodeSession(
                context = applicationContext,
                client = networkHelper.client,
                inputUrl = source.inputUrl,
                headers = source.headers,
                isHls = source.isHls,
                startMs = targetSeconds * 1000L,
                hardwareDecodeAv1 = source.hardwareDecodeAv1,
            )
            newSession = session
            val ready = withContext(Dispatchers.IO) {
                session.startAndAwait(AV1_TRANSCODE_START_TIMEOUT_MS)
            }
            if (source.playbackId != currentPlaybackId || player.isExiting) return
            val localUrl = if (ready) session.playlistUrl else null
            if (localUrl != null) {
                oldSession.stop()
                transcodeSession = session
                transcodeStartOffsetMs = targetSeconds * 1000L
                newSession = null
                currentFileStartedPlaybackId = -1
                MPVLib.command(arrayOf("set", "start", "0"))
                viewModel.onVideoStartSet(targetSeconds.toFloat())
                handOffLoadFile(source.playbackId, localUrl, transcodeLoadOptions(source.videoOptions))
                MPVLib.setPropertyBoolean("pause", wasPaused)
            } else {
                fallbackAfterFailedRestart(source, oldSession, targetSeconds, wasPaused)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "AV1 live conversion restart failed" }
            if (source.playbackId == currentPlaybackId && !player.isExiting) {
                fallbackAfterFailedRestart(source, oldSession, targetSeconds, wasPaused)
            }
        } finally {
            newSession?.stop()
        }
    }

    private fun fallbackAfterFailedRestart(
        source: TranscodeSource,
        oldSession: Av1TranscodeSession,
        targetSeconds: Int,
        wasPaused: Boolean,
    ) {
        oldSession.stop()
        transcodeSession?.stop()
        transcodeSession = null
        transcodeSource = null
        transcodeStartOffsetMs = 0L
        if (source.playbackId != currentPlaybackId || player.isExiting) return
        currentFileStartedPlaybackId = -1
        MPVLib.command(arrayOf("set", "start", targetSeconds.toString()))
        viewModel.onVideoStartSet(targetSeconds.toFloat())
        handOffLoadFile(source.playbackId, source.fallbackUrl, source.videoOptions)
        MPVLib.setPropertyBoolean("pause", wasPaused)
    }

    private fun stopTranscode() {
        transcodeJob?.cancel()
        transcodeJob = null
        transcodeSession?.stop()
        transcodeSession = null
        transcodeSource = null
        transcodeStartOffsetMs = 0L
    }

    /** How far into the episode the current local conversion stream starts, in seconds. */
    val transcodeOffsetSeconds: Float
        get() = transcodeStartOffsetMs / 1000f

    /** Current position in the episode, adding the conversion offset when one is active. */
    fun currentEpisodePositionSeconds(): Float? {
        val raw = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
            ?.takeIf { it.isFinite() }
            ?.toFloat()
            ?: player.timePos?.toFloat()
        return raw?.let { it + transcodeOffsetSeconds }
    }

    /**
     * Current duration of the episode, adding the conversion offset when one is active. While a
     * growing conversion playlist isn't complete, mpv's duration only covers what was produced so
     * far, so it is reported as unknown and callers fall back to the episode's metadata duration.
     */
    fun currentEpisodeDurationSeconds(): Float? {
        val raw = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.toFloat()
            ?: player.duration?.takeIf { it > 0 }?.toFloat()
            ?: return null
        if (transcodeSource != null && transcodeSession?.isPlaylistComplete() != true) return null
        return raw + transcodeOffsetSeconds
    }

    /** Converts an episode position in seconds to mpv's position inside the current file. */
    fun toMpvSeekSeconds(episodeSeconds: Float): Float =
        (episodeSeconds - transcodeOffsetSeconds).coerceAtLeast(0f)

    private data class TranscodeSource(
        val playbackId: Int,
        val inputUrl: String,
        val headers: Headers,
        val isHls: Boolean,
        val videoOptions: String,
        val fallbackUrl: String,
        val hardwareDecodeAv1: Boolean,
    )

    /**
     * An extension's own server fetches (and often decrypts) every part before answering, so its
     * first bytes can take longer than the player's usual timeout.
     */
    private fun extensionServerOptions(video: Video): List<Pair<String, String>> =
        if (video.usesHttpServer()) listOf("network-timeout" to "30") else emptyList()

    /**
     * Called from the presenter if the initial load couldn't load the videos of the episode. In
     * this case the activity is closed and a toast is shown to the user.
     */
    private fun setInitialEpisodeError(error: Throwable) {
        if (error is PlayerViewModel.ExceptionWithStringResource) {
            toast(error.stringResource)
        } else {
            toast(error.message)
        }
        logcat(LogPriority.ERROR, error)
        finish()
    }

    private fun handleNetworkStreamIntent(request: NetworkStreamRequest) {
        viewModel.saveCurrentEpisodeWatchingProgress()
        requestedStartPositionMs = null
        if (viewModel.isCarouselMode.value) {
            viewModel.stopCarousel()
            setupPlayerOrientation()
        }
        lifecycleScope.launch {
            // ExtYomi ignores setVideo while paused/exiting; wait until the player is actually on screen.
            lifecycle.awaitResumed()
            if (!isFinishing && !isDestroyed) {
                lifecycleScope.launchNonCancellable { viewModel.prepareNetworkStream(request) }
            }
        }
    }

    private suspend fun torrentLinkHandler(
        videoUrl: String,
        title: String,
        videoOptions: String,
        playbackId: Int,
    ) {
        var index = 0

        // check if link is from localSource
        if (videoUrl.startsWith("content://")) {
            val videoInputStream = applicationContext.contentResolver.openInputStream(videoUrl.toUri())
            val torrent = torrentServerApi.uploadTorrent(videoInputStream!!, title, false)
            val torrentUrl = torrentServerUtils.getTorrentPlayLink(torrent, 0)

            if (playbackId != currentPlaybackId || player.isExiting) return
            handOffToMpv(
                playbackId,
                arrayOf(
                    "loadfile",
                    torrentUrl,
                    "replace",
                    "0",
                    videoOptions,
                ),
            )
            viewModel.startStallWatchdog(playbackId)
            return
        }

        // check if link is from magnet, in that check if index is present
        if (videoUrl.startsWith("magnet")) {
            if (videoUrl.contains("index=")) {
                index = try {
                    videoUrl.substringAfter("index=").substringBefore("&").toInt()
                } catch (_: NumberFormatException) {
                    0
                }
            }
        }

        val currentTorrent = torrentServerApi.addTorrent(videoUrl, title, "", "", false)
        val videoTorrentUrl = torrentServerUtils.getTorrentPlayLink(currentTorrent, index)

        if (playbackId != currentPlaybackId || player.isExiting) return
        handOffToMpv(
            playbackId,
            arrayOf(
                "loadfile",
                videoTorrentUrl,
                "replace",
                "0",
                videoOptions,
            ),
        )
        viewModel.startStallWatchdog(playbackId)
    }

    fun parseVideoUrl(videoUrl: String?): String? {
        return videoUrl?.toUri()?.resolveUri(this)
            ?: videoUrl
    }

    fun setHttpOptions(video: Video) {
        val source = viewModel.currentSource.value as? AnimeHttpSource
        if (!viewModel.isNetworkStream) {
            if (viewModel.isEpisodeOnline() != true) return
            source ?: return
        }

        val headers = (video.headers ?: source?.headers)
            ?.toMultimap()
            ?.mapValues { it.value.firstOrNull() ?: "" }
            ?.toMutableMap()
            ?: mutableMapOf()

        val httpHeaderString = headers.map {
            it.key + ": " + it.value.replace(",", "\\,")
        }.joinToString(",")

        logcat(LogPriority.DEBUG) { "mpv http header names: ${headers.keys.joinToString()}" }
        MPVLib.setOptionString("http-header-fields", httpHeaderString)

        // need to fix the cache
        // MPVLib.setOptionString("cache-on-disk", "yes")
        // val cacheDir = File(applicationContext.filesDir, "media").path
        // MPVLib.setOptionString("cache-dir", cacheDir)
    }

    /**
     * Called from the presenter when a screenshot is ready to be shared. It shows Android's
     * default sharing tool.
     */
    private fun onShareImageResult(uri: Uri, seconds: String) {
        val anime = viewModel.currentAnime.value ?: return
        val episode = viewModel.currentEpisode.value ?: return

        val intent = uri.toShareIntent(
            context = applicationContext,
            message = stringResource(AYMR.strings.share_screenshot_info, anime.title, episode.name, seconds),
        )
        startActivity(Intent.createChooser(intent, stringResource(MR.strings.action_share)))
    }

    /**
     * Called from the presenter when a screenshot is saved or fails. It shows a message
     * or logs the event depending on the [result].
     */
    private fun onSaveImageResult(result: PlayerViewModel.SaveImageResult) {
        when (result) {
            is PlayerViewModel.SaveImageResult.Success -> {
                toast(MR.strings.picture_saved)
            }
            is PlayerViewModel.SaveImageResult.Error -> {
                logcat(LogPriority.ERROR, result.error)
            }
        }
    }

    /**
     * Called from the presenter when a screenshot is set as art or fails.
     * It shows a different message depending on the [result].
     */
    private fun onSetAsArtResult(result: SetAsArt, artType: ArtType) {
        toast(
            when (result) {
                SetAsArt.Success ->
                    when (artType) {
                        ArtType.Cover -> MR.strings.cover_updated
                        ArtType.Background -> AYMR.strings.background_updated
                        ArtType.Thumbnail -> AYMR.strings.thumbnail_updated
                    }
                SetAsArt.AddToLibraryFirst -> MR.strings.notification_first_add_to_library
                SetAsArt.Error -> MR.strings.notification_cover_update_failed
            },
        )
    }

    // TODO: exception java.util.ConcurrentModificationException:
    //  UPDATE: MAY HAVE BEEN FIXED
    // at java.lang.Object java.util.ArrayList$Itr.next() (ArrayList.java:860)
    // at void eu.kanade.tachiyomi.ui.player.PlayerActivity.fileLoaded() (PlayerActivity.kt:1874)
    // at void eu.kanade.tachiyomi.ui.player.PlayerActivity.event(int) (PlayerActivity.kt:1566)
    // at void is.xyz.mpv.MPVLib.event(int) (MPVLib.java:86)
    private suspend fun fileLoaded(playbackId: Int) {
        if (player.isExiting || playbackId != currentPlaybackId) return
        viewModel.resetChapterSkipState()
        // Start the new file with no chapters from the previous video, then read the chapters
        // mpv embedded in this file. Source timestamps, download segments and AniSkip are added as
        // separate layers so a late chapter-list event can't wipe them and a new quality can't
        // inherit old timings.
        viewModel.resetChaptersForFile()
        viewModel.loadChapters()
        setMpvOptions()
        setMpvMediaTitle()
        setupPlayerOrientation()
        if (player.isExiting || playbackId != currentPlaybackId) return
        setupChapters(playbackId)
        // A downloaded file has none of the source's timestamps; use the ones saved at download.
        // A failure reading segments must never leave chapter skipping/tracks/AniSkip unready.
        try {
            setupDownloadSegments(playbackId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Failed to read downloaded chapter segments" }
        }
        if (player.isExiting || playbackId != currentPlaybackId) return
        viewModel.onChaptersReady()
        chaptersReadyPlaybackId = playbackId
        setupTracks(playbackId)
        if (!canRequestAniSkip(playbackId)) return

        // Request immediately instead of waiting for mpv's duration: some HLS qualities never
        // report it. The episode length or 0 lets AniSkip return its entries; if the real player
        // duration arrives later, requestAniSkip refreshes once with it.
        val playerDuration = currentEpisodeDurationSeconds()?.toInt()?.takeIf { it > 0 }
            ?: viewModel.duration.value.takeIf { it > 0 }?.toInt()
        val fallbackDuration = episodeDurationSecondsFromMillis(
            viewModel.currentEpisode.value?.total_seconds ?: 0L,
        )
        requestAniSkip(
            playbackId,
            playerDuration ?: fallbackDuration,
            fromPlayer = playerDuration != null,
        )
    }

    private fun canRequestAniSkip(playbackId: Int, fromPlayer: Boolean = false): Boolean {
        if (player.isExiting || playbackId != currentPlaybackId) return false
        if (playbackId != chaptersReadyPlaybackId) return false
        if (aniSkipRequestedPlaybackId == playbackId) {
            // A fallback length is refined once when mpv finally reports the real duration.
            if (!fromPlayer || aniSkipUsedPlayerDuration) return false
        }
        if (!viewModel.introSkipEnabled || viewModel.isCarouselMode.value) return false
        if (!playerPreferences.aniSkipEnabled().get()) return false
        if (
            playerPreferences.disableAniSkipOnChapters().get() &&
            viewModel.chapters.value.any { it.chapterType != ChapterType.Other }
        ) {
            return false
        }
        return viewModel.currentEpisode.value?.id != null
    }

    /**
     * Fetches AniSkip for [playbackId] and merges the result only if that same file is still the
     * one handed to mpv. A fallback length can be refined once when mpv reports the real duration.
     */
    @Synchronized
    private fun requestAniSkip(playbackId: Int, duration: Int, fromPlayer: Boolean = false) {
        if (duration < 0 || !canRequestAniSkip(playbackId, fromPlayer)) return
        val episodeId = viewModel.currentEpisode.value?.id ?: return
        val hadPlayerDuration = fromPlayer && duration > 0
        val requestDuration = duration.takeIf { it > 0 }
        val generation = ++aniSkipRequestGeneration
        aniSkipJob?.cancel()
        aniSkipJob = viewModel.viewModelScope.launchIO {
            var response: AniSkipResult? = null
            for (attempt in 0..1) {
                if (generation != aniSkipRequestGeneration) return@launchIO
                if (player.isExiting || playbackId != currentPlaybackId) return@launchIO
                if (viewModel.currentEpisode.value?.id != episodeId) return@launchIO
                response = runCatching { viewModel.aniSkipResponse(requestDuration) }.getOrNull()
                if (!response?.stamps.isNullOrEmpty()) break
                if (attempt == 0) delay(1_500)
            }
            val outcome = response?.takeIf { !it.stamps.isNullOrEmpty() } ?: return@launchIO
            val localized = outcome.stamps.map { stamp ->
                val name = stamp.type.getStringRes()?.let(::stringResource) ?: stamp.name
                if (name == stamp.name) stamp else stamp.copy(name = name)
            }
            // mpv may never report a duration on some HLS streams and the extension may not know
            // the episode length either. Only then use the AniSkip upload length so chapters know
            // where the video ends, letting ending skips close/advance instead of dangling.
            val chaptersDuration = requestDuration ?: outcome.episodeLengthSeconds
            currentCoroutineContext().ensureActive()
            if (generation != aniSkipRequestGeneration) return@launchIO
            if (player.isExiting || playbackId != currentPlaybackId) return@launchIO
            if (viewModel.currentEpisode.value?.id != episodeId) return@launchIO
            synchronized(this@PlayerActivity) {
                if (generation != aniSkipRequestGeneration) return@launchIO
                if (player.isExiting || playbackId != currentPlaybackId) return@launchIO
                if (viewModel.currentEpisode.value?.id != episodeId) return@launchIO
                // Mark the request as done only after merging stamps, so a failed or cancelled
                // response can be retried (for example when mpv reports the duration later).
                aniSkipRequestedPlaybackId = playbackId
                aniSkipUsedPlayerDuration = hadPlayerDuration
                viewModel.applyAniSkipTimestamps(localized, chaptersDuration)
            }
        }
    }

    private fun setMpvOptions() {
        if (player.isExiting) return
        val video = viewModel.currentVideo.value ?: return

        // Only check for `MPV_ARGS_TAG` on downloaded videos
        if (listOf("file", "content", "data").none { video.videoUrl.startsWith(it) }) {
            return
        }

        try {
            val metadata = Json.decodeFromString<Map<String, String>>(
                MPVLib.getPropertyString("metadata"),
            )

            val opts = metadata[Video.MPV_ARGS_TAG]
                ?.split(";")
                ?.map { it.split("=", limit = 2) }
                ?: return

            opts.forEach { (option, value) ->
                MPVLib.setPropertyString(option, value)
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to read video metadata" }
        }
    }

    private fun setupTracks(playbackId: Int) {
        if (player.isExiting) return
        viewModel.isLoadingTracks.update { _ -> true }

        val audioTracks = viewModel.currentVideo.value?.audioTracks?.takeIf { it.isNotEmpty() }
        val subtitleTracks = viewModel.currentVideo.value?.subtitleTracks?.takeIf { it.isNotEmpty() }

        if (viewModel.isCarouselMode.value) {
            // Shorts/DASH streams can list many alternative audio and subtitle tracks (several
            // languages each). Waiting for all of them to be added kept the carousel loading
            // spinner up for seconds even after the video was buffered; select the first audio
            // track right away and add the external subtitle tracks in the background.
            MPVLib.setPropertyString("sub-visibility", "no")
            executeMPVCommand(arrayOf("set", "sid", "no"))
            // A failed file can leave audio disabled; let the new file pick its own embedded
            // track and let audio-add select the external one right after.
            executeMPVCommand(arrayOf("set", "aid", "auto"))
            audioTracks?.firstOrNull()?.let { audio ->
                executeMPVCommand(arrayOf("audio-add", audio.url, "select", audio.lang))
            }
            subtitleTracks?.forEach { sub ->
                executeMPVCommand(arrayOf("sub-add", sub.url, "auto", sub.lang))
            }
            viewModel.onCarouselTracksReady()
            return
        }

        // If no external audio or subtitle tracks are present, loadTracks() won't be
        // called and we need to call onFinishLoadingTracks() manually
        if (audioTracks == null && subtitleTracks == null) {
            viewModel.onFinishLoadingTracks()
            return
        }

        audioTracks?.forEachIndexed { index, audio ->
            // Force the first external track: after a quality switch the video can come back
            // with a silent embedded track and `auto` leaves it selected for a few seconds.
            val mode = if (index == 0) "select" else "auto"
            executeMPVCommand(arrayOf("audio-add", audio.url, mode, audio.lang))
        }
        subtitleTracks?.forEach { sub ->
            executeMPVCommand(arrayOf("sub-add", sub.url, "auto", sub.lang))
        }

        viewModel.isLoadingTracks.update { _ -> false }
        // Don't rely only on mpv's track-list event: it can arrive before isLoadingTracks is
        // cleared (then loadTracks skips onFinishLoadingTracks) or be coalesced while switching
        // episodes, leaving the player loading forever and the stall watchdog firing.
        viewModel.loadTracks()
        viewModel.viewModelScope.launchIO {
            delay(500)
            if (!player.isExiting && playbackId == currentPlaybackId) {
                viewModel.loadTracks()
            }
        }
    }

    private fun setupChapters(playbackId: Int) {
        if (player.isExiting || playbackId != currentPlaybackId) return

        val timestamps = viewModel.currentVideo.value?.timestamps?.takeIf { it.isNotEmpty() }
            ?.map { timestamp ->
                if (timestamp.name.isEmpty() && timestamp.type != ChapterType.Other) {
                    timestamp.copy(
                        name = timestamp.type.getStringRes()?.let(::stringResource) ?: "",
                    )
                } else {
                    timestamp
                }
            }
            ?: return

        viewModel.setSourceTimestamps(timestamps, currentEpisodeDurationSeconds()?.toInt())
        viewModel.setChapter(viewModel.pos.value)
    }

    /** Adds the openings/endings stored for a downloaded file that the video has none of yet. */
    private suspend fun setupDownloadSegments(playbackId: Int) {
        if (player.isExiting || playbackId != currentPlaybackId) return
        val video = viewModel.currentVideo.value ?: return
        val episodeId = viewModel.currentEpisode.value?.id ?: return
        val existingTypes = video.timestamps.map { it.type }.toSet() + viewModel.chapters.value.map { it.chapterType }
        val stamps = downloadSegmentStamps.forVideo(episodeId, video, existingTypes)
            .map { it.copy(name = it.type.getStringRes()?.let(::stringResource) ?: "") }
            .takeIf { it.isNotEmpty() }
            ?: return
        // The player may have closed or moved on to another video while the segments were read
        if (
            player.isExiting ||
            playbackId != currentPlaybackId ||
            viewModel.currentEpisode.value?.id != episodeId ||
            viewModel.currentVideo.value != video
        ) {
            return
        }
        viewModel.setDownloadTimestamps(stamps, currentEpisodeDurationSeconds()?.toInt())
        viewModel.setChapter(viewModel.pos.value)
    }

    private fun setMpvMediaTitle() {
        if (player.isExiting) return
        val anime = viewModel.currentAnime.value ?: return
        val episode = viewModel.currentEpisode.value ?: return

        // Write to mpv table
        MPVLib.setPropertyString("user-data/current-anime/episode-title", episode.name)

        val epNumber = episode.episode_number.let { number ->
            if (ceil(number) == floor(number)) number.toInt() else number
        }.toString().padStart(2, '0')

        val title = stringResource(
            AYMR.strings.mpv_media_title,
            anime.title,
            epNumber,
            episode.name,
        )

        MPVLib.setPropertyString("force-media-title", title)
    }

    private fun endFile(eofReached: Boolean) {
        if (viewModel.isCarouselMode.value) return
        if (!eofReached) return
        if (currentFileStartedPlaybackId != currentPlaybackId) return
        // A fallback source that ends almost immediately never really played (it decoded to nothing,
        // e.g. a broken stream). Move on to the next candidate source instead of sitting on a black
        // screen. Scoped to fallback sessions so normal playback is untouched.
        if (viewModel.isPlayingFallback()) {
            val pos = viewModel.pos.value
            val dur = viewModel.duration.value
            val loading = viewModel.isLoadingEpisode.value
            logcat { "F1 fallback: eof in fallback session (pos=$pos dur=$dur loading=$loading)" }
            // A broken stream makes mpv report eof at (or near) the end while the episode never actually
            // finished loading/playing (loading is still true). A genuinely watched video ends with
            // loading=false, and a spurious mid-load eof sits at pos≈0 — neither matches this. When it
            // does, move on to the next candidate source.
            // A file that actually advanced playback (even only for a few seconds) is not a
            // broken stream: loading can still be true while tracks are being added.
            val brokenStream = loading &&
                dur >= 1f &&
                pos >= dur - FALLBACK_END_TOLERANCE_SECONDS &&
                !viewModel.hasPlaybackProgressed()
            if (brokenStream) {
                viewModel.onFallbackPlaybackFailed()
                return
            }
        }
        // Short/odd containers report integer time-pos a second short of the duration at EOF.
        // Keep the end at the full duration so the timer doesn't end at 2/3 or 7/8.
        val totalDuration = viewModel.effectiveDurationSeconds()
        if (totalDuration >= 1f && viewModel.pos.value >= totalDuration - 2f) {
            viewModel.snapPositionToDuration()
        }
        // An end that came long before the duration is a broken stream, not a finished episode.
        if (viewModel.onEndOfFile(currentPlaybackId)) return
        if (!playerPreferences.autoplayEnabled().get()) return
        // mpv flags eof-reached=true spuriously while an episode is still loading or during
        // file transitions (position far from the end). Acting on those would instantly skip
        // to the next episode and loop through the whole list. Only auto-advance once playback
        // has actually reached (near) the end of the current episode.
        val duration = viewModel.effectiveDurationSeconds()
        if (viewModel.isLoadingEpisode.value || duration < 1f) return
        if (viewModel.pos.value < duration - 5f) return
        viewModel.changeEpisode(previous = false, autoPlay = true)
    }
}

/** Suspends until the lifecycle is at least resumed. */
private suspend fun Lifecycle.awaitResumed() {
    if (currentState.isAtLeast(Lifecycle.State.RESUMED)) return
    suspendCancellableCoroutine { continuation ->
        val observer = object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                if (source.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    source.lifecycle.removeObserver(this)
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }
        addObserver(observer)
        continuation.invokeOnCancellation { removeObserver(observer) }
    }
}
