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
 * Code is a mix between PlayerViewModel from mpvKt and the former
 * PlayerViewModel from Aniyomi.
 */

package eu.kanade.tachiyomi.ui.player

import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.entries.anime.interactor.SetAnimeViewerFlags
import eu.kanade.domain.items.episode.model.toDbEpisode
import eu.kanade.domain.source.anime.interactor.GetAnimeIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.track.anime.interactor.TrackEpisode
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.more.settings.screen.player.custombutton.CustomButtonFetchState
import eu.kanade.presentation.more.settings.screen.player.custombutton.getButtons
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.ThumbnailInfo
import eu.kanade.tachiyomi.animesource.model.TileInfo
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.database.models.anime.Episode
import eu.kanade.tachiyomi.data.database.models.anime.isRecognizedNumber
import eu.kanade.tachiyomi.data.database.models.anime.toDomainEpisode
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.anime.model.AnimeDownload
import eu.kanade.tachiyomi.data.saver.Image
import eu.kanade.tachiyomi.data.saver.ImageSaver
import eu.kanade.tachiyomi.data.saver.Location
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.source.anime.ExternalVideoSource
import eu.kanade.tachiyomi.ui.player.cache.VideoCacheProxy
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.getChangedAt
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.EpisodeSourceFallback
import eu.kanade.tachiyomi.ui.player.loader.HosterCache
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterPriority
import eu.kanade.tachiyomi.ui.player.loader.LastPlayedVideo
import eu.kanade.tachiyomi.ui.player.loader.LastPlayedVideoStore
import eu.kanade.tachiyomi.ui.player.loader.RememberedTracks
import eu.kanade.tachiyomi.ui.player.loader.RememberedTracksStore
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipMode
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipPlanner
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.ui.player.utils.EpisodeProgressSaver
import eu.kanade.tachiyomi.ui.player.utils.PlaybackEarlyEndDetector
import eu.kanade.tachiyomi.ui.player.utils.PlaybackStallDetector
import eu.kanade.tachiyomi.ui.player.utils.RememberedTrack
import eu.kanade.tachiyomi.ui.player.utils.TrackSelect
import eu.kanade.tachiyomi.ui.player.utils.subtitle.OpenSubtitlesProvider
import eu.kanade.tachiyomi.ui.player.utils.subtitle.OpenSubtitlesUiState
import eu.kanade.tachiyomi.ui.player.utils.subtitle.RemoteSubtitle
import eu.kanade.tachiyomi.ui.player.utils.subtitle.SubtitleProvider
import eu.kanade.tachiyomi.ui.reader.SaveImageNotifier
import eu.kanade.tachiyomi.util.editBackground
import eu.kanade.tachiyomi.util.editCover
import eu.kanade.tachiyomi.util.editThumbnail
import eu.kanade.tachiyomi.util.episode.filterDownloadedEpisodes
import eu.kanade.tachiyomi.util.lang.byteSize
import eu.kanade.tachiyomi.util.lang.takeBytes
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.cacheImageDir
import eu.kanade.tachiyomi.util.system.DeviceCapabilities
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.Utils
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.anime.interactor.GetAnimeCategories
import tachiyomi.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.domain.custombuttons.model.CustomButton
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.history.anime.interactor.GetNextEpisodes
import tachiyomi.domain.history.anime.interactor.UpsertAnimeHistory
import tachiyomi.domain.history.anime.model.AnimeHistoryUpdate
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.items.episode.interactor.UpdateEpisode
import tachiyomi.domain.items.episode.model.EpisodeUpdate
import tachiyomi.domain.items.episode.service.getEpisodeSort
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.track.anime.interactor.GetAnimeTracks
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.source.local.entries.anime.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.InputStream
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlin.time.Duration.Companion.seconds

private const val STALL_TIMEOUT_SECONDS = 30
private const val PRELOAD_NEXT_EPISODE_PROGRESS = 0.75f
private const val PRELOAD_NEXT_EPISODE_HOSTERS = 3

class PlayerViewModelProviderFactory(
    private val activity: PlayerActivity,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        return PlayerViewModel(activity, extras.createSavedStateHandle()) as T
    }
}

class PlayerViewModel @JvmOverloads constructor(
    private val activity: PlayerActivity,
    private val savedState: SavedStateHandle,
    private val sourceManager: AnimeSourceManager = Injekt.get(),
    private val downloadManager: AnimeDownloadManager = Injekt.get(),
    private val imageSaver: ImageSaver = Injekt.get(),
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
    private val trackPreferences: TrackPreferences = Injekt.get(),
    private val trackEpisode: TrackEpisode = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getNextEpisodes: GetNextEpisodes = Injekt.get(),
    private val getEpisodesByAnimeId: GetEpisodesByAnimeId = Injekt.get(),
    private val getAnimeCategories: GetAnimeCategories = Injekt.get(),
    private val getTracks: GetAnimeTracks = Injekt.get(),
    private val upsertHistory: UpsertAnimeHistory = Injekt.get(),
    private val updateEpisode: UpdateEpisode = Injekt.get(),
    private val setAnimeViewerFlags: SetAnimeViewerFlags = Injekt.get(),
    internal val playerPreferences: PlayerPreferences = Injekt.get(),
    internal val gesturePreferences: GesturePreferences = Injekt.get(),
    private val basePreferences: BasePreferences = Injekt.get(),
    private val getCustomButtons: GetCustomButtons = Injekt.get(),
    private val trackSelect: TrackSelect = Injekt.get(),
    private val getIncognitoState: GetAnimeIncognitoState = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    uiPreferences: UiPreferences = Injekt.get(),
) : ViewModel() {

    private val _currentPlaylist = MutableStateFlow<List<Episode>>(emptyList())
    val currentPlaylist = _currentPlaylist.asStateFlow()

    private val _hasPreviousEpisode = MutableStateFlow(false)
    val hasPreviousEpisode = _hasPreviousEpisode.asStateFlow()

    private val _hasNextEpisode = MutableStateFlow(false)
    val hasNextEpisode = _hasNextEpisode.asStateFlow()

    private val _currentEpisode = MutableStateFlow<Episode?>(null)
    val currentEpisode = _currentEpisode.asStateFlow()

    // Guards the watch counter so an episode is counted at most once per time it's opened.
    private var countedEpisodeId: Long? = null
    private var aniSkipFetchedEpisodeId: Long? = null

    private val _currentAnime = MutableStateFlow<Anime?>(null)
    val currentAnime = _currentAnime.asStateFlow()

    private val _currentSource = MutableStateFlow<AnimeSource?>(null)
    val currentSource = _currentSource.asStateFlow()

    private val _isEpisodeOnline = MutableStateFlow(false)
    val isEpisodeOnline = _isEpisodeOnline.asStateFlow()

    private val _isLoadingEpisode = MutableStateFlow(false)
    val isLoadingEpisode = _isLoadingEpisode.asStateFlow()

    private val _currentDecoder = MutableStateFlow(getDecoderFromValue(MPVLib.getPropertyString("hwdec")))
    val currentDecoder = _currentDecoder.asStateFlow()

    val mediaTitle = MutableStateFlow("")
    val animeTitle = MutableStateFlow("")

    val isLoading = MutableStateFlow(true)
    val playbackSpeed = MutableStateFlow(playerPreferences.playerSpeed().get())

    private val _subtitleTracks = MutableStateFlow<List<VideoTrack>>(emptyList())
    val subtitleTracks = _subtitleTracks.asStateFlow()
    private val _selectedSubtitles = MutableStateFlow(Pair(-1, -1))
    val selectedSubtitles = _selectedSubtitles.asStateFlow()

    private val _audioTracks = MutableStateFlow<List<VideoTrack>>(emptyList())
    val audioTracks = _audioTracks.asStateFlow()
    private val _selectedAudio = MutableStateFlow(-1)
    val selectedAudio = _selectedAudio.asStateFlow()

    val isLoadingTracks = MutableStateFlow(true)

    private val _hosterList = MutableStateFlow<List<Hoster>>(emptyList())
    val hosterList = _hosterList.asStateFlow()
    private val _isLoadingHosters = MutableStateFlow(true)
    val isLoadingHosters = _isLoadingHosters.asStateFlow()
    private val _hosterState = MutableStateFlow<List<HosterState>>(emptyList())
    val hosterState = _hosterState.asStateFlow()
    private val _hosterExpandedList = MutableStateFlow<List<Boolean>>(emptyList())
    val hosterExpandedList = _hosterExpandedList.asStateFlow()
    private val _selectedHosterVideoIndex = MutableStateFlow(Pair(-1, -1))
    val selectedHosterVideoIndex = _selectedHosterVideoIndex.asStateFlow()
    private val _currentVideo = MutableStateFlow<Video?>(null)
    val currentVideo = _currentVideo.asStateFlow()

    // Remembered subtitle/audio choices per source, written in pick order off the main thread.
    private val trackChoiceWrites = Channel<Pair<Long, (RememberedTracks) -> RememberedTracks>>(Channel.UNLIMITED)

    // Playback-failure detection. The id changes every time a video is handed to mpv, so an error
    // or an early end from a previous video can't affect the new one.
    @Volatile
    var playbackId = 0
        private set
    private val failedPlaybackId = AtomicInteger(-1)
    private val videoSelectionMutex = Mutex()
    private val stallDetector = PlaybackStallDetector(STALL_TIMEOUT_SECONDS)
    private val earlyEndDetector = PlaybackEarlyEndDetector()
    private var stallWatchdogJob: Job? = null
    private var preloadedEpisodeId: Long? = null
    private var downloadedSwitchEpisodeId: Long? = null

    private val _chapters = MutableStateFlow<List<IndexedSegment>>(emptyList())
    val chapters = _chapters.asStateFlow()
    private val _currentChapter = MutableStateFlow<IndexedSegment?>(null)
    val currentChapter = _currentChapter.asStateFlow()
    private val _skipIntroText = MutableStateFlow<String?>(null)
    val skipIntroText = _skipIntroText.asStateFlow()

    // Live speed while the press-and-hold fast-forward gesture is active (null when not holding).
    private val _holdSpeed = MutableStateFlow<Float?>(null)
    val holdSpeed = _holdSpeed.asStateFlow()
    fun updateHoldSpeed(speed: Float?) {
        _holdSpeed.value = speed
    }

    private val _pos = MutableStateFlow(0f)
    val pos = _pos.asStateFlow()

    private val _seekPosition = MutableStateFlow(0f)
    val seekPosition = _seekPosition.asStateFlow()

    private val _isSeeking = MutableStateFlow(false)
    val isSeeking = _isSeeking.asStateFlow()

    private val _thumbnailImage = MutableStateFlow<ImageBitmap?>(null)
    val thumbnailImage = _thumbnailImage.asStateFlow()

    private val thumbnailInfo = MutableStateFlow<ThumbnailInfo?>(null)
    private val thumbnailTileCache =
        object : LinkedHashMap<Int, Bitmap>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bitmap>?) = size > 3
        }
    private var thumbnailFetchJob: Job? = null

    val duration = MutableStateFlow(0f)

    private val _readAhead = MutableStateFlow(0f)
    val readAhead = _readAhead.asStateFlow()

    private val _paused = MutableStateFlow(false)
    val paused = _paused.asStateFlow()

    // False because the video shouldn't start paused
    private val _pausedState = MutableStateFlow<Boolean?>(false)
    val pausedState = _pausedState.asStateFlow()

    private val _controlsShown = MutableStateFlow(!playerPreferences.hideControls().get())
    val controlsShown = _controlsShown.asStateFlow()
    private val _seekBarShown = MutableStateFlow(!playerPreferences.hideControls().get())
    val seekBarShown = _seekBarShown.asStateFlow()
    private val _areControlsLocked = MutableStateFlow(false)
    val areControlsLocked = _areControlsLocked.asStateFlow()

    val playerUpdate = MutableStateFlow<PlayerUpdates>(PlayerUpdates.None)
    val isBrightnessSliderShown = MutableStateFlow(false)
    val isVolumeSliderShown = MutableStateFlow(false)
    val currentBrightness = MutableStateFlow(
        runCatching {
            Settings.System.getFloat(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
                .normalize(0f, 255f, 0f, 1f)
        }.getOrElse { 0f },
    )
    val currentVolume = MutableStateFlow(activity.audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))
    val currentMPVVolume = MutableStateFlow(MPVLib.getPropertyInt("volume"))
    var volumeBoostCap: Int = MPVLib.getPropertyInt("volume-max")

    // Pair(startingPosition, seekAmount)
    val gestureSeekAmount = MutableStateFlow<Pair<Int, Int>?>(null)

    val sheetShown = MutableStateFlow(Sheets.None)
    val panelShown = MutableStateFlow(Panels.None)
    val dialogShown = MutableStateFlow<Dialogs>(Dialogs.None)

    private val subtitleProvider: SubtitleProvider = OpenSubtitlesProvider()

    // OpenSubtitles search dialog state; null means hidden.
    private val _openSubtitlesState = MutableStateFlow<OpenSubtitlesUiState?>(null)
    val openSubtitlesState = _openSubtitlesState.asStateFlow()

    private val _dismissSheet = MutableStateFlow(false)
    val dismissSheet = _dismissSheet.asStateFlow()

    private val _seekText = MutableStateFlow<String?>(null)
    val seekText = _seekText.asStateFlow()
    private val _doubleTapSeekAmount = MutableStateFlow(0)
    val doubleTapSeekAmount = _doubleTapSeekAmount.asStateFlow()
    private val _isSeekingForwards = MutableStateFlow(false)
    val isSeekingForwards = _isSeekingForwards.asStateFlow()

    private var timerJob: Job? = null
    private val _remainingTime = MutableStateFlow(0)
    val remainingTime = _remainingTime.asStateFlow()

    val cachePath: String = activity.cacheDir.path

    private val _customButtons = MutableStateFlow<CustomButtonFetchState>(CustomButtonFetchState.Loading)
    val customButtons = _customButtons.asStateFlow()

    private val _primaryButtonTitle = MutableStateFlow("")
    val primaryButtonTitle = _primaryButtonTitle.asStateFlow()

    private val _primaryButton = MutableStateFlow<CustomButton?>(null)
    val primaryButton = _primaryButton.asStateFlow()

    init {
        viewModelScope.launchIO {
            for ((sourceId, change) in trackChoiceWrites) {
                RememberedTracksStore.shared(activity).update(sourceId, change)
            }
        }
        viewModelScope.launchIO {
            downloadManager.downloadCompleted.collect { download ->
                val episode = currentEpisode.value ?: return@collect
                if (download.episode.id != episode.id) return@collect
                if (downloadedSwitchEpisodeId == episode.id) return@collect
                downloadedSwitchEpisodeId = episode.id
                if (playerPreferences.playFinishedDownload().get() && currentVideo.value != null) {
                    playDownloadedVideo(download)
                }
            }
        }
        viewModelScope.launchIO {
            try {
                val buttons = getCustomButtons.getAll()
                buttons.firstOrNull { it.isFavorite }?.let {
                    _primaryButton.update { _ -> it }
                    // If the button text is not empty, it has been set buy a lua script in which
                    // case we don't want to override it
                    if (_primaryButtonTitle.value.isEmpty()) {
                        setPrimaryCustomButtonTitle(it)
                    }
                }
                activity.setupCustomButtons(buttons)
                _customButtons.update { _ -> CustomButtonFetchState.Success(buttons.toImmutableList()) }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                _customButtons.update { _ -> CustomButtonFetchState.Error(e.message ?: "Unable to fetch buttons") }
            }
        }
    }

    /**
     * Starts a sleep timer/cancels the current timer if [seconds] is less than 1.
     */
    fun startTimer(seconds: Int) {
        timerJob?.cancel()
        _remainingTime.value = seconds
        if (seconds < 1) return
        timerJob = viewModelScope.launch {
            for (time in seconds downTo 0) {
                _remainingTime.value = time
                delay(1000)
            }
            pause()
            withUIContext { Injekt.get<Application>().toast(AYMR.strings.toast_sleep_timer_ended) }
        }
    }

    fun isEpisodeOnline(): Boolean? {
        val anime = currentAnime.value ?: return null
        val episode = currentEpisode.value ?: return null
        val source = currentSource.value ?: return null
        return source is AnimeHttpSource &&
            !EpisodeLoader.isDownload(
                episode.toDomainEpisode()!!,
                anime,
            )
    }

    fun updateIsLoadingEpisode(value: Boolean) {
        _isLoadingEpisode.update { _ -> value }
    }

    private fun updateEpisodeList(episodeList: List<Episode>) {
        _currentPlaylist.update { _ -> filterEpisodeList(episodeList) }
    }

    fun getDecoder() {
        _currentDecoder.update { getDecoderFromValue(activity.player.hwdecActive) }
    }

    fun updateDecoder(decoder: Decoder) {
        // WSA's MediaCodec cannot provide a CPU-readable surface; keep hardware decoding off.
        val forcedSoftware = DeviceCapabilities.isWindowsSubsystemForAndroid && decoder != Decoder.SW
        MPVLib.setPropertyString("hwdec", if (forcedSoftware) Decoder.SW.value else decoder.value)
    }

    val getTrackLanguage: (Int) -> String = {
        if (it != -1) {
            MPVLib.getPropertyString("track-list/$it/lang") ?: ""
        } else {
            activity.stringResource(MR.strings.off)
        }
    }
    val getTrackTitle: (Int) -> String = {
        if (it != -1) {
            MPVLib.getPropertyString("track-list/$it/title") ?: ""
        } else {
            activity.stringResource(MR.strings.off)
        }
    }
    val getTrackMPVId: (Int) -> Int = {
        if (it != -1) {
            MPVLib.getPropertyInt("track-list/$it/id")
        } else {
            -1
        }
    }
    val getTrackType: (Int) -> String? = {
        MPVLib.getPropertyString("track-list/$it/type")
    }

    private var trackLoadingJob: Job? = null
    fun loadTracks() {
        trackLoadingJob?.cancel()
        trackLoadingJob = viewModelScope.launch {
            val possibleTrackTypes = listOf("audio", "sub")
            val subTracks = mutableListOf<VideoTrack>()
            val audioTracks = mutableListOf(
                VideoTrack(-1, activity.stringResource(MR.strings.off), null),
            )
            try {
                val tracksCount = MPVLib.getPropertyInt("track-list/count") ?: 0
                for (i in 0..<tracksCount) {
                    val type = getTrackType(i)
                    if (!possibleTrackTypes.contains(type) || type == null) continue
                    when (type) {
                        "sub" -> subTracks.add(VideoTrack(getTrackMPVId(i), getTrackTitle(i), getTrackLanguage(i)))
                        "audio" -> audioTracks.add(VideoTrack(getTrackMPVId(i), getTrackTitle(i), getTrackLanguage(i)))
                        else -> error("Unrecognized track type")
                    }
                }
            } catch (e: NullPointerException) {
                logcat(LogPriority.ERROR) { "Couldn't load tracks, probably cause mpv was destroyed" }
                return@launch
            }
            _subtitleTracks.update { subTracks }
            _audioTracks.update { audioTracks }

            if (!isLoadingTracks.value) {
                onFinishLoadingTracks()
            }
        }
    }

    /**
     * When all subtitle/audio tracks are loaded, select the preferred one based on preferences,
     * or select the first one in the list if trackSelect fails.
     */
    fun onFinishLoadingTracks() {
        val remembered = rememberedTracks()
        if (remembered.subtitle?.off == true && subtitleTracks.value.isNotEmpty()) {
            activity.player.sid = -1
            activity.player.secondarySid = -1
            updateSubtitle(-1, -1)
        } else {
            val preferredSubtitle = remembered.subtitle?.findIn(subtitleTracks.value)
                ?: trackSelect.getPreferredTrackIndex(subtitleTracks.value)
            (preferredSubtitle ?: subtitleTracks.value.firstOrNull())?.let {
                activity.player.sid = it.id
                activity.player.secondarySid = -1
            }
        }

        val rememberedAudio = remembered.audio?.findIn(audioTracks.value.filter { it.id != -1 })
        if (remembered.audio?.off == true) {
            activity.player.aid = -1
            updateAudio(-1)
        } else {
            val preferredAudio = rememberedAudio
                ?: trackSelect.getPreferredTrackIndex(audioTracks.value, subtitle = false)
                ?: audioTracks.value.firstOrNull { it.id != -1 }
            preferredAudio?.let {
                activity.player.aid = it.id
            }
        }

        isLoadingTracks.update { _ -> true }
        logcat(LogPriority.INFO) {
            "Tracks loaded: subs=${subtitleTracks.value.size} audio=${audioTracks.value.size} " +
                "aid=${activity.player.aid} sid=${activity.player.sid}"
        }
        updateIsLoadingEpisode(false)
        setPausedState()
    }

    /** The tracks last picked in this source, unless remembering them is turned off. */
    private fun rememberedTracks(): RememberedTracks {
        val sourceId = currentSource.value?.id ?: return RememberedTracks()
        if (!playerPreferences.rememberTrackChoices().get()) return RememberedTracks()
        return RememberedTracksStore.shared(activity).get(sourceId)
    }

    private fun rememberTracks(change: (RememberedTracks) -> RememberedTracks) {
        val sourceId = currentSource.value?.id ?: return
        if (!playerPreferences.rememberTrackChoices().get()) return
        // One writer in pick order, and not cancelled when the player closes right after a pick.
        trackChoiceWrites.trySend(sourceId to change)
    }

    @Immutable
    data class VideoTrack(
        val id: Int,
        val name: String,
        val language: String?,
    )

    fun loadChapters() {
        val chapters = mutableListOf<IndexedSegment>()
        val count = MPVLib.getPropertyInt("chapter-list/count")!!
        for (i in 0 until count) {
            val title = MPVLib.getPropertyString("chapter-list/$i/title")
            val time = MPVLib.getPropertyInt("chapter-list/$i/time")!!
            chapters.add(
                IndexedSegment(
                    name = title,
                    start = time.toFloat(),
                    index = 0,
                ),
            )
        }
        updateChapters(chapters.sortedBy { it.start })
    }

    fun updateChapters(chapters: List<IndexedSegment>) {
        _chapters.update { _ -> chapters }
    }

    fun selectChapter(index: Int) {
        val time = chapters.value[index].start
        seekTo(time.toInt())
    }

    fun updateChapter(index: Long) {
        if (chapters.value.isEmpty() || index == -1L) return
        _currentChapter.update { chapters.value.getOrNull(index.toInt()) ?: return }
    }

    fun addAudio(uri: Uri) {
        val url = uri.toString()
        val isContentUri = url.startsWith("content://")
        val path = (if (isContentUri) uri.openContentFd(activity) else url)
            ?: return
        val name = if (isContentUri) uri.getFileName(activity) else null
        if (name == null) {
            MPVLib.command(arrayOf("audio-add", path, "cached"))
        } else {
            MPVLib.command(arrayOf("audio-add", path, "cached", name))
        }
    }

    fun selectAudio(id: Int) {
        activity.player.aid = id
        if (id == -1) {
            rememberTracks { it.copy(audio = RememberedTrack.OFF) }
        } else {
            audioTracks.value.firstOrNull { it.id == id }?.let { track ->
                rememberTracks { it.copy(audio = RememberedTrack.of(track)) }
            }
        }
    }

    fun updateAudio(id: Int) {
        _selectedAudio.update { id }
    }

    fun addSubtitle(uri: Uri) {
        val url = uri.toString()
        val isContentUri = url.startsWith("content://")
        val path = (if (isContentUri) uri.openContentFd(activity) else url)
            ?: return
        val name = if (isContentUri) uri.getFileName(activity) else null
        if (name == null) {
            MPVLib.command(arrayOf("sub-add", path, "cached"))
        } else {
            MPVLib.command(arrayOf("sub-add", path, "cached", name))
        }
    }

    fun selectSub(id: Int) {
        val selectedSubs = selectedSubtitles.value
        _selectedSubtitles.update {
            when (id) {
                selectedSubs.first -> Pair(selectedSubs.second, -1)
                selectedSubs.second -> Pair(selectedSubs.first, -1)
                else -> {
                    if (selectedSubs.first != -1) {
                        Pair(selectedSubs.first, id)
                    } else {
                        Pair(id, -1)
                    }
                }
            }
        }
        activity.player.secondarySid = _selectedSubtitles.value.second
        activity.player.sid = _selectedSubtitles.value.first

        val primary = _selectedSubtitles.value.first
        if (primary == -1) {
            rememberTracks { it.copy(subtitle = RememberedTrack.OFF) }
        } else {
            subtitleTracks.value.firstOrNull { it.id == primary }?.let { track ->
                rememberTracks { it.copy(subtitle = RememberedTrack.of(track)) }
            }
        }
    }

    fun updateSubtitle(sid: Int, secondarySid: Int) {
        _selectedSubtitles.update { Pair(sid, secondarySid) }
    }

    /** Preferred subtitle languages (ISO 639-1) for OpenSubtitles: device language + English. */
    private fun openSubtitlesLanguages(): List<String> {
        val device = runCatching { Locale.getDefault().language }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        return listOfNotNull(device, "en").distinct()
    }

    fun searchOpenSubtitles() {
        val anime = currentAnime.value ?: return
        val episodeNumber = currentEpisode.value?.episode_number
            ?.takeIf { it > 0f }
            ?.toInt()

        _openSubtitlesState.update { OpenSubtitlesUiState.Loading }
        viewModelScope.launchIO {
            try {
                val results = subtitleProvider.search(
                    query = anime.title,
                    languages = openSubtitlesLanguages(),
                    season = null,
                    episode = episodeNumber,
                )
                _openSubtitlesState.update {
                    if (results.isEmpty()) {
                        OpenSubtitlesUiState.Empty
                    } else {
                        OpenSubtitlesUiState.Results(results)
                    }
                }
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "OpenSubtitles search failed" }
                _openSubtitlesState.update { OpenSubtitlesUiState.Error }
            }
        }
    }

    fun downloadOpenSubtitle(subtitle: RemoteSubtitle) {
        viewModelScope.launchIO {
            try {
                val bytes = subtitleProvider.download(subtitle)

                val dir = File(cachePath, "opensubtitles").apply { mkdirs() }
                val extension = subtitle.format.ifBlank { "srt" }
                val base = subtitle.fileName.ifBlank { "subtitle" }
                    .substringBeforeLast('.')
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .take(80)
                val file = File(dir, "${System.currentTimeMillis()}_$base.$extension")
                file.writeBytes(bytes)

                withUIContext {
                    // Build args without empty trailing values (mpv positional args).
                    val args = mutableListOf("sub-add", file.path, "select")
                    if (subtitle.fileName.isNotBlank()) {
                        args.add(subtitle.fileName)
                        if (subtitle.languageCode.isNotBlank()) args.add(subtitle.languageCode)
                    }
                    MPVLib.command(args.toTypedArray())

                    // Explicitly select the freshly added track and make sure subs are visible,
                    // instead of relying only on the "select" flag.
                    val newSid = lastSubtitleTrackId()
                    if (newSid != null) {
                        MPVLib.setPropertyBoolean("sub-visibility", true)
                        activity.player.sid = newSid
                        updateSubtitle(newSid, activity.player.secondarySid)
                    }
                    logcat(LogPriority.INFO) {
                        "OpenSubtitles added ${file.name} (${file.length()} bytes), sid=$newSid"
                    }
                }
                loadTracks()

                _openSubtitlesState.update { null }
                withUIContext {
                    activity.toast(activity.stringResource(AYMR.strings.player_opensubtitles_added))
                }
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "OpenSubtitles download failed" }
                withUIContext {
                    activity.toast(activity.stringResource(AYMR.strings.player_opensubtitles_error))
                }
            }
        }
    }

    fun dismissOpenSubtitles() {
        _openSubtitlesState.update { null }
    }

    /** Returns the mpv id of the last subtitle track (the most recently added one), or null. */
    private fun lastSubtitleTrackId(): Int? {
        val count = MPVLib.getPropertyInt("track-list/count") ?: return null
        var lastSubId: Int? = null
        for (i in 0 until count) {
            if (MPVLib.getPropertyString("track-list/$i/type") == "sub") {
                MPVLib.getPropertyInt("track-list/$i/id")?.let { lastSubId = it }
            }
        }
        return lastSubId
    }

    fun updatePlayBackPos(pos: Float): Boolean {
        stallDetector.onPosition(pos)
        // An unasked jump to the last frame is not watched time; ignore it for progress/history.
        if (!earlyEndDetector.onPosition(pos)) return false
        onSecondReached(pos.toInt(), duration.value.toInt())
        _pos.update { pos }
        maybePreloadNextEpisode(pos)
        return true
    }

    /**
     * Some containers (animated AVIF, for example) report an integer time-pos one second short of
     * the duration at EOF. Show the end at the full duration instead of 7/8 or 2/3.
     */
    fun snapPositionToDuration() {
        val total = duration.value
        if (total > 0f) _pos.update { total }
    }

    /**
     * Called by the activity right before it hands a video to mpv, so errors reported for the
     * previous file can be told apart from the new one.
     *
     * @return the [playbackId] of the new video.
     */
    fun onVideoHandedToPlayer(): Int = synchronized(stallDetector) {
        stallWatchdogJob?.cancel()
        // Before mpv gets the file, so its first playback restart is never missed
        stallDetector.start()
        earlyEndDetector.start()
        failedPlaybackId.set(-1)
        duration.update { 0f }
        ++playbackId
    }

    /**
     * Watches the video handed to mpv as [playbackId]. A dead stream doesn't always end with an
     * error: mpv can keep waiting for data while the player sits at the start. A video that shows
     * no playback progress for [STALL_TIMEOUT_SECONDS] is stopped and handled like a playback
     * error.
     */
    fun startStallWatchdog(playbackId: Int) {
        synchronized(stallDetector) {
            // A newer video was handed to mpv in the meantime
            if (playbackId != this.playbackId) return
            stallWatchdogJob?.cancel()
            stallWatchdogJob = viewModelScope.launch {
                while (stallDetector.isActive) {
                    delay(1.seconds)
                    // The player pauses itself while a video loads; only a pause after that is the user's
                    val pausedByUser = (paused.value && !isLoadingEpisode.value) || activity.isInPictureInPictureMode
                    if (stallDetector.tick(pausedByUser)) {
                        activity.runOnUiThread { MPVLib.command(arrayOf("stop")) }
                        onPlaybackError(
                            playbackId,
                            activity.stringResource(AYMR.strings.player_video_stalled, STALL_TIMEOUT_SECONDS),
                        )
                        break
                    }
                }
            }
        }
    }

    private fun stopStallWatchdog() {
        synchronized(stallDetector) {
            stallWatchdogJob?.cancel()
            stallDetector.stop()
        }
    }

    /** The player went to the background (not picture-in-picture), where mpv is paused. */
    fun suspendStallWatchdog() {
        stallDetector.suspend()
    }

    fun resumeStallWatchdog() {
        stallDetector.resume()
    }

    /** mpv is still opening the current video and received part of it, such as an HLS playlist. */
    fun onLoadingProgress() {
        stallDetector.onLoadingProgress()
    }

    /** mpv is ready to play the video handed to it as [playbackId] from [position]. */
    fun onPlaybackRestart(playbackId: Int, position: Float) {
        if (playbackId != this.playbackId) return
        stallDetector.onPlaybackRestart(position)
        earlyEndDetector.onPlaybackRestart(position)
    }

    /** The video just handed to mpv starts playing from [seconds]. */
    fun onVideoStartSet(seconds: Float) {
        earlyEndDetector.onStartPosition(seconds)
    }

    /**
     * mpv reached the end of the video handed to it as [playbackId]. An end that came long before
     * the video's duration is a broken stream: it's handled as a playback error instead of
     * finishing the episode.
     *
     * @return whether the end was handled as an error.
     */
    fun onEndOfFile(playbackId: Int): Boolean {
        if (playbackId != this.playbackId || !playerPreferences.treatEarlyEndAsError().get()) return false
        // Some HLS streams never report a duration; fall back to the duration stored for the episode.
        val expectedDuration = duration.value.takeIf { it > 0f }
            ?: (currentEpisode.value?.total_seconds ?: 0L).toFloat()
        if (expectedDuration < 1f) return false
        // A spurious eof during a transition stays at the start; only an end after real progress counts.
        if (isLoadingEpisode.value && pos.value < 1f) return false
        if (!earlyEndDetector.endedEarly(expectedDuration)) return false
        // mpv pauses at the end of a file (keep-open), and the next video it loads would stay paused.
        if (playerPreferences.switchOnFailure().get()) unpause()
        onPlaybackError(playbackId, activity.stringResource(AYMR.strings.player_video_ended_early))
        return true
    }

    /**
     * Called when mpv fails to open or play a video. Only the first error of the current video is
     * handled: it's marked as failed, its cached links are dropped and, if enabled, playback
     * continues with the next video in order.
     *
     * @return whether the error belonged to the current playback.
     */
    fun onPlaybackError(playbackId: Int, message: String): Boolean {
        if (playbackId != this.playbackId) return false
        if (!failedPlaybackId.compareAndSet(-1, playbackId)) return failedPlaybackId.get() == playbackId
        logcat(LogPriority.ERROR) {
            "Playback error (id=$playbackId): $message " +
                "(pos=${pos.value}, duration=${duration.value}, audio=${audioTracks.value.size}, " +
                "subs=${subtitleTracks.value.size})"
        }
        stopStallWatchdog()
        activity.showToast(message)

        val (hosterIdx, videoIdx) = _selectedHosterVideoIndex.value
        val source = currentSource.value ?: return true
        val selectedState = _hosterState.value.getOrNull(hosterIdx) as? HosterState.Ready
        val failedVideo = selectedState?.videoList?.getOrNull(videoIdx)

        // Nothing is selected when the list was reloaded under a video that was already playing.
        if (failedVideo != null && selectedState != null) {
            _hosterState.updateAt(
                hosterIdx,
                selectedState.getChangedAt(videoIdx, failedVideo, Video.State.ERROR),
            )
            hosterList.value.getOrNull(hosterIdx)?.let { failedHoster ->
                val episodeUrl = currentEpisode.value?.url.orEmpty()
                if (episodeUrl.isNotEmpty()) {
                    HosterCache.shared().invalidateVideos(source.id, failedHoster, episodeUrl)
                }
            }
        }

        if (!playerPreferences.switchOnFailure().get()) {
            updateIsLoadingEpisode(false)
            return true
        }

        viewModelScope.launchIO {
            videoSelectionMutex.withLock {
                _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
                val currentState = _hosterState.value.getOrNull(hosterIdx) as? HosterState.Ready
                if (failedVideo != null &&
                    currentState != null &&
                    currentState.name != Hoster.NO_HOSTER_LIST &&
                    HosterLoader.failsWholeHoster(message)
                ) {
                    _hosterState.updateAt(hosterIdx, HosterLoader.withUntriedFailed(currentState))
                }
                val next = HosterLoader.selectNextInOrder(_hosterState.value)
                var candidate = next
                var attempts = 0
                while (candidate != null && candidate.first != -1 && attempts++ < 50) {
                    val state = _hosterState.value[candidate.first] as HosterState.Ready
                    activity.showToast(
                        activity.stringResource(AYMR.strings.player_hoster_switching, state.name),
                    )
                    logcat(LogPriority.INFO) {
                        "Switching to ${state.name}: ${state.videoList.getOrNull(candidate.second)?.videoTitle}"
                    }
                    val loaded = try {
                        loadVideo(
                            currentSource.value,
                            state.videoList[candidate.second],
                            candidate.first,
                            candidate.second,
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        logcat(LogPriority.ERROR, e) { "Failed to load the next video" }
                        false
                    }
                    if (loaded) return@withLock
                    // loadVideo marks the failed video as ERROR; keep trying the next candidate.
                    candidate = HosterLoader.selectNextInOrder(_hosterState.value)
                }

                val anime = currentAnime.value
                val episode = currentEpisode.value?.toDomainEpisode()
                if (anime != null && episode != null && tryPlayFromFallbackSource(anime, episode)) {
                    loadHosters(currentSource.value!!, currentHosterList.orEmpty(), -1, 0)
                    return@withLock
                }

                updateIsLoadingEpisode(false)
                activity.showToast(activity.stringResource(AYMR.strings.no_available_videos))
            }
        }
        return true
    }

    /** Near the end of the episode, resolve the next one so it opens faster. */
    private fun maybePreloadNextEpisode(position: Float) {
        if (!playerPreferences.preloadNextEpisode().get()) return
        val duration = duration.value
        if (duration <= 0f || position < duration * PRELOAD_NEXT_EPISODE_PROGRESS) return
        val anime = currentAnime.value ?: return
        val source = currentSource.value ?: return
        val index = getCurrentEpisodeIndex()
        if (index < 0) return
        val next = currentPlaylist.value.getOrNull(index + 1) ?: return
        if (next.id == null || next.id == preloadedEpisodeId) return
        val nextDomain = next.toDomainEpisode() ?: return
        preloadedEpisodeId = next.id
        viewModelScope.launchIO {
            runCatching {
                val hosters = EpisodeLoader.getHosters(nextDomain, anime, source)
                // Warm the link cache for the first servers, without resolving/playing anything.
                hosters.take(PRELOAD_NEXT_EPISODE_HOSTERS).forEach { hoster ->
                    EpisodeLoader.loadHosterVideos(source, hoster, episodeUrl = nextDomain.url)
                }
            }.onFailure {
                if (it is CancellationException) throw it
                logcat(LogPriority.WARN, it) { "Next episode preload failed" }
            }
        }
    }

    private var lastThumbnailFetch = 0L

    fun updateSeekPos(pos: Float) {
        _seekPosition.update { _ -> pos }

        val thumbInfo = thumbnailInfo.value ?: return
        val info = thumbInfo.tileInfo.lastOrNull { it.timeMs <= pos * 1000L }
        if (info != null) {
            val tileBitmap = thumbnailTileCache[info.imageIndex]
            if (tileBitmap != null) {
                createThumbnail(tileBitmap, info)
            } else {
                val now = System.currentTimeMillis()
                if (now - lastThumbnailFetch < 2.seconds.inWholeMilliseconds) return
                lastThumbnailFetch = now

                thumbnailFetchJob?.cancel()
                thumbnailFetchJob = viewModelScope.launchIO {
                    val source = currentSource.value as? AnimeHttpSource ?: return@launchIO

                    try {
                        val tileUrl = thumbInfo.imageTileUrls[info.imageIndex]
                        val bitmap = source.getImageTile(tileUrl)
                        if (bitmap != null) {
                            withUIContext {
                                thumbnailTileCache[info.imageIndex] = bitmap
                                createThumbnail(bitmap, info)
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        logcat(LogPriority.ERROR, e) { "Failed to fetch thumbnails tiles" }
                    }
                }
            }
        }
    }

    private fun createThumbnail(tileBitmap: Bitmap, tileInfo: TileInfo) {
        val thumbnail = Bitmap.createBitmap(tileBitmap, tileInfo.x, tileInfo.y, tileInfo.width, tileInfo.height)
        _thumbnailImage.update { _ -> thumbnail.asImageBitmap() }
    }

    fun updateIsSeeking(value: Boolean) {
        _isSeeking.update { _ -> value }
        if (!value) {
            _thumbnailImage.update { _ -> null }
        }
    }

    fun updateReadAhead(value: Long) {
        _readAhead.update { value.toFloat() }
    }

    private fun updatePausedState() {
        if (pausedState.value == null) {
            _pausedState.update { _ -> paused.value }
        }
    }

    private fun setPausedState() {
        pausedState.value?.let {
            if (it) {
                pause()
            } else {
                unpause()
            }

            _pausedState.update { _ -> null }
        }
    }

    fun pauseUnpause() {
        if (paused.value) {
            unpause()
        } else {
            pause()
        }
    }

    fun pause() {
        activity.player.paused = true
        _paused.update { true }
        runCatching {
            activity.setPictureInPictureParams(activity.createPipParams())
        }
    }

    fun unpause() {
        activity.player.paused = false
        _paused.update { false }
    }

    private val showStatusBar = playerPreferences.showSystemStatusBar().get()
    fun showControls() {
        if (sheetShown.value != Sheets.None ||
            panelShown.value != Panels.None ||
            dialogShown.value != Dialogs.None
        ) {
            return
        }
        if (showStatusBar) {
            activity.windowInsetsController.show(WindowInsetsCompat.Type.statusBars())
        }
        _controlsShown.update { true }
    }

    fun hideControls() {
        activity.windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
        _controlsShown.update { false }
    }

    fun hideSeekBar() {
        _seekBarShown.update { false }
    }

    fun showSeekBar() {
        if (sheetShown.value != Sheets.None) return
        _seekBarShown.update { true }
    }

    fun lockControls() {
        _areControlsLocked.update { true }
    }

    fun unlockControls() {
        _areControlsLocked.update { false }
    }

    fun dismissSheet() {
        _dismissSheet.update { _ -> true }
    }

    private fun resetDismissSheet() {
        _dismissSheet.update { _ -> false }
    }

    fun showSheet(sheet: Sheets) {
        sheetShown.update { sheet }
        if (sheet == Sheets.None) {
            resetDismissSheet()
            showControls()
        } else {
            hideControls()
            panelShown.update { Panels.None }
            dialogShown.update { Dialogs.None }
        }
    }

    fun showPanel(panel: Panels) {
        panelShown.update { panel }
        if (panel == Panels.None) {
            showControls()
        } else {
            hideControls()
            sheetShown.update { Sheets.None }
            dialogShown.update { Dialogs.None }
        }
    }

    fun showDialog(dialog: Dialogs) {
        dialogShown.update { dialog }
        if (dialog == Dialogs.None) {
            showControls()
        } else {
            hideControls()
            sheetShown.update { Sheets.None }
            panelShown.update { Panels.None }
        }
    }

    fun seekBy(offset: Int, precise: Boolean = false) {
        earlyEndDetector.onSeekRequested()
        MPVLib.command(arrayOf("seek", offset.toString(), if (precise) "relative+exact" else "relative"))
    }

    fun seekTo(position: Int, precise: Boolean = true) {
        if (position !in 0..(activity.player.duration ?: 0)) return
        earlyEndDetector.onSeekRequested()
        MPVLib.command(arrayOf("seek", position.toString(), if (precise) "absolute" else "absolute+keyframes"))
    }

    fun changeBrightnessTo(
        brightness: Float,
    ) {
        currentBrightness.update { _ -> brightness.coerceIn(-0.75f, 1f) }
        activity.window.attributes = activity.window.attributes.apply {
            screenBrightness = brightness.coerceIn(0f, 1f)
        }
    }

    fun displayBrightnessSlider() {
        isBrightnessSliderShown.update { true }
    }

    val maxVolume = activity.audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    fun changeVolumeBy(change: Int) {
        val mpvVolume = MPVLib.getPropertyInt("volume")
        if (volumeBoostCap > 0 && currentVolume.value == maxVolume) {
            if (mpvVolume == 100 && change < 0) changeVolumeTo(currentVolume.value + change)
            val finalMPVVolume = (mpvVolume + change).coerceAtLeast(100)
            if (finalMPVVolume in 100..volumeBoostCap + 100) {
                changeMPVVolumeTo(finalMPVVolume)
                return
            }
        }
        changeVolumeTo(currentVolume.value + change)
    }

    fun changeVolumeTo(volume: Int) {
        val newVolume = volume.coerceIn(0..maxVolume)
        activity.audioManager.setStreamVolume(
            AudioManager.STREAM_MUSIC,
            newVolume,
            0,
        )
        currentVolume.update { newVolume }
    }

    fun changeMPVVolumeTo(volume: Int) {
        MPVLib.setPropertyInt("volume", volume)
    }

    fun setMPVVolume(volume: Int) {
        if (volume != currentMPVVolume.value) displayVolumeSlider()
        currentMPVVolume.update { volume }
    }

    fun displayVolumeSlider() {
        isVolumeSliderShown.update { true }
    }

    fun setAutoPlay(value: Boolean) {
        val textRes = if (value) {
            AYMR.strings.enable_auto_play
        } else {
            AYMR.strings.disable_auto_play
        }
        playerUpdate.update { PlayerUpdates.ShowTextResource(textRes) }
        playerPreferences.autoplayEnabled().set(value)
    }

    @Suppress("DEPRECATION")
    fun changeVideoAspect(aspect: VideoAspect) {
        var ratio = -1.0
        var pan = 1.0
        when (aspect) {
            VideoAspect.Crop -> {
                pan = 1.0
            }

            VideoAspect.Fit -> {
                pan = 0.0
                MPVLib.setPropertyDouble("panscan", 0.0)
            }

            VideoAspect.Stretch -> {
                val dm = DisplayMetrics()
                activity.windowManager.defaultDisplay.getRealMetrics(dm)
                ratio = dm.widthPixels / dm.heightPixels.toDouble()
                pan = 0.0
            }
        }
        MPVLib.setPropertyDouble("panscan", pan)
        MPVLib.setPropertyDouble("video-aspect-override", ratio)
        playerPreferences.aspectState().set(aspect)
        playerUpdate.update { PlayerUpdates.AspectRatio }
    }

    fun cycleScreenRotations() {
        activity.requestedOrientation = when (activity.requestedOrientation) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            -> {
                playerPreferences.defaultPlayerOrientationType().set(PlayerOrientation.SensorPortrait)
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }

            else -> {
                playerPreferences.defaultPlayerOrientationType().set(PlayerOrientation.SensorLandscape)
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }

    fun handleLuaInvocation(property: String, value: String) {
        val data = value
            .removePrefix("\"")
            .removeSuffix("\"")
            .ifEmpty { return }

        when (property.substringAfterLast("/")) {
            "show_text" -> playerUpdate.update { PlayerUpdates.ShowText(data) }
            "toggle_ui" -> {
                when (data) {
                    "show" -> showControls()
                    "toggle" -> {
                        if (controlsShown.value) hideControls() else showControls()
                    }
                    "hide" -> {
                        sheetShown.update { Sheets.None }
                        panelShown.update { Panels.None }
                        dialogShown.update { Dialogs.None }
                        hideControls()
                    }
                }
            }
            "show_panel" -> {
                when (data) {
                    "subtitle_settings" -> showPanel(Panels.SubtitleSettings)
                    "subtitle_delay" -> showPanel(Panels.SubtitleDelay)
                    "audio_delay" -> showPanel(Panels.AudioDelay)
                    "video_filters" -> showPanel(Panels.VideoFilters)
                }
            }
            "set_button_title" -> {
                _primaryButtonTitle.update { _ -> data }
            }
            "reset_button_title" -> {
                _customButtons.value.getButtons().firstOrNull { it.isFavorite }?.let {
                    setPrimaryCustomButtonTitle(it)
                }
            }
            "switch_episode" -> {
                when (data) {
                    "n" -> changeEpisode(false)
                    "p" -> changeEpisode(true)
                }
            }
            "launch_int_picker" -> {
                val (title, nameFormat, start, stop, step, pickerProperty) = data.split("|")
                val defaultValue = MPVLib.getPropertyInt(pickerProperty)
                showDialog(
                    Dialogs.IntegerPicker(
                        defaultValue = defaultValue,
                        minValue = start.toInt(),
                        maxValue = stop.toInt(),
                        step = step.toInt(),
                        nameFormat = nameFormat,
                        title = title,
                        onChange = { MPVLib.setPropertyInt(pickerProperty, it) },
                        onDismissRequest = { showDialog(Dialogs.None) },
                    ),
                )
            }
            "pause" -> {
                when (data) {
                    "pause" -> pause()
                    "unpause" -> unpause()
                    "pauseunpause" -> pauseUnpause()
                }
            }
            "seek_to_with_text" -> {
                val (seekValue, text) = data.split("|", limit = 2)
                seekToWithText(seekValue.toInt(), text)
            }
            "seek_by_with_text" -> {
                val (seekValue, text) = data.split("|", limit = 2)
                seekByWithText(seekValue.toInt(), text)
            }
            "seek_by" -> seekByWithText(data.toInt(), null)
            "seek_to" -> seekToWithText(data.toInt(), null)
            "toggle_button" -> {
                fun showButton() {
                    if (_primaryButton.value == null) {
                        _primaryButton.update {
                            customButtons.value.getButtons().firstOrNull { it.isFavorite }
                        }
                    }
                }

                when (data) {
                    "show" -> showButton()
                    "hide" -> _primaryButton.update { null }
                    "toggle" -> if (_primaryButton.value == null) showButton() else _primaryButton.update { null }
                }
            }

            "software_keyboard" -> when (data) {
                "show" -> forceShowSoftwareKeyboard()
                "hide" -> forceHideSoftwareKeyboard()
                "toggle" -> if (inputMethodManager.isActive) {
                    forceHideSoftwareKeyboard()
                } else {
                    forceShowSoftwareKeyboard()
                }
            }
        }

        MPVLib.setPropertyString(property, "")
    }

    private operator fun <T> List<T>.component6(): T = get(5)

    private val inputMethodManager = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private fun forceShowSoftwareKeyboard() {
        inputMethodManager.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
    }

    private fun forceHideSoftwareKeyboard() {
        inputMethodManager.toggleSoftInput(InputMethodManager.SHOW_IMPLICIT, 0)
    }

    private val doubleTapToSeekDuration = gesturePreferences.skipLengthPreference().get()
    private val preciseSeek = gesturePreferences.playerSmoothSeek().get()
    private val showSeekBar = gesturePreferences.showSeekBar().get()

    private fun seekToWithText(seekValue: Int, text: String?) {
        _isSeekingForwards.value = seekValue > 0
        _doubleTapSeekAmount.value = seekValue - pos.value.toInt()
        _seekText.update { _ -> text }
        seekTo(seekValue, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    private fun seekByWithText(value: Int, text: String?) {
        _doubleTapSeekAmount.update { if (value < 0 && it < 0 || pos.value + value > duration.value) 0 else it + value }
        _seekText.update { text }
        _isSeekingForwards.value = value > 0
        seekBy(value, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun updateSeekAmount(amount: Int) {
        _doubleTapSeekAmount.update { _ -> amount }
    }

    fun updateSeekText(value: String?) {
        _seekText.update { _ -> value }
    }

    fun leftSeek() {
        if (pos.value > 0) {
            _doubleTapSeekAmount.value -= doubleTapToSeekDuration
        }
        _isSeekingForwards.value = false
        seekBy(-doubleTapToSeekDuration, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun rightSeek() {
        if (pos.value < duration.value) {
            _doubleTapSeekAmount.value += doubleTapToSeekDuration
        }
        _isSeekingForwards.value = true
        seekBy(doubleTapToSeekDuration, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    /**
     * Reset state when changing episodes
     */
    fun resetState() {
        _pausedState.update { _ -> false }
        _hosterState.update { _ -> emptyList() }
        _hosterList.update { _ -> emptyList() }
        _hosterExpandedList.update { _ -> emptyList() }
        _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
        thumbnailTileCache.clear()
        thumbnailFetchJob?.cancel()
        lastThumbnailFetch = 0L
    }

    fun changeEpisode(previous: Boolean, autoPlay: Boolean = false) {
        if (previous && !hasPreviousEpisode.value) {
            activity.showToast(activity.stringResource(AYMR.strings.no_prev_episode))
            return
        }

        if (!previous && !hasNextEpisode.value) {
            activity.showToast(activity.stringResource(AYMR.strings.no_next_episode))
            return
        }

        activity.changeEpisode(
            episodeId = getAdjacentEpisodeId(previous = previous),
            autoPlay = autoPlay,
        )
    }

    fun handleLeftDoubleTap() {
        when (gesturePreferences.leftDoubleTapGesture().get()) {
            SingleActionGesture.Seek -> {
                leftSeek()
            }
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                MPVLib.command(arrayOf("keypress", CustomKeyCodes.DoubleTapLeft.keyCode))
            }
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> changeEpisode(true)
        }
    }

    fun handleCenterDoubleTap() {
        when (gesturePreferences.centerDoubleTapGesture().get()) {
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                MPVLib.command(arrayOf("keypress", CustomKeyCodes.DoubleTapCenter.keyCode))
            }
            SingleActionGesture.Seek -> {}
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> {}
        }
    }

    fun handleRightDoubleTap() {
        when (gesturePreferences.rightDoubleTapGesture().get()) {
            SingleActionGesture.Seek -> {
                rightSeek()
            }
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                MPVLib.command(arrayOf("keypress", CustomKeyCodes.DoubleTapRight.keyCode))
            }
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> changeEpisode(false)
        }
    }

    override fun onCleared() {
        VideoCacheProxy.stopPrefetching()
        if (currentEpisode.value != null) {
            saveWatchingProgress(currentEpisode.value!!)
            episodeToDownload?.let {
                downloadManager.addDownloadsToStartOfQueue(listOf(it))
            }
        }
    }

    fun stopHttpServer() {
        val server = (currentSource.value as? AnimeHttpSource)?.server
            ?: return

        if (server.isRunning()) {
            server.stop()
        }
    }

    // ====== OLD ======

    private val eventChannel = Channel<Event>()
    val eventFlow = eventChannel.receiveAsFlow()

    private val incognitoMode: Boolean by lazy { getIncognitoState.await(currentAnime.value?.source) }
    private val downloadAheadAmount = downloadPreferences.autoDownloadWhileWatching().get()

    internal val relativeTime = uiPreferences.relativeTime().get()
    internal val dateFormat = UiPreferences.dateFormat(uiPreferences.dateFormat().get())

    /**
     * The position in the current video. Used to restore from process kill.
     */
    private var episodePosition = savedState.get<Long>("episode_position")
        set(value) {
            savedState["episode_position"] = value
            field = value
        }

    /**
     * The current video's quality index. Used to restore from process kill.
     */
    private var qualityIndex = savedState.get<Pair<Int, Int>>("quality_index") ?: Pair(-1, -1)
        set(value) {
            savedState["quality_index"] = value
            field = value
        }

    /**
     * The episode id of the currently loaded episode. Used to restore from process kill.
     */
    private var episodeId = savedState.get<Long>("episode_id") ?: -1L
        set(value) {
            savedState["episode_id"] = value
            field = value
        }

    private var episodeToDownload: AnimeDownload? = null

    private fun filterEpisodeList(episodes: List<Episode>): List<Episode> {
        val anime = currentAnime.value ?: return episodes
        val selectedEpisode = episodes.find { it.id == episodeId }
            ?: error("Requested episode of id $episodeId not found in episode list")

        val episodesForPlayer = episodes.filterNot {
            anime.unseenFilterRaw == Anime.EPISODE_SHOW_SEEN &&
                !it.seen ||
                anime.unseenFilterRaw == Anime.EPISODE_SHOW_UNSEEN &&
                it.seen ||
                anime.downloadedFilterRaw == Anime.EPISODE_SHOW_DOWNLOADED &&
                !downloadManager.isEpisodeDownloaded(
                    it.name,
                    it.scanlator,
                    anime.title,
                    anime.source,
                ) ||
                anime.downloadedFilterRaw == Anime.EPISODE_SHOW_NOT_DOWNLOADED &&
                downloadManager.isEpisodeDownloaded(
                    it.name,
                    it.scanlator,
                    anime.title,
                    anime.source,
                ) ||
                anime.bookmarkedFilterRaw == Anime.EPISODE_SHOW_BOOKMARKED &&
                !it.bookmark ||
                anime.bookmarkedFilterRaw == Anime.EPISODE_SHOW_NOT_BOOKMARKED &&
                it.bookmark ||
                anime.fillermarkedFilterRaw == Anime.EPISODE_SHOW_FILLERMARKED &&
                !it.fillermark ||
                anime.fillermarkedFilterRaw == Anime.EPISODE_SHOW_NOT_FILLERMARKED &&
                it.fillermark
        }.toMutableList()

        if (episodesForPlayer.all { it.id != episodeId }) {
            episodesForPlayer += listOf(selectedEpisode)
        }

        return episodesForPlayer
    }

    fun getCurrentEpisodeIndex(): Int {
        return currentPlaylist.value.indexOfFirst { currentEpisode.value?.id == it.id }
    }

    private fun getAdjacentEpisodeId(previous: Boolean): Long {
        val newIndex = if (previous) getCurrentEpisodeIndex() - 1 else getCurrentEpisodeIndex() + 1

        return when {
            previous && getCurrentEpisodeIndex() == 0 -> -1L
            !previous && currentPlaylist.value.lastIndex == getCurrentEpisodeIndex() -> -1L
            else -> currentPlaylist.value.getOrNull(newIndex)?.id ?: -1L
        }
    }

    fun updateHasNextEpisode(value: Boolean) {
        _hasNextEpisode.update { _ -> value }
    }

    fun updateHasPreviousEpisode(value: Boolean) {
        _hasPreviousEpisode.update { _ -> value }
    }

    fun showEpisodeListDialog() {
        if (currentAnime.value != null) {
            showDialog(Dialogs.EpisodeList)
        }
    }

    /**
     * Called when the activity is saved and not changing configurations. It updates the database
     * to persist the current progress of the active episode.
     */
    fun onSaveInstanceStateNonConfigurationChange() {
        val currentEpisode = currentEpisode.value ?: return
        viewModelScope.launchNonCancellable {
            saveEpisodeProgress(currentEpisode)
        }
    }

    // ====== Initialize anime, episode, hoster, and video list ======

    fun updateIsLoadingHosters(value: Boolean) {
        _isLoadingHosters.update { _ -> value }
    }

    /**
     * Whether this viewModel is initialized with the correct episode.
     */
    private fun needsInit(animeId: Long, episodeId: Long): Boolean {
        return currentAnime.value?.id != animeId || currentEpisode.value?.id != episodeId
    }

    data class InitResult(
        val hosterList: List<Hoster>?,
        val videoIndex: Pair<Int, Int>,
        val position: Long?,
    )

    private var currentHosterList: List<Hoster>? = null

    // Hoster + quality played last time for this episode, preferred when the player opens fresh.
    private var rememberedVideo: LastPlayedVideo? = null

    // Opt-in fallback: when the current source can't provide a PLAYABLE video, try the same episode from
    // other installed sources, one at a time, advancing to the next if the chosen one won't actually
    // play (see [onFallbackPlaybackFailed]). The queue is the remaining candidates for this episode.
    private val episodeSourceFallback = EpisodeSourceFallback()
    private val fallbackMutex = Mutex()
    private var fallbackQueue: ArrayDeque<AnimeCatalogueSource>? = null
    private var fallbackAnime: Anime? = null
    private var fallbackEpisode: tachiyomi.domain.items.episode.model.Episode? = null
    private var playingFallback = false
    private var advancingFallback = false

    /** True while playback is coming from a fallback source (so the player can retry on failure). */
    fun isPlayingFallback(): Boolean = playingFallback

    private fun resetFallbackSession() {
        fallbackQueue = null
        fallbackAnime = null
        fallbackEpisode = null
        playingFallback = false
    }

    /**
     * When the current source can't provide a playable video for [episode], start (or continue) trying
     * the same episode from other installed sources. On success, swaps [_currentSource] and sets
     * [currentHosterList] to the fallback's hosters and returns true; otherwise returns false.
     */
    private suspend fun tryPlayFromFallbackSource(
        anime: Anime,
        episode: tachiyomi.domain.items.episode.model.Episode,
    ): Boolean {
        if (!playerPreferences.autoSourceFallback().get()) return false
        // A shared external URL is not an anime title to search for; falling back to extensions
        // only opens an unrelated episode.
        if (anime.source == ExternalVideoSource.ID) return false
        if (fallbackQueue == null) {
            fallbackAnime = anime
            fallbackEpisode = episode
            fallbackQueue = ArrayDeque(episodeSourceFallback.orderedCandidates(anime))
        }
        return loadNextFallbackFromQueue()
    }

    /**
     * Pops candidate sources until one yields playable hosters (state is swapped to it), else false.
     * Guarded by [fallbackMutex] so a load-time failure and a playback-time failure can't consume the
     * queue at the same time.
     */
    private suspend fun loadNextFallbackFromQueue(): Boolean = fallbackMutex.withLock {
        val queue = fallbackQueue ?: return@withLock false
        val anime = fallbackAnime ?: return@withLock false
        val episode = fallbackEpisode ?: return@withLock false
        if (queue.isNotEmpty()) {
            updateIsLoadingEpisode(true)
            activity.showToast(activity.stringResource(AYMR.strings.player_source_fallback_searching))
        }
        while (true) {
            val source = queue.removeFirstOrNull() ?: break
            val result = episodeSourceFallback.tryOne(source, anime, episode) ?: continue
            currentHosterList = result.hosters
            _currentSource.update { _ -> result.source }
            playingFallback = true
            activity.showToast(
                activity.stringResource(AYMR.strings.player_source_fallback_toast, result.source.name),
            )
            return@withLock true
        }
        playingFallback = false
        return@withLock false
    }

    /**
     * Called when a fallback source's video failed to actually play (e.g. it loaded but decoded to
     * nothing). Advances to the next candidate source and reloads, or surfaces the error if exhausted.
     */
    fun onFallbackPlaybackFailed() {
        if (advancingFallback || fallbackQueue.isNullOrEmpty()) return
        advancingFallback = true
        // Stop intercepting further eof events for the failed source until the next one is loaded.
        playingFallback = false
        logcat { "F1 fallback: current source failed to play, advancing to next candidate" }
        viewModelScope.launchIO {
            try {
                if (loadNextFallbackFromQueue()) {
                    loadHosters(currentSource.value!!, currentHosterList.orEmpty(), -1, 0)
                } else {
                    logcat { "F1 fallback: no more candidate sources to try" }
                    activity.showToast(activity.stringResource(AYMR.strings.no_available_videos))
                }
            } finally {
                advancingFallback = false
            }
        }
    }

    class ExceptionWithStringResource(
        message: String,
        val stringResource: StringResource,
    ) : Exception(message)

    suspend fun init(
        animeId: Long,
        initialEpisodeId: Long,
        hostList: String,
        hostIndex: Int,
        vidIndex: Int,
    ): Pair<InitResult, Result<Boolean>> {
        val defaultResult = InitResult(currentHosterList, qualityIndex, null)
        if (!needsInit(animeId, initialEpisodeId)) return Pair(defaultResult, Result.success(true))
        resetFallbackSession()
        return try {
            val anime = getAnime.await(animeId)
            if (anime != null) {
                _currentAnime.update { _ -> anime }
                animeTitle.update { _ -> anime.title }
                sourceManager.isInitialized.first { it }
                episodeId = initialEpisodeId

                checkTrackers(anime)

                updateEpisodeList(initEpisodeList(anime))

                val episode = currentPlaylist.value.first { it.id == episodeId }
                val source = sourceManager.getOrStub(anime.source)

                _currentEpisode.update { _ -> episode }
                _currentSource.update { _ -> source }

                updateEpisode(episode)

                rememberedVideo = if (!incognitoMode && playerPreferences.rememberLastVideo().get()) {
                    LastPlayedVideoStore.shared(activity).get(source.id, episode.url)
                } else {
                    null
                }

                _hasPreviousEpisode.update { _ -> getCurrentEpisodeIndex() != 0 }
                _hasNextEpisode.update { _ -> getCurrentEpisodeIndex() != currentPlaylist.value.size - 1 }

                // Write to mpv table
                MPVLib.setPropertyString("user-data/current-anime/anime-title", anime.title)
                MPVLib.setPropertyInt("user-data/current-anime/intro-length", getAnimeSkipIntroLength())
                MPVLib.setPropertyString(
                    "user-data/current-anime/category",
                    getAnimeCategories.await(anime.id).joinToString {
                        it.name
                    },
                )

                val currentEp = currentEpisode.value
                    ?: throw ExceptionWithStringResource("No episode loaded", AYMR.strings.no_episode_loaded)
                if (hostList.isNotBlank()) {
                    currentHosterList = hostList.toHosterList().ifEmpty {
                        currentHosterList = null
                        throw ExceptionWithStringResource(
                            "Hoster selected from empty list",
                            AYMR.strings.select_hoster_from_empty_list,
                        )
                    }
                    qualityIndex = Pair(hostIndex, vidIndex)
                } else {
                    // The primary source can fail two ways: return NO hosters, OR THROW (429, Cloudflare,
                    // timeout…). Either way, if the user opted in, try the same episode from another source
                    // before giving up — otherwise a Cloudflare-blocked source would never open the player.
                    val domainEp = currentEp.toDomainEpisode()!!
                    var primaryError: Throwable? = null
                    val primaryHosters = try {
                        EpisodeLoader.getHosters(domainEp, anime, source)
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        primaryError = e
                        logcat(LogPriority.ERROR, e) { "F1 fallback: primary source failed to load hosters" }
                        emptyList()
                    }
                    if (primaryHosters.isNotEmpty()) {
                        currentHosterList = primaryHosters
                    } else if (!tryPlayFromFallbackSource(anime, domainEp)) {
                        currentHosterList = null
                        // Surface the real reason (Cloudflare/429) when there was one; else "no hosters".
                        throw primaryError
                            ?: ExceptionWithStringResource("Hoster list is empty", AYMR.strings.no_hosters)
                    }
                }

                val result = InitResult(
                    hosterList = currentHosterList,
                    videoIndex = qualityIndex,
                    position = episodePosition,
                )
                Pair(result, Result.success(true))
            } else {
                // Unlikely but okay
                Pair(defaultResult, Result.success(false))
            }
        } catch (e: Throwable) {
            Pair(defaultResult, Result.failure(e))
        }
    }

    private fun updateEpisode(episode: Episode) {
        mediaTitle.update { _ -> episode.name }
        _isEpisodeOnline.update { _ -> isEpisodeOnline() == true }
        MPVLib.setPropertyDouble("user-data/current-anime/episode-number", episode.episode_number.toDouble())
    }

    private fun initEpisodeList(anime: Anime): List<Episode> {
        val episodes = runBlocking { getEpisodesByAnimeId.await(anime.id) }

        return episodes
            .sortedWith(getEpisodeSort(anime, sortDescending = false))
            .run {
                if (basePreferences.downloadedOnly().get()) {
                    filterDownloadedEpisodes(anime)
                } else {
                    this
                }
            }
            .map { it.toDbEpisode() }
    }

    private var hasTrackers: Boolean = false
    private val checkTrackers: (Anime) -> Unit = { anime ->
        val tracks = runBlocking { getTracks.await(anime.id) }
        hasTrackers = tracks.isNotEmpty()
    }

    private var getHosterVideoLinksJob: Job? = null
    private val sourcePreferences: SourcePreferences = Injekt.get()

    fun cancelHosterVideoLinksJob() {
        getHosterVideoLinksJob?.cancel()
    }

    /**
     * Saves the order and disabled servers picked in the qualities sheet, then reloads the current
     * episode with it. The video played before is forgotten on purpose: the first server/quality of
     * the new order is the one tried, which is what the editor promises.
     */
    fun updateHosterPriority(hosterNames: List<String>, disabledNames: Set<String>) {
        val source = currentSource.value ?: return
        // Never wipe a saved order just because the episode has no loaded servers yet.
        if (hosterNames.isEmpty()) {
            logcat { "Hoster priority: ignoring empty episode order" }
            return
        }

        // The choice made while watching becomes the default for every source...
        val globalOrder = HosterPriority.parseNames(playerPreferences.hosterPriority().get())
        val globalDisabled = HosterPriority.parseNames(playerPreferences.disabledHosters().get())
        playerPreferences.hosterPriority().set(
            HosterPriority.mergeOrder(globalOrder, hosterNames).joinToString(", "),
        )
        playerPreferences.disabledHosters().set(
            HosterPriority.mergeDisabled(globalDisabled, hosterNames, disabledNames).joinToString(", "),
        )
        // ...and is pinned to this source so a different global order cannot override it.
        val savedOrder = HosterPriority.parseNames(
            sourcePreferences.hosterPriorityForSource(source.id) ?: globalOrder.joinToString(", "),
        )
        val savedDisabled = HosterPriority.parseNames(
            sourcePreferences.hosterDisabledForSource(source.id) ?: globalDisabled.joinToString(", "),
        )
        sourcePreferences.rememberHosterPriorityForSource(
            source.id,
            HosterPriority.mergeOrder(savedOrder, hosterNames).joinToString(", "),
            HosterPriority.mergeDisabled(savedDisabled, hosterNames, disabledNames).joinToString(", "),
        )

        reloadHostersFromSource(forceVideos = false)
    }

    /** Re-reads the current episode's hosters, e.g. after a failed video needs fresh links. */
    fun reloadHosters() {
        reloadHostersFromSource(forceVideos = true)
    }

    /** Forgets the saved order for this source, then applies the global order. */
    fun clearHosterPriority() {
        val source = currentSource.value ?: return
        sourcePreferences.forgetHosterPriorityForSource(source.id)
        reloadHostersFromSource(forceVideos = false)
    }

    /**
     * Fetches the hosters again so the saved priority and disabled servers are applied, forgets the
     * previously played video and lets the new first playable one start.
     */
    private fun reloadHostersFromSource(forceVideos: Boolean) {
        val source = currentSource.value ?: return
        val anime = currentAnime.value ?: return
        val episode = currentEpisode.value?.toDomainEpisode() ?: return

        if (forceVideos) {
            val cache = HosterCache.shared()
            val episodeUrl = episode.url
            hosterList.value.forEach { cache.invalidateVideos(source.id, it, episodeUrl) }
        }
        rememberedVideo = null
        cancelHosterVideoLinksJob()
        updateIsLoadingHosters(true)
        viewModelScope.launchIO {
            val hosters = try {
                EpisodeLoader.getHosters(episode, anime, source)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Error reloading hosters" }
                emptyList()
            }
            updateIsLoadingHosters(false)
            if (hosters.isEmpty()) {
                activity.showToast(activity.stringResource(AYMR.strings.no_hosters))
                return@launchIO
            }
            currentHosterList = hosters
            // Indices of the previous list do not apply to this one.
            _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
            loadHosters(source, hosters, -1, -1)
        }
    }

    /**
     * Set the video list for hosters.
     */
    fun loadHosters(source: AnimeSource, hosterList: List<Hoster>, hosterIndex: Int, videoIndex: Int) {
        getHosterVideoLinksJob?.cancel()
        getHosterVideoLinksJob = viewModelScope.launchIO {
            runHosterVideoLinks(source, hosterList, hosterIndex, videoIndex)
        }
    }

    /**
     * First playable video in list order (the list is already sorted by the user's priority).
     * Returns null while an earlier server is still loading, so a faster later server cannot jump
     * ahead and make the priority setting look ignored.
     */
    private fun firstPlayableInPriorityOrder(states: List<HosterState>): Pair<Int, Int>? {
        fun playable(state: HosterState.Ready, index: Int): Boolean =
            state.videoState.getOrNull(index) == Video.State.QUEUE ||
                state.videoState.getOrNull(index) == Video.State.READY

        fun videoIndex(state: HosterState.Ready): Int? = if (state.name == Hoster.NO_HOSTER_LIST) {
            // Sources without a hoster list put every server in one holder; use the sorted titles.
            state.videoList.indices.firstOrNull { playable(state, it) }
        } else {
            state.videoList.indices.firstOrNull { playable(state, it) && state.videoList[it].preferred }
                ?: state.videoList.indices.firstOrNull { playable(state, it) }
        }

        val candidate = states.withIndex()
            .firstOrNull { (_, state) -> state is HosterState.Ready && videoIndex(state) != null }
            ?: return null
        for (index in 0 until candidate.index) {
            if (states[index] is HosterState.Loading) return null
        }
        return candidate.index to videoIndex(candidate.value as HosterState.Ready)!!
    }

    private suspend fun runHosterVideoLinks(
        source: AnimeSource,
        hosterList: List<Hoster>,
        hosterIndex: Int,
        videoIndex: Int,
    ) {
        val hasFoundPreferredVideo = AtomicBoolean(false)

        _hosterList.update { _ -> hosterList }
        _hosterExpandedList.update { _ ->
            List(hosterList.size) { true }
        }

        _hosterState.update { _ ->
            hosterList.map { hoster ->
                if (hoster.lazy) {
                    HosterState.Idle(hoster.hosterName)
                } else if (hoster.videoList == null) {
                    HosterState.Loading(hoster.hosterName)
                } else {
                    val videoList = hoster.videoList!!
                    HosterState.Ready(
                        hoster.hosterName,
                        videoList,
                        List(videoList.size) { Video.State.QUEUE },
                    )
                }
            }
        }

        try {
            coroutineScope {
                hosterList.mapIndexed { hosterIdx, hoster ->
                    async {
                        val hosterState = EpisodeLoader.loadHosterVideos(
                            source = source,
                            hoster = hoster,
                            episodeUrl = currentEpisode.value?.url.orEmpty(),
                        )

                        _hosterState.updateAt(hosterIdx, hosterState)

                        if (hosterState is HosterState.Ready) {
                            val saved = rememberedVideo
                            if (saved != null &&
                                hosterIndex == -1 &&
                                saved.hosterName.equals(hoster.hosterName, ignoreCase = true)
                            ) {
                                val savedIdx =
                                    hosterState.videoList.indexOfFirst { it.videoTitle == saved.videoTitle }
                                if (savedIdx != -1 && hasFoundPreferredVideo.compareAndSet(false, true)) {
                                    if (loadVideo(source, hosterState.videoList[savedIdx], hosterIdx, savedIdx)) {
                                        rememberedVideo = null
                                    } else {
                                        hasFoundPreferredVideo.set(false)
                                    }
                                }
                            }

                            if (hosterIdx == hosterIndex) {
                                hosterState.videoList.getOrNull(videoIndex)?.let {
                                    hasFoundPreferredVideo.set(true)
                                    val success = loadVideo(source, it, hosterIndex, videoIndex)
                                    if (!success) {
                                        hasFoundPreferredVideo.set(false)
                                    }
                                }
                            }

                            if (hosterIndex == -1 && !hasFoundPreferredVideo.get()) {
                                // Pick the first playable server in the user's order. A later server
                                // that answers faster must not jump ahead of an earlier one still
                                // loading, or changing the priority would have no effect.
                                firstPlayableInPriorityOrder(_hosterState.value)?.let { (hIdx, vIdx) ->
                                    if (hasFoundPreferredVideo.compareAndSet(false, true)) {
                                        val video = (_hosterState.value[hIdx] as HosterState.Ready)
                                            .videoList[vIdx]
                                        if (!loadVideo(source, video, hIdx, vIdx)) {
                                            hasFoundPreferredVideo.set(false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }.awaitAll()

                if (hasFoundPreferredVideo.compareAndSet(false, true)) {
                    val (hosterIdx, videoIdx) = HosterLoader.selectBestVideo(hosterState.value)
                    if (hosterIdx == -1) {
                        // Every hoster failed to yield a playable video. Try the same episode from
                        // another installed source before giving up (opt-in fallback).
                        val fallbackAnime = currentAnime.value
                        val fallbackEpisode = currentEpisode.value?.toDomainEpisode()
                        if (fallbackAnime != null &&
                            fallbackEpisode != null &&
                            tryPlayFromFallbackSource(fallbackAnime, fallbackEpisode)
                        ) {
                            logcat { "F1 fallback: no available videos, reloading from another source" }
                            runHosterVideoLinks(currentSource.value!!, currentHosterList.orEmpty(), -1, 0)
                            return@coroutineScope
                        }
                        throw ExceptionWithStringResource("No available videos", AYMR.strings.no_available_videos)
                    }

                    val video = (hosterState.value[hosterIdx] as HosterState.Ready).videoList[videoIdx]

                    loadVideo(source, video, hosterIdx, videoIdx)
                }
            }
        } catch (e: CancellationException) {
            _hosterState.update { _ ->
                hosterList.map { HosterState.Idle(it.hosterName) }
            }

            throw e
        }
    }

    /** Stable key for the video cache: same extension, episode, server and quality. */
    fun videoCacheKey(video: Video): String? {
        val source = currentSource.value as? AnimeHttpSource ?: return null
        val episode = currentEpisode.value ?: return null
        val (hosterIndex, _) = _selectedHosterVideoIndex.value
        val hosterName = (_hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready)?.name
            ?: hosterList.value.getOrNull(hosterIndex)?.hosterName
        return listOf(source.id, episode.url, hosterName.orEmpty(), video.videoTitle).joinToString("|")
    }

    /** Replaces the current video after its localhost URLs were rewritten to the extension's server. */
    fun updateVideo(video: Video) {
        _currentVideo.update { _ -> video }
    }

    /**
     * Moves the current playback to the downloaded file, keeping the current position. The player
     * reads its own time-pos, so no seek is needed when the same episode is already playing.
     */
    private fun playDownloadedVideo(download: AnimeDownload) {
        val source = currentSource.value ?: return
        val anime = currentAnime.value ?: return
        val video = runCatching {
            downloadManager.buildVideo(source, anime, download.episode)
        }.getOrNull() ?: return
        _currentVideo.update { video }
        updateIsLoadingEpisode(false)
        activity.setVideo(video)
    }

    private suspend fun loadVideo(source: AnimeSource?, video: Video, hosterIndex: Int, videoIndex: Int): Boolean {
        val selectedHosterState = (_hosterState.value[hosterIndex] as? HosterState.Ready) ?: return false
        updateIsLoadingEpisode(true)

        val oldSelectedIndex = _selectedHosterVideoIndex.value
        _selectedHosterVideoIndex.update { _ -> Pair(hosterIndex, videoIndex) }

        _hosterState.updateAt(
            hosterIndex,
            selectedHosterState.getChangedAt(videoIndex, video, Video.State.LOAD_VIDEO),
        )

        // Pause until everything has loaded
        updatePausedState()
        pause()

        val resolvedVideo = if (selectedHosterState.videoState[videoIndex] != Video.State.READY) {
            HosterLoader.getResolvedVideo(source, video)
        } else {
            video
        }

        if (resolvedVideo == null || resolvedVideo.videoUrl.isEmpty()) {
            if (currentVideo.value == null) {
                _hosterState.updateAt(
                    hosterIndex,
                    selectedHosterState.getChangedAt(videoIndex, video, Video.State.ERROR),
                )

                val (newHosterIdx, newVideoIdx) = HosterLoader.selectBestVideo(hosterState.value)
                if (newHosterIdx == -1) {
                    if (_hosterState.value.any { it is HosterState.Loading }) {
                        _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
                        return false
                    } else {
                        throw ExceptionWithStringResource("No available videos", AYMR.strings.no_available_videos)
                    }
                }

                val newVideo = (hosterState.value[newHosterIdx] as HosterState.Ready).videoList[newVideoIdx]

                return loadVideo(source, newVideo, newHosterIdx, newVideoIdx)
            } else {
                _selectedHosterVideoIndex.update { _ -> oldSelectedIndex }
                _hosterState.updateAt(
                    hosterIndex,
                    selectedHosterState.getChangedAt(videoIndex, video, Video.State.ERROR),
                )
                return false
            }
        }

        _hosterState.updateAt(
            hosterIndex,
            selectedHosterState.getChangedAt(videoIndex, resolvedVideo, Video.State.READY),
        )

        _currentVideo.update { _ -> resolvedVideo }
        // Any successful load supersedes the remembered choice of a previous session.
        rememberedVideo = null

        qualityIndex = Pair(hosterIndex, videoIndex)

        if (!incognitoMode && playerPreferences.rememberLastVideo().get()) {
            val episodeUrl = currentEpisode.value?.url
            val hosterName = (_hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready)?.name
            val sourceId = currentSource.value?.id
            if (episodeUrl != null && hosterName != null && sourceId != null) {
                LastPlayedVideoStore.shared(activity).put(
                    sourceId,
                    episodeUrl,
                    LastPlayedVideo(hosterName, resolvedVideo.videoTitle),
                )
            }
        }

        viewModelScope.launchIO {
            loadThumbnails(resolvedVideo, source)
        }

        activity.setVideo(resolvedVideo)
        return true
    }

    fun onVideoClicked(hosterIndex: Int, videoIndex: Int) {
        val hosterState = _hosterState.value[hosterIndex] as? HosterState.Ready
        val video = hosterState?.videoList
            ?.getOrNull(videoIndex)
            ?: return // Shouldn't happen, but just in case™

        val videoState = hosterState.videoState
            .getOrNull(videoIndex)
            ?: return

        if (videoState == Video.State.ERROR) {
            return
        }

        viewModelScope.launchIO {
            val success = loadVideo(currentSource.value, video, hosterIndex, videoIndex)
            if (success) {
                if (sheetShown.value == Sheets.QualityTracks) {
                    dismissSheet()
                }
            } else {
                updateIsLoadingEpisode(false)
            }
        }
    }

    fun onHosterClicked(index: Int) {
        when (hosterState.value[index]) {
            is HosterState.Ready -> {
                _hosterExpandedList.updateAt(index, !_hosterExpandedList.value[index])
            }
            is HosterState.Idle -> {
                val hosterName = hosterList.value[index].hosterName
                _hosterState.updateAt(index, HosterState.Loading(hosterName))

                viewModelScope.launchIO {
                    val hosterState = EpisodeLoader.loadHosterVideos(
                        source = currentSource.value!!,
                        hoster = hosterList.value[index],
                        force = true,
                        episodeUrl = currentEpisode.value?.url.orEmpty(),
                    )
                    _hosterState.updateAt(index, hosterState)
                }
            }
            is HosterState.Loading, is HosterState.Error -> {}
        }
    }

    suspend fun loadThumbnails(video: Video, source: AnimeSource?) {
        if (source is AnimeHttpSource) {
            try {
                val thumbInfo = source.getVideoThumbnails(video)
                if (thumbInfo != null) {
                    thumbnailInfo.update { _ ->
                        ThumbnailInfo(
                            tileInfo = thumbInfo.tileInfo.sortedBy { it.timeMs },
                            imageTileUrls = thumbInfo.imageTileUrls,
                        )
                    }

                    // Preload first 2 tilemaps
                    thumbInfo.imageTileUrls.take(2).forEachIndexed { index, tileUrl ->
                        val bitmap = source.getImageTile(tileUrl)
                        if (bitmap != null) {
                            thumbnailTileCache[index] = bitmap
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to fetch thumbnails" }
            }
        }
    }

    private fun <T> MutableStateFlow<List<T>>.updateAt(index: Int, newValue: T) {
        this.update { values ->
            values.toMutableList().apply {
                this[index] = newValue
            }
        }
    }

    data class EpisodeLoadResult(
        val hosterList: List<Hoster>?,
        val episodeTitle: String,
        val source: AnimeSource,
    )

    suspend fun loadEpisode(episodeId: Long?): EpisodeLoadResult? {
        val anime = currentAnime.value ?: return null
        // May be swapped for an alternative source if the primary one has no video (opt-in fallback).
        var source = sourceManager.getOrStub(anime.source)

        val chosenEpisode = currentPlaylist.value.firstOrNull { ep -> ep.id == episodeId } ?: return null

        _currentEpisode.update { _ -> chosenEpisode }
        // A fresh open of this episode may count towards the watch counter again.
        countedEpisodeId = null
        preloadedEpisodeId = null
        downloadedSwitchEpisodeId = null
        updateEpisode(chosenEpisode)
        resetFallbackSession()

        return withIOContext {
            try {
                val currentEpisode =
                    currentEpisode.value
                        ?: throw ExceptionWithStringResource("No episode loaded", AYMR.strings.no_episode_loaded)
                val domainEpisode = currentEpisode.toDomainEpisode()!!
                // Same as init: fall back when the source returns no hosters OR throws (429/Cloudflare).
                val primaryHosters = try {
                    EpisodeLoader.getHosters(domainEpisode, anime, source)
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    logcat(LogPriority.ERROR, e) { "F1 fallback: primary source failed to load hosters (switch)" }
                    emptyList()
                }
                if (primaryHosters.isNotEmpty()) {
                    currentHosterList = primaryHosters
                } else if (tryPlayFromFallbackSource(anime, domainEpisode)) {
                    // Helper already set currentHosterList + swapped _currentSource; use the new source.
                    source = currentSource.value ?: source
                } else {
                    currentHosterList = emptyList()
                }

                this@PlayerViewModel.episodeId = currentEpisode.id!!
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { e.message ?: "Error getting links" }
            }

            EpisodeLoadResult(
                hosterList = currentHosterList,
                episodeTitle = anime.title + " - " + chosenEpisode.name,
                source = source,
            )
        }
    }

    /**
     * Called every time a second is reached in the player. Used to mark the flag of episode being
     * seen, update tracking services, enqueue downloaded episode deletion and download next episode.
     */
    private fun onSecondReached(position: Int, duration: Int) {
        if (isLoadingEpisode.value) return
        val currentEp = currentEpisode.value ?: return
        if (episodeId == -1L) return
        if (duration == 0) return

        val seconds = position * 1000L
        val totalSeconds = duration * 1000L
        // Save last second seen and mark as seen if needed
        currentEp.last_second_seen = seconds
        currentEp.total_seconds = totalSeconds

        episodePosition = seconds

        val progress = playerPreferences.progressPreference().get()
        val shouldTrack = !incognitoMode || hasTrackers
        if (seconds >= totalSeconds * progress && shouldTrack) {
            // Mark it seen now: saveWatchingProgress() below persists the flag from its own
            // coroutine, which can run before updateEpisodeProgressOnComplete() sets it
            currentEp.seen = true
            viewModelScope.launchNonCancellable {
                updateEpisodeProgressOnComplete(currentEp)
            }
        }

        saveWatchingProgress(currentEp)

        val inDownloadRange = seconds.toDouble() / totalSeconds > 0.35
        if (inDownloadRange) {
            downloadNextEpisodes()
        }
    }

    private suspend fun updateEpisodeProgressOnComplete(currentEp: Episode) {
        currentEp.seen = true

        // Increment the watch counter once per time the episode is opened and finished.
        val episodeId = currentEp.id
        if (episodeId != null && countedEpisodeId != episodeId) {
            countedEpisodeId = episodeId
            updateEpisode.awaitIncrementWatchCount(episodeId)
        }

        updateTrackEpisodeSeen(currentEp)
        deleteEpisodeIfNeeded(currentEp)
        currentSource.value?.let { source ->
            currentEpisode.value?.url?.let { url ->
                VideoCacheProxy.clearFinishedEpisodes(activity, source.id, listOf(url))
            }
        }

        val markDuplicateAsSeen = libraryPreferences.markDuplicateSeenEpisodeAsSeen().get()
            .contains(LibraryPreferences.MARK_DUPLICATE_EPISODE_SEEN_EXISTING)
        if (!markDuplicateAsSeen) return

        val duplicateUnseenEpisodes = currentPlaylist.value
            .mapNotNull { episode ->
                if (
                    !episode.seen &&
                    episode.isRecognizedNumber &&
                    episode.episode_number == currentEp.episode_number
                ) {
                    EpisodeUpdate(id = episode.id!!, seen = true)
                } else {
                    null
                }
            }
        updateEpisode.awaitAll(duplicateUnseenEpisodes)
    }

    private fun downloadNextEpisodes() {
        if (downloadAheadAmount == 0) return
        val anime = currentAnime.value ?: return

        // Only download ahead if current + next episode is already downloaded too to avoid jank
        if (getCurrentEpisodeIndex() == currentPlaylist.value.lastIndex) return
        val currentEpisode = currentEpisode.value ?: return

        val nextEpisode = currentPlaylist.value[getCurrentEpisodeIndex() + 1]
        val episodesAreDownloaded =
            EpisodeLoader.isDownload(currentEpisode.toDomainEpisode()!!, anime) &&
                EpisodeLoader.isDownload(nextEpisode.toDomainEpisode()!!, anime)

        viewModelScope.launchIO {
            if (!episodesAreDownloaded) {
                return@launchIO
            }
            val episodesToDownload = getNextEpisodes.await(anime.id, nextEpisode.id!!)
                .take(downloadAheadAmount)
            downloadManager.downloadEpisodes(anime, episodesToDownload)
        }
    }

    /**
     * Determines if deleting option is enabled and nth to last episode actually exists.
     * If both conditions are satisfied enqueues episode for delete
     * @param chosenEpisode current episode, which is going to be marked as seen.
     */
    private fun deleteEpisodeIfNeeded(chosenEpisode: Episode) {
        // Determine which episode should be deleted and enqueue
        val currentEpisodePosition = currentPlaylist.value.indexOf(chosenEpisode)
        val removeAfterSeenSlots = downloadPreferences.removeAfterReadSlots().get()
        val episodeToDelete = currentPlaylist.value.getOrNull(
            currentEpisodePosition - removeAfterSeenSlots,
        )
        // If episode is completely seen no need to download it
        episodeToDownload = null

        // Check if deleting option is enabled and episode exists
        if (removeAfterSeenSlots != -1 && episodeToDelete != null) {
            enqueueDeleteSeenEpisodes(episodeToDelete)
        }
    }

    fun saveCurrentEpisodeWatchingProgress() {
        currentEpisode.value?.let { saveWatchingProgress(it) }
    }

    /**
     * Called when episode is changed in player or when activity is paused.
     */
    private fun saveWatchingProgress(episode: Episode) {
        viewModelScope.launchNonCancellable {
            saveEpisodeProgress(episode)
            saveEpisodeHistory(episode)
        }
    }

    private val episodeProgressSaver = EpisodeProgressSaver { updateEpisode.await(it) }

    /**
     * Saves this [episode] progress (last second seen and whether it's seen).
     * If incognito mode isn't on or has at least 1 tracker
     */
    private suspend fun saveEpisodeProgress(episode: Episode) {
        if (!incognitoMode || hasTrackers) {
            // Serialized so a save that read the episode before it was marked seen can't land after
            // the save that marks it (which would leave it unseen when the ending plays the next one).
            episodeProgressSaver.save(episode)
        }
    }

    /**
     * Saves this [episode] last seen history if incognito mode isn't on.
     */
    private suspend fun saveEpisodeHistory(episode: Episode) {
        if (!incognitoMode) {
            val episodeId = episode.id!!
            val seenAt = Date()
            upsertHistory.await(
                AnimeHistoryUpdate(episodeId, seenAt),
            )
        }
    }

    /**
     * Bookmarks the currently active episode.
     */
    fun bookmarkEpisode(episodeId: Long?, bookmarked: Boolean) {
        viewModelScope.launchNonCancellable {
            updateEpisode.await(
                EpisodeUpdate(
                    id = episodeId!!,
                    bookmark = bookmarked,
                ),
            )
        }
    }

    /**
     * Fillermarks the currently active episode.
     */
    fun fillermarkEpisode(episodeId: Long?, fillermarked: Boolean) {
        viewModelScope.launchNonCancellable {
            updateEpisode.await(
                EpisodeUpdate(
                    id = episodeId!!,
                    fillermark = fillermarked,
                ),
            )
        }
    }

    fun takeScreenshot(cachePath: String, showSubtitles: Boolean): InputStream? {
        val filename = cachePath + "/${System.currentTimeMillis()}_mpv_screenshot_tmp.png"
        val subtitleFlag = if (showSubtitles) "subtitles" else "video"

        MPVLib.command(arrayOf("screenshot-to-file", filename, subtitleFlag))
        val tempFile = File(filename).takeIf { it.exists() } ?: return null
        val newFile = File("$cachePath/mpv_screenshot.png")

        newFile.delete()
        tempFile.renameTo(newFile)
        return newFile.takeIf { it.exists() }?.inputStream()
    }

    /**
     * Saves the screenshot on the pictures directory and notifies the UI of the result.
     * There's also a notification to allow sharing the image somewhere else or deleting it.
     */
    fun saveImage(imageStream: () -> InputStream, timePos: Int?) {
        val anime = currentAnime.value ?: return

        val context = Injekt.get<Application>()
        val notifier = SaveImageNotifier(context)
        notifier.onClear()

        val seconds = timePos?.let { Utils.prettyTime(it) } ?: return
        val filename = generateFilename(anime, seconds) ?: return

        // Pictures directory.
        val relativePath = DiskUtil.buildValidFilename(anime.title)

        // Copy file in background.
        viewModelScope.launchNonCancellable {
            try {
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = imageStream,
                        name = filename,
                        location = Location.Pictures(relativePath),
                    ),
                )
                notifier.onComplete(uri)
                eventChannel.send(Event.SavedImage(SaveImageResult.Success(uri)))
            } catch (e: Throwable) {
                notifier.onError(e.message)
                eventChannel.send(Event.SavedImage(SaveImageResult.Error(e)))
            }
        }
    }

    /**
     * Shares the screenshot and notifies the UI with the path of the file to share.
     * The image must be first copied to the internal partition because there are many possible
     * formats it can come from, like a zipped chapter, in which case it's not possible to directly
     * get a path to the file and it has to be decompressed somewhere first. Only the last shared
     * image will be kept so it won't be taking lots of internal disk space.
     */
    fun shareImage(imageStream: () -> InputStream, timePos: Int?) {
        val anime = currentAnime.value ?: return

        val context = Injekt.get<Application>()
        val destDir = context.cacheImageDir

        val seconds = timePos?.let { Utils.prettyTime(it) } ?: return
        val filename = generateFilename(anime, seconds) ?: return

        try {
            viewModelScope.launchIO {
                destDir.deleteRecursively()
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = imageStream,
                        name = filename,
                        location = Location.Cache,
                    ),
                )
                eventChannel.send(Event.ShareImage(uri, seconds))
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
        }
    }

    /**
     * Sets the screenshot as art and notifies the UI of the result.
     */
    fun setAsArt(artType: ArtType, imageStream: () -> InputStream) {
        val anime = currentAnime.value ?: return
        val episode = currentEpisode.value ?: return

        viewModelScope.launchNonCancellable {
            val result = try {
                when (artType) {
                    ArtType.Cover -> anime.editCover(Injekt.get(), imageStream())
                    ArtType.Background -> anime.editBackground(Injekt.get(), imageStream())
                    ArtType.Thumbnail -> episode.editThumbnail(anime, Injekt.get(), imageStream())
                }

                if (anime.isLocal() || anime.favorite) {
                    SetAsArt.Success
                } else {
                    SetAsArt.AddToLibraryFirst
                }
            } catch (e: Exception) {
                SetAsArt.Error
            }
            eventChannel.send(Event.SetArtResult(result, artType))
        }
    }

    /**
     * Results of the save image feature.
     */
    sealed class SaveImageResult {
        class Success(val uri: Uri) : SaveImageResult()
        class Error(val error: Throwable) : SaveImageResult()
    }

    private fun updateTrackEpisodeSeen(episode: Episode) {
        if (basePreferences.incognitoMode().get() || !hasTrackers) return
        if (!trackPreferences.autoUpdateTrack().get()) return

        val anime = currentAnime.value ?: return
        val context = Injekt.get<Application>()

        viewModelScope.launchNonCancellable {
            trackEpisode.await(context, anime.id, episode.episode_number.toDouble())
        }
    }

    /**
     * Enqueues this [episode] to be deleted when [deletePendingEpisodes] is called. The download
     * manager handles persisting it across process deaths.
     */
    private fun enqueueDeleteSeenEpisodes(episode: Episode) {
        if (!episode.seen) return
        val anime = currentAnime.value ?: return
        viewModelScope.launchNonCancellable {
            downloadManager.enqueueEpisodesToDelete(listOf(episode.toDomainEpisode()!!), anime)
        }
    }

    /**
     * Deletes all the pending episodes. This operation will run in a background thread and errors
     * are ignored.
     */
    fun deletePendingEpisodes() {
        viewModelScope.launchNonCancellable {
            downloadManager.deletePendingEpisodes()
        }
    }

    /**
     * Returns the skipIntroLength used by this anime or the default one.
     */
    fun getAnimeSkipIntroLength(): Int {
        val default = gesturePreferences.defaultIntroLength().get()
        val anime = currentAnime.value ?: return default
        val skipIntroLength = anime.skipIntroLength
        val skipIntroDisable = anime.skipIntroDisable
        return when {
            skipIntroDisable -> 0
            skipIntroLength <= 0 -> default
            else -> anime.skipIntroLength
        }
    }

    /**
     * Updates the skipIntroLength for the open anime.
     */
    fun setAnimeSkipIntroLength(skipIntroLength: Long) {
        val anime = currentAnime.value ?: return
        if (!anime.favorite) return
        // Skip unnecessary database operation
        if (skipIntroLength == getAnimeSkipIntroLength().toLong()) return
        viewModelScope.launchIO {
            setAnimeViewerFlags.awaitSetSkipIntroLength(anime.id, skipIntroLength)
            _currentAnime.update { _ -> getAnime.await(anime.id) }
        }
    }

    /**
     * Generate a filename for the given [anime] and [timePos]
     */
    private fun generateFilename(
        anime: Anime,
        timePos: String,
    ): String? {
        val episode = currentEpisode.value ?: return null
        val filenameSuffix = " - $timePos"
        return DiskUtil.buildValidFilename(
            "${anime.title} - ${episode.name}".takeBytes(
                DiskUtil.MAX_FILE_NAME_BYTES - filenameSuffix.byteSize(),
            ),
        ) + filenameSuffix
    }

    /**
     * Returns the response of the AniSkipApi for this episode.
     *
     * AniSkip is keyed by MAL id, so it needs a MAL/AniList track (or an AniList→MAL conversion).
     * The network call is blocking, so it runs on IO instead of the player thread.
     */
    suspend fun aniSkipResponse(playerDuration: Int?): List<TimeStamp>? {
        val anime = currentAnime.value ?: return null
        val episode = currentEpisode.value ?: return null
        val episodeId = episode.id ?: return null
        if (aniSkipFetchedEpisodeId == episodeId) return null
        val duration = playerDuration?.takeIf { it > 0 } ?: return null
        val episodeNumber = resolveEpisodeNumber(episode)?.takeIf { it > 0 } ?: return null

        return withContext(Dispatchers.IO) {
            val tracks = getTracks.await(anime.id)
            val trackerManager = Injekt.get<TrackerManager>()
            var stamps: List<TimeStamp>? = null
            for (track in tracks) {
                val malId = when (val tracker = trackerManager.get(track.trackerId)) {
                    is MyAnimeList -> track.remoteId
                    is Anilist -> AniSkipApi().getMalIdFromAL(track.remoteId)
                    else -> null
                }
                if (malId == null || malId <= 0) continue
                stamps = AniSkipApi().getResult(malId.toInt(), episodeNumber, duration.toLong())
                if (stamps != null) break
            }
            if (stamps == null) {
                // No tracker (or the tracked entry has no MAL id): resolve by title so AniSkip still
                // works for people who don't use MAL/AniList.
                val malId = AniSkipApi().findMalId(anime.title)
                if (malId > 0) {
                    stamps = AniSkipApi().getResult(malId.toInt(), episodeNumber, duration.toLong())
                }
                if (tracks.isEmpty()) {
                    logcat { "AniSkip: no tracks for anime ${anime.id}; title lookup malId=$malId" }
                }
            }
            if (stamps != null) aniSkipFetchedEpisodeId = episodeId
            stamps
        }
    }

    /** Episode numbers are sometimes -1 in extensions; fall back to the visible episode name. */
    private fun resolveEpisodeNumber(
        episode: eu.kanade.tachiyomi.data.database.models.anime.Episode,
    ): Int? {
        episode.episode_number.toInt().takeIf { it > 0 }?.let { return it }
        val explicit = Regex(
            """(?i)(?:episode|ep\.?|cap[ií]tulo|chapter|ch\.?)\s*(\d+(?:\.\d+)?)""",
        ).find(episode.name)?.groupValues?.getOrNull(1)
        val generic = explicit ?: Regex("""(\d+(?:\.\d+)?)\s*$""")
            .find(episode.name)
            ?.groupValues
            ?.getOrNull(1)
        return generic?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
    }

    /** Whether openings or endings are handled at all; AniSkip is only queried when they are. */
    val introSkipEnabled: Boolean
        get() = playerPreferences.openingSkipMode().get() != ChapterSkipMode.Off ||
            playerPreferences.endingSkipMode().get() != ChapterSkipMode.Off

    fun resetChapterSkipState() {
        chapterSkipPlanner.reset()
        aniSkipFetchedEpisodeId = null
    }

    private val chapterSkipPlanner = ChapterSkipPlanner()

    private fun plannerChapters() = chapters.value.map {
        ChapterSkipPlanner.Chapter(start = it.start, type = it.chapterType, name = it.name)
    }

    fun setChapter(position: Float) {
        getCurrentChapter(position)?.let { (_, chapter) ->
            if (currentChapter.value != chapter) {
                _currentChapter.update { _ -> chapter }
            }
        }

        // Chapters and positions can still belong to the previous video while one is loading
        if (isLoadingEpisode.value) return

        val action = chapterSkipPlanner.onPosition(
            episodeKey = currentEpisode.value?.id,
            position = position,
            duration = duration.value,
            chapters = plannerChapters(),
            settings = ChapterSkipPlanner.Settings(
                openingMode = playerPreferences.openingSkipMode().get(),
                endingMode = playerPreferences.endingSkipMode().get(),
                countdownSeconds = playerPreferences.waitingTimeIntroSkip().get(),
                hasNextEpisode = hasNextEpisode.value,
            ),
        )
        applyChapterSkipAction(action)
    }

    fun onSkipIntro() {
        if (isLoadingEpisode.value) return
        applyChapterSkipAction(
            chapterSkipPlanner.onButtonPressed(
                position = pos.value,
                duration = duration.value,
                chapters = plannerChapters(),
            ),
        )
    }

    private fun applyChapterSkipAction(action: ChapterSkipPlanner.Action) {
        when (action) {
            ChapterSkipPlanner.Action.None -> _skipIntroText.update { _ -> null }

            is ChapterSkipPlanner.Action.ShowSkipButton -> updateSkipIntroButton(action.chapter.type)

            is ChapterSkipPlanner.Action.CountingDown -> {
                if (action.started) {
                    val text = if (action.playNext) {
                        activity.stringResource(
                            AYMR.strings.player_ending_play_next_toast,
                            action.chapter.name,
                            action.secondsLeft,
                        )
                    } else {
                        activity.stringResource(
                            AYMR.strings.player_aniskip_dontskip_toast,
                            action.chapter.name,
                            action.secondsLeft,
                        )
                    }
                    activity.showToast(text)
                }
                _skipIntroText.update { _ -> activity.stringResource(AYMR.strings.player_aniskip_dontskip) }
            }

            is ChapterSkipPlanner.Action.SkipTo -> {
                updateSkipIntroButton(action.chapter.type)
                seekToWithText(
                    // Seek to whole seconds, so round up to land past the chapter's start
                    seekValue = ceil(action.position).toInt(),
                    text = activity.stringResource(AYMR.strings.player_aniskip_skip, action.chapter.name),
                )
            }

            is ChapterSkipPlanner.Action.EndOfEpisode -> {
                if (playerPreferences.autoplayEnabled().get() && hasNextEpisode.value) {
                    playNextEpisodeAfterEnding()
                } else {
                    updateSkipIntroButton(action.chapter.type)
                    // Let the video end; mpv keeps the last frame (keep-open)
                    seekToWithText(
                        seekValue = duration.value.toInt(),
                        text = activity.stringResource(AYMR.strings.player_aniskip_skip, action.chapter.name),
                    )
                }
            }

            is ChapterSkipPlanner.Action.PlayNext -> playNextEpisodeAfterEnding()
        }
    }

    /**
     * The rest of the episode is the ending: handle it as reaching the end of the video (marks the
     * episode seen with the usual progress threshold) and start the next one, as autoplay does.
     */
    private fun playNextEpisodeAfterEnding() {
        // Don't leave "Skip Ending" up while the next episode loads
        _skipIntroText.update { _ -> null }
        val totalSeconds = duration.value.toInt()
        if (totalSeconds > 0) onSecondReached(totalSeconds, totalSeconds)
        changeEpisode(previous = false, autoPlay = true)
    }

    private fun updateSkipIntroButton(chapterType: ChapterType) {
        val skipButtonString = chapterType.getStringRes()

        _skipIntroText.update { _ ->
            skipButtonString?.let {
                activity.stringResource(
                    AYMR.strings.player_skip_action,
                    activity.stringResource(it),
                )
            }
        }
    }

    private fun getCurrentChapter(position: Float? = null): IndexedValue<IndexedSegment>? {
        return chapters.value.withIndex()
            .filter { it.value.start <= (position ?: pos.value) }
            .maxByOrNull { it.value.start }
    }

    fun setPrimaryCustomButtonTitle(button: CustomButton) {
        _primaryButtonTitle.update { _ -> button.name }
    }

    sealed class Event {
        data class SetArtResult(val result: SetAsArt, val artType: ArtType) : Event()
        data class SavedImage(val result: SaveImageResult) : Event()
        data class ShareImage(val uri: Uri, val seconds: String) : Event()
    }
}

fun CustomButton.execute() {
    MPVLib.command(arrayOf("script-message", "call_button_$id"))
}

fun CustomButton.executeLongPress() {
    MPVLib.command(arrayOf("script-message", "call_button_${id}_long"))
}

fun Float.normalize(inMin: Float, inMax: Float, outMin: Float, outMax: Float): Float {
    return (this - inMin) * (outMax - outMin) / (inMax - inMin) + outMin
}
