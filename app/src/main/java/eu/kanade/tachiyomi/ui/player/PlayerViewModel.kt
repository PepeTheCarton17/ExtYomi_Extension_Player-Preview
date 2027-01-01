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
import android.os.SystemClock
import android.provider.Settings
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
import eu.kanade.domain.entries.anime.interactor.UpdateAnime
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
import eu.kanade.tachiyomi.animesource.CarouselAnimeSource
import eu.kanade.tachiyomi.animesource.CarouselConfig
import eu.kanade.tachiyomi.animesource.CarouselFeedItem
import eu.kanade.tachiyomi.animesource.CarouselFollowedProfile
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.ThumbnailInfo
import eu.kanade.tachiyomi.animesource.model.TileInfo
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.database.models.anime.Episode
import eu.kanade.tachiyomi.data.database.models.anime.EpisodeImpl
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
import eu.kanade.tachiyomi.extension.anime.AnimeExtensionManager
import eu.kanade.tachiyomi.source.anime.ExternalVideoSource
import eu.kanade.tachiyomi.ui.player.cache.VideoCacheProxy
import eu.kanade.tachiyomi.ui.player.carousel.CarouselDownloadUiState
import eu.kanade.tachiyomi.ui.player.carousel.CarouselFeedState
import eu.kanade.tachiyomi.ui.player.carousel.CarouselLiveState
import eu.kanade.tachiyomi.ui.player.carousel.CarouselMaterializer
import eu.kanade.tachiyomi.ui.player.carousel.CarouselPlaybackCore
import eu.kanade.tachiyomi.ui.player.carousel.CarouselPreferences
import eu.kanade.tachiyomi.ui.player.carousel.CarouselPrefetcher
import eu.kanade.tachiyomi.ui.player.carousel.CarouselProfileCategoryDialog
import eu.kanade.tachiyomi.ui.player.carousel.CarouselProfileEntry
import eu.kanade.tachiyomi.ui.player.carousel.CarouselProfileTab
import eu.kanade.tachiyomi.ui.player.carousel.CarouselProgressCore
import eu.kanade.tachiyomi.ui.player.carousel.CarouselSearchUiState
import eu.kanade.tachiyomi.ui.player.carousel.CarouselSourceProfile
import eu.kanade.tachiyomi.ui.player.carousel.CarouselUiState
import eu.kanade.tachiyomi.ui.player.carousel.CarouselWatchedKey
import eu.kanade.tachiyomi.ui.player.carousel.buildCarouselEntryItems
import eu.kanade.tachiyomi.ui.player.carousel.carouselStableKey
import eu.kanade.tachiyomi.ui.player.carousel.normalizeCarouselChannel
import eu.kanade.tachiyomi.ui.player.carousel.runCarouselCatching
import eu.kanade.tachiyomi.ui.player.cast.CastProgressSync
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
import eu.kanade.tachiyomi.ui.player.network.NetworkStreamRequest
import eu.kanade.tachiyomi.ui.player.network.NetworkStreamSource
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import eu.kanade.tachiyomi.ui.player.utils.AniSkipResult
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipMode
import eu.kanade.tachiyomi.ui.player.utils.ChapterSkipPlanner
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.ui.player.utils.EpisodeProgressSaver
import eu.kanade.tachiyomi.ui.player.utils.PlaybackEarlyEndDetector
import eu.kanade.tachiyomi.ui.player.utils.PlaybackStallDetector
import eu.kanade.tachiyomi.ui.player.utils.RememberedTrack
import eu.kanade.tachiyomi.ui.player.utils.TrackSelect
import eu.kanade.tachiyomi.ui.player.utils.episodeDurationSecondsFromMillis
import eu.kanade.tachiyomi.ui.player.utils.subtitle.OpenSubtitlesProvider
import eu.kanade.tachiyomi.ui.player.utils.subtitle.OpenSubtitlesSearch
import eu.kanade.tachiyomi.ui.player.utils.subtitle.OpenSubtitlesUiState
import eu.kanade.tachiyomi.ui.player.utils.subtitle.RemoteSubtitle
import eu.kanade.tachiyomi.ui.player.utils.subtitle.SubtitleProvider
import eu.kanade.tachiyomi.ui.player.utils.subtitle.detectSubtitleExtension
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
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
import tachiyomi.domain.category.anime.interactor.SetAnimeCategories
import tachiyomi.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.domain.custombuttons.model.CustomButton
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.history.anime.interactor.GetAnimeHistory
import tachiyomi.domain.history.anime.interactor.GetNextEpisodes
import tachiyomi.domain.history.anime.interactor.UpsertAnimeHistory
import tachiyomi.domain.history.anime.model.AnimeHistoryUpdate
import tachiyomi.domain.items.episode.interactor.GetEpisode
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

private const val STALL_TIMEOUT_SECONDS = 30
private const val CAROUSEL_BUFFER_STALL_SECONDS = 8
private const val PRELOAD_NEXT_EPISODE_PROGRESS = 0.75f
private const val PRELOAD_NEXT_EPISODE_HOSTERS = 3
private const val CAROUSEL_HOLD_SPEED_BASE = 2f
private const val CAROUSEL_HOLD_SPEED_MIN = 0.25f
private const val CAROUSEL_HOLD_SPEED_MAX = 4f
private const val CAROUSEL_HOLD_SPEED_DRAG_SENSITIVITY = 0.01f
private const val CAROUSEL_PREFETCH_NEXT_ITEMS = 2
private const val CAROUSEL_PREFETCH_DELAY_MS = 500L
private const val CAROUSEL_PREFETCH_CLEANUP_DISTANCE = 5
private const val CAROUSEL_SEARCH_RECENT_LIMIT = 8
private const val CAROUSEL_MAX_WATCHED_SKIP_PAGES = 4
private const val CAROUSEL_SUBTITLE_SCALE = 0.55
private const val CAROUSEL_SUBTITLE_SYNC_TOLERANCE_SECONDS = 0.15
private const val MAX_VIDEO_SELECTION_ATTEMPTS = 100
private const val NETWORK_STREAM_ANIME_ID = Long.MIN_VALUE + 101
private const val NETWORK_STREAM_EPISODE_ID = Long.MIN_VALUE + 102

/** Gives the watch party the few mpv calls it needs; ExtYomi drives mpv through [MPVLib]. */
internal object MpvPropertyBridge {
    fun getPropertyDouble(name: String): Double? = runCatching { MPVLib.getPropertyDouble(name) }.getOrNull()

    fun setPropertyDouble(name: String, value: Double) {
        MPVLib.setPropertyDouble(name, value)
    }
}

class PlayerViewModelProviderFactory(
    private val activity: PlayerActivity,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val viewModel = PlayerViewModel(activity, extras.createSavedStateHandle())
        return modelClass.cast(viewModel) ?: error("Unexpected ViewModel type ${modelClass.name}")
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
    private val setAnimeCategories: SetAnimeCategories = Injekt.get(),
    private val getTracks: GetAnimeTracks = Injekt.get(),
    private val upsertHistory: UpsertAnimeHistory = Injekt.get(),
    private val updateEpisode: UpdateEpisode = Injekt.get(),
    private val setAnimeViewerFlags: SetAnimeViewerFlags = Injekt.get(),
    internal val playerPreferences: PlayerPreferences = Injekt.get(),
    internal val gesturePreferences: GesturePreferences = Injekt.get(),
    private val carouselPreferences: CarouselPreferences = Injekt.get(),
    private val animeRepository: AnimeRepository = Injekt.get(),
    private val getAnimeHistory: GetAnimeHistory = Injekt.get(),
    private val extensionManager: AnimeExtensionManager = Injekt.get(),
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
    val isCasting = MutableStateFlow(false)

    internal val mpv get() = MpvPropertyBridge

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

    @Volatile
    private var autoSwitchJob: Job? = null
    private val stallDetector = PlaybackStallDetector(STALL_TIMEOUT_SECONDS)
    private val earlyEndDetector = PlaybackEarlyEndDetector()

    @Volatile
    private var playbackStartPosition = 0f

    @Volatile
    private var playbackProgressed = false
    private var stallWatchdogJob: Job? = null
    private var preloadedEpisodeId: Long? = null
    private var downloadedSwitchEpisodeId: Long? = null

    private val _chapters = MutableStateFlow<List<IndexedSegment>>(emptyList())
    val chapters = _chapters.asStateFlow()

    // Chapter skipping must wait until the new file's chapter layers were replaced, but not for
    // track loading: slow external tracks otherwise blocked skipping for the whole episode.
    @Volatile
    private var chapterSkippingReady = false

    // Chapters are rebuilt from layers so a late mpv chapter-list event, a new quality or a
    // failed/slow AniSkip request can never leave stale timestamps from another video behind.
    private var playerChapters: List<IndexedSegment> = emptyList()
    private var sourceStamps: List<TimeStamp> = emptyList()
    private var downloadStamps: List<TimeStamp> = emptyList()
    private var aniSkipStamps: List<TimeStamp> = emptyList()

    @Volatile
    private var chapterDurationSeconds: Int? = null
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
    private val subtitlePreferences: SubtitlePreferences = Injekt.get()

    // Automatic subtitle guard: key of the episode/video already attempted (or in flight).
    private val autoSubtitleLock = Any()
    private var autoSubtitleAttemptKey: String? = null
    private var autoSubtitleJob: Job? = null

    // OpenSubtitles search dialog state; null means hidden.
    private val _openSubtitlesState = MutableStateFlow<OpenSubtitlesUiState?>(null)
    val openSubtitlesState = _openSubtitlesState.asStateFlow()
    private val _openSubtitlesQuery = MutableStateFlow("")
    val openSubtitlesQuery = _openSubtitlesQuery.asStateFlow()
    private var openSubtitlesSearchJob: Job? = null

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

    // ====== Carousel player state ======
    private val _isCarouselMode = MutableStateFlow(false)
    val isCarouselMode: StateFlow<Boolean> = _isCarouselMode.asStateFlow()

    private val _carouselState = MutableStateFlow(CarouselUiState())
    val carouselState: StateFlow<CarouselUiState> = _carouselState.asStateFlow()

    private var carouselFeedJob: Job? = null
    private var carouselLoadMoreJob: Job? = null
    private var carouselSearchJob: Job? = null
    private var carouselSearchOpenJob: Job? = null
    private var carouselPlayJob: Job? = null
    private var carouselPrefetchJob: Job? = null
    private var carouselProfileJob: Job? = null
    private var resumeCarouselAfterProfileOverlay = false
    private var resumeCarouselAfterExternalProfile = false
    private val carouselFeedToken = AtomicInteger(0)
    private val carouselSearchToken = AtomicInteger(0)
    private val carouselPlayToken = AtomicInteger(0)
    private var carouselPage = 1
    private var carouselFilters: AnimeFilterList = AnimeFilterList()
    private val carouselCleanedIndices = ConcurrentHashMap.newKeySet<Int>()
    private val carouselFollowState = ConcurrentHashMap<String, Boolean>()
    private val carouselRecentBySource = ConcurrentHashMap<Long, List<String>>()
    private val carouselMaterializer by lazy { CarouselMaterializer() }
    private val carouselPrefetcher by lazy { CarouselPrefetcher() }
    private val updateAnime by lazy { Injekt.get<UpdateAnime>() }
    private val getEpisodeInteractor by lazy { Injekt.get<GetEpisode>() }
    private var savedLoopFile: String? = null
    private var savedAbLoopA: String? = null
    private var savedAbLoopB: String? = null
    private var savedSubScale: String? = null
    private var savedSubVisibility: String? = null
    private var savedLoopStateValid = false
    private var carouselHoldOriginalSpeed: Float? = null
    private var carouselHoldCurrentSpeed: Float = CAROUSEL_HOLD_SPEED_BASE

    // When every fetched page was filtered out as already watched, replay them for this session
    // instead of leaving the feed empty forever.
    @Volatile
    private var carouselAllowWatched = false

    @Volatile
    private var carouselPendingAdvance = false

    @Volatile
    private var carouselFollowedEntryUrls: Set<String> = emptySet()

    @Volatile
    private var carouselExtensionMutedChannels: Set<String> = emptySet()
    private var carouselStallRecoveryCount = 0
    private var carouselStallAnchorSeconds: Float? = null
    private var carouselPendingResumeMs: Long? = null

    // mpv keeps the last subtitle text; gate it with the current subtitle's [start, end] window so
    // carousel subtitles appear and disappear with the dialogue instead of lingering.
    private var carouselSubtitleRaw: String = ""
    private var carouselSubtitleStartSeconds: Double? = null
    private var carouselSubtitleEndSeconds: Double? = null
    private var carouselSubtitleHideJob: Job? = null

    init {
        viewModelScope.launchIO {
            for ((sourceId, change) in trackChoiceWrites) {
                RememberedTracksStore.shared(activity).update(sourceId, change)
            }
        }
        viewModelScope.launchIO {
            downloadManager.downloadCompleted.collect { download ->
                if (isCarouselMode.value) {
                    _carouselState.update { state ->
                        if (state.episodeId == download.episode.id) {
                            state.copy(
                                downloadState = CarouselDownloadUiState.Downloaded,
                                downloadProgress = 100,
                            )
                        } else {
                            state
                        }
                    }
                }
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
            downloadManager.statusFlow().collect { download ->
                if (!isCarouselMode.value) return@collect
                _carouselState.update { state ->
                    if (state.episodeId != download.episode.id) return@update state
                    state.copy(
                        downloadState = download.status.toCarouselDownloadUiState(),
                        downloadProgress = download.progress.coerceIn(0, 100),
                    )
                }
            }
        }
        viewModelScope.launchIO {
            downloadManager.progressFlow().collect { download ->
                if (!isCarouselMode.value) return@collect
                _carouselState.update { state ->
                    if (state.episodeId != download.episode.id) return@update state
                    val mapped = download.status.toCarouselDownloadUiState()
                    state.copy(
                        downloadState = if (
                            mapped == CarouselDownloadUiState.NotDownloaded && download.progress > 0
                        ) {
                            CarouselDownloadUiState.Downloading
                        } else {
                            mapped
                        },
                        downloadProgress = download.progress.coerceIn(0, 100),
                    )
                }
            }
        }
        observeCarouselLiveState()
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

    /**
     * Clears the track lists of the previous file before mpv replaces it. Otherwise, when a
     * fallback video has embedded audio (or a different set of tracks), onFinishLoadingTracks
     * could select a track id from the failed video and leave the new episode without sound.
     */
    fun resetTracksForVideoLoad() {
        _audioTracks.update { listOf(VideoTrack(-1, activity.stringResource(MR.strings.off), null)) }
        _subtitleTracks.update { emptyList() }
        _selectedAudio.update { -1 }
        _selectedSubtitles.update { Pair(-1, -1) }
        isLoadingTracks.update { true }
        if (isCarouselMode.value) {
            resetCarouselSubtitle()
        }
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

            if (isCarouselMode.value) {
                ensureCarouselAudioSelected()
                ensureCarouselSubtitleSelected()
            } else if (!isLoadingTracks.value) {
                onFinishLoadingTracks()
            }
        }
    }

    /**
     * Carousel videos alternate between video-only DASH streams with an external audio track and
     * muxed files with embedded audio. After a failed video mpv can keep `aid` at "no" or at a
     * track id that does not exist in the next file; select a real audio track whenever there is
     * one so the rest of the carousel does not stay silent.
     */
    private fun ensureCarouselAudioSelected() {
        val available = audioTracks.value.filter { it.id != -1 }
        if (available.isEmpty()) return
        val rawSelected = MPVLib.getPropertyString("aid")
        val selected = rawSelected?.toIntOrNull() ?: -1
        if (available.any { it.id == selected }) {
            updateAudio(selected)
            return
        }
        // "auto" means mpv is about to pick a valid track by itself.
        if (rawSelected == "auto") return
        val expectsExternal = currentVideo.value?.audioTracks?.isNotEmpty() == true
        // External audio is added after the file's own tracks, so the last one is the track
        // setupTracks just added with `audio-add ... select`.
        val track = if (expectsExternal) available.last() else available.first()
        activity.player.aid = track.id
        updateAudio(track.id)
        logcat(LogPriority.INFO) {
            "Carousel audio selected after file load: ${track.id} (${track.name})"
        }
    }

    /**
     * Selects the remembered/preferred subtitle track for the current carousel item, if any.
     * The mpv subtitle rendering stays hidden in carousel mode; the selected track's `sub-text`
     * is drawn by the Compose overlay above the author caption.
     */
    private fun ensureCarouselSubtitleSelected() {
        val available = subtitleTracks.value.filter { it.id != -1 }
        if (available.isEmpty()) {
            if (MPVLib.getPropertyString("sid") != "no") {
                activity.player.sid = -1
            }
            activity.player.secondarySid = -1
            updateSubtitle(-1, -1)
            return
        }
        val remembered = rememberedTracks()
        if (remembered.subtitle?.off == true) {
            activity.player.sid = -1
            activity.player.secondarySid = -1
            updateSubtitle(-1, -1)
            return
        }
        val preferred = remembered.subtitle?.findIn(subtitleTracks.value)
            ?: trackSelect.getPreferredTrackIndex(subtitleTracks.value)
        if (preferred != null) {
            activity.player.secondarySid = -1
            activity.player.sid = preferred.id
            updateSubtitle(preferred.id, -1)
        } else {
            activity.player.sid = -1
            activity.player.secondarySid = -1
            updateSubtitle(-1, -1)
        }
    }

    /**
     * When all subtitle/audio tracks are loaded, select the preferred one based on preferences,
     * or select the first one in the list if trackSelect fails.
     */
    fun onFinishLoadingTracks() {
        val remembered = rememberedTracks()
        if (remembered.subtitle?.off == true) {
            activity.player.sid = -1
            activity.player.secondarySid = -1
            updateSubtitle(-1, -1)
        } else {
            val preferredSubtitle = remembered.subtitle?.findIn(subtitleTracks.value)
                ?: trackSelect.getPreferredTrackIndex(subtitleTracks.value)
            if (preferredSubtitle != null) {
                activity.player.sid = preferredSubtitle.id
                activity.player.secondarySid = -1
            } else {
                // No requested/remembered language matched: don't auto-pick an arbitrary track.
                activity.player.sid = -1
                activity.player.secondarySid = -1
                updateSubtitle(-1, -1)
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
        maybeAutoDownloadSubtitle()
        // Chapter skipping is ignored while the episode loads; evaluate the current position now
        // that loading is done so auto-skip still fires if no further time-pos update arrives.
        setChapter(pos.value)
    }

    /**
     * Carousel mode adds only its first audio track plus the subtitle tracks, so the loading
     * spinner can clear as soon as the video file is loaded instead of waiting for a long list
     * of alternate tracks to open.
     */
    fun onCarouselTracksReady() {
        isLoadingTracks.update { _ -> true }
        updateIsLoadingEpisode(false)
        setPausedState()
        // setupTracks has already issued the audio-add/sub-add commands; reloading the list now
        // makes the remembered/preferred subtitle selection deterministic after all tracks exist.
        loadTracks()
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

    @Synchronized
    fun loadChapters() {
        val chapters = mutableListOf<IndexedSegment>()
        val count = MPVLib.getPropertyInt("chapter-list/count") ?: 0
        for (i in 0 until count) {
            val title = MPVLib.getPropertyString("chapter-list/$i/title").orEmpty()
            val time = MPVLib.getPropertyInt("chapter-list/$i/time") ?: continue
            chapters.add(
                IndexedSegment(
                    name = title,
                    start = time.toFloat(),
                    index = 0,
                ),
            )
        }
        playerChapters = chapters.sortedBy { it.start }
        rebuildChapters()
    }

    @Synchronized
    fun setSourceTimestamps(stamps: List<TimeStamp>, durationSeconds: Int? = null) {
        sourceStamps = stamps
        rebuildChapters(durationSeconds)
    }

    @Synchronized
    fun setDownloadTimestamps(stamps: List<TimeStamp>, durationSeconds: Int? = null) {
        downloadStamps = stamps
        rebuildChapters(durationSeconds)
    }

    @Synchronized
    fun setAniSkipTimestamps(stamps: List<TimeStamp>, durationSeconds: Int? = null) {
        aniSkipStamps = stamps
        rebuildChapters(durationSeconds)
    }

    /** Installs AniSkip layers, resets the planner and evaluates the latest player position. */
    @Synchronized
    fun applyAniSkipTimestamps(stamps: List<TimeStamp>, durationSeconds: Int? = null) {
        aniSkipStamps = stamps
        rebuildChapters(durationSeconds)
        chapterSkipPlanner.reset()
        _skipIntroText.update { null }
        setChapter(pos.value)
    }

    /** Drops every chapter layer from the previous video as soon as a new file is handed to mpv. */
    @Synchronized
    fun resetChaptersForFile() {
        playerChapters = emptyList()
        sourceStamps = emptyList()
        downloadStamps = emptyList()
        aniSkipStamps = emptyList()
        chapterDurationSeconds = null
        _currentChapter.update { _ -> null }
        _chapters.update { _ -> emptyList() }
    }

    @Synchronized
    private fun rebuildChapters(durationSeconds: Int? = null) {
        if (durationSeconds != null && durationSeconds > 0) {
            chapterDurationSeconds = durationSeconds
        }
        val mediaDuration = chapterDurationSeconds ?: duration.value.takeIf { it > 0f }?.toInt()
        var merged = playerChapters
        merged = ChapterUtils.mergeChapters(merged, sourceStamps, mediaDuration)
        merged = ChapterUtils.mergeChapters(merged, downloadStamps, mediaDuration)
        merged = ChapterUtils.mergeChapters(merged, aniSkipStamps, mediaDuration)
        _chapters.update { _ -> merged }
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

    private fun openSubtitlesSeason(anime: Anime, episode: Episode?): Int? =
        OpenSubtitlesSearch.detectSeason(
            rawTitle = anime.title,
            storedSeason = anime.seasonNumber,
            episodeName = episode?.name,
        )

    fun updateOpenSubtitlesQuery(query: String) {
        _openSubtitlesQuery.update { query }
    }

    fun searchOpenSubtitles(query: String? = null) {
        val anime = currentAnime.value ?: return
        val episode = currentEpisode.value
        val requestedQuery = query?.trim()?.takeIf { it.isNotBlank() }
        val searchQuery = requestedQuery ?: anime.title
        _openSubtitlesQuery.update { searchQuery }

        openSubtitlesSearchJob?.cancel()
        _openSubtitlesState.update { OpenSubtitlesUiState.Loading }
        openSubtitlesSearchJob = viewModelScope.launchIO {
            try {
                val languages = openSubtitlesLanguages()
                val results = if (requestedQuery == null) {
                    // Opening the dialog uses the classic title + episode search so there is
                    // content even when the stricter relevance pass would filter everything.
                    subtitleProvider.searchByDownloads(
                        query = anime.title,
                        languages = languages,
                        season = null,
                        episode = episode?.episode_number?.takeIf { it > 0f }?.toInt(),
                    )
                } else {
                    subtitleProvider.search(
                        query = searchQuery,
                        languages = languages,
                        season = openSubtitlesSeason(anime, episode),
                        episode = episode?.let { resolveEpisodeNumber(it) },
                    ).ifEmpty {
                        subtitleProvider.searchByDownloads(
                            query = searchQuery,
                            languages = languages,
                            season = null,
                            episode = episode?.episode_number?.takeIf { it > 0f }?.toInt(),
                        )
                    }
                }
                _openSubtitlesState.update {
                    if (results.isEmpty()) {
                        OpenSubtitlesUiState.Empty
                    } else {
                        OpenSubtitlesUiState.Results(results)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "OpenSubtitles search failed" }
                _openSubtitlesState.update { OpenSubtitlesUiState.Error }
            }
        }
    }

    fun downloadOpenSubtitle(subtitle: RemoteSubtitle) {
        viewModelScope.launchIO {
            try {
                attachRemoteSubtitle(subtitle)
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

    /** Downloads [subtitle], writes it to the cache and adds/selects it in mpv. */
    private suspend fun attachRemoteSubtitle(subtitle: RemoteSubtitle) {
        val bytes = subtitleProvider.download(subtitle)

        val dir = File(cachePath, "opensubtitles").apply { mkdirs() }
        val extension = detectSubtitleExtension(bytes)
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
                MPVLib.setPropertyBoolean("sub-visibility", !isCarouselMode.value)
                activity.player.sid = newSid
                updateSubtitle(newSid, activity.player.secondarySid)
            }
            logcat(LogPriority.INFO) {
                "OpenSubtitles added ${file.name} (${file.length()} bytes), sid=$newSid"
            }
        }
    }

    /**
     * When an episode finishes loading without any subtitle track and automatic subtitles are on
     * for its series, fetches and attaches the most downloaded OpenSubtitles match once per
     * anime+episode+video. Failures are logged silently; the manual dialog state is untouched.
     */
    private fun maybeAutoDownloadSubtitle() {
        if (subtitleTracks.value.isNotEmpty()) return
        val anime = currentAnime.value ?: return
        val episode = currentEpisode.value ?: return
        val video = currentVideo.value ?: return
        val seriesKey = subtitlePreferences.seriesKey(anime.id, anime.url)
        if (!subtitlePreferences.isAutoSubtitlesEnabled(seriesKey)) return

        val episodeKey = episode.id?.toString()?.takeIf { it.isNotBlank() } ?: episode.url
        val videoKey = video.videoUrl.ifBlank { video.videoTitle }
        val attemptKey = "$seriesKey|$episodeKey|$videoKey"

        synchronized(autoSubtitleLock) {
            if (autoSubtitleAttemptKey == attemptKey) return
            autoSubtitleJob?.cancel()
            autoSubtitleAttemptKey = attemptKey
            autoSubtitleJob = viewModelScope.launchIO {
                try {
                    val results = subtitleProvider.searchByDownloads(
                        query = anime.title,
                        languages = openSubtitlesLanguages(),
                        season = null,
                        episode = episode.episode_number.takeIf { it > 0f }?.toInt(),
                    )
                    val best = results.firstOrNull() ?: return@launchIO
                    if (subtitleTracks.value.isNotEmpty()) return@launchIO
                    attachRemoteSubtitle(best)
                    loadTracks()
                    withUIContext {
                        activity.toast(activity.stringResource(AYMR.strings.player_opensubtitles_added))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logcat(LogPriority.ERROR, e) { "Automatic OpenSubtitles download failed" }
                }
            }
        }
    }

    fun dismissOpenSubtitles() {
        openSubtitlesSearchJob?.cancel()
        openSubtitlesSearchJob = null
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
        if (_isCarouselMode.value) {
            // time-pos observes as an integer; read mpv's double value so subtitle start/end
            // gating is not truncated to the previous second and never flickers at line starts.
            refreshCarouselSubtitle(currentCarouselPositionSeconds())
        }
        // An unasked jump to the last frame is not watched time; ignore it for progress/history.
        val totalSeconds = effectiveDurationSeconds()
        if (!earlyEndDetector.onPosition(pos, totalSeconds.takeIf { it > 0f })) return false
        // The paused phone still reports its own, older position (a resize redraws by seeking); while
        // casting, the device's position is the one shown and saved.
        if (isCasting.value) return false
        if (!paused.value) forgetCastPosition()
        if (pos > playbackStartPosition + 0.25f) playbackProgressed = true
        onSecondReached(pos.toInt(), totalSeconds.toInt())
        _pos.update { pos }
        maybePreloadNextEpisode(pos)
        return true
    }

    /** Whether the current file actually advanced playback (not just jumped to its last frame). */
    fun hasPlaybackProgressed(): Boolean = playbackProgressed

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
        // A new file starts with a clean skip planner and chapter layers: positions/chapters from
        // the previous video must not mark chapters of this one as already handled or linger in
        // the seek bar.
        chapterSkippingReady = false
        chapterSkipPlanner.reset()
        _skipIntroText.update { null }
        resetChaptersForFile()
        failedPlaybackId.set(-1)
        playbackProgressed = false
        duration.update { 0f }
        val newPlaybackId = ++playbackId
        pendingPlaybackChoicePlaybackId = if (pendingPlaybackChoice != null) newPlaybackId else -1
        newPlaybackId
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
                var armed = false
                var lastPosition = currentCarouselPositionSeconds().toFloat()
                var lastProgressAt = SystemClock.elapsedRealtime()
                while (true) {
                    delay(1.seconds)
                    if (playbackId != this@PlayerViewModel.playbackId) break
                    // The player pauses itself while a video loads; only a pause after that is the user's
                    val pausedByUser = (paused.value && !isLoadingEpisode.value) ||
                        isCasting.value ||
                        activity.isInPictureInPictureMode
                    if (stallDetector.tick(pausedByUser)) {
                        activity.runOnUiThread { MPVLib.command(arrayOf("stop")) }
                        onPlaybackError(
                            playbackId,
                            activity.stringResource(AYMR.strings.player_video_stalled, STALL_TIMEOUT_SECONDS),
                        )
                        break
                    }
                    if (!_isCarouselMode.value) {
                        if (!stallDetector.isActive) break
                        continue
                    }
                    val state = _carouselState.value
                    val now = SystemClock.elapsedRealtime()
                    val position = currentCarouselPositionSeconds().toFloat()
                    val waiting = pausedByUser ||
                        state.paused ||
                        state.itemLoading ||
                        state.itemError != null ||
                        isLoadingEpisode.value ||
                        state.profileVisible ||
                        state.search.visible ||
                        sheetShown.value != Sheets.None
                    if (waiting) {
                        lastPosition = position
                        lastProgressAt = now
                        if (state.itemLoading ||
                            isLoadingEpisode.value ||
                            state.profileVisible ||
                            state.search.visible
                        ) {
                            armed = false
                        }
                        continue
                    }
                    if (!armed) {
                        lastPosition = position
                        lastProgressAt = now
                        if (position >= 0.25f) armed = true
                        continue
                    }
                    if (abs(position - lastPosition) >= 0.05f) {
                        lastPosition = position
                        lastProgressAt = now
                        val anchor = carouselStallAnchorSeconds
                        if (anchor != null && abs(position - anchor) >= 3f) {
                            carouselStallAnchorSeconds = null
                            carouselStallRecoveryCount = 0
                        }
                        continue
                    }
                    if (now - lastProgressAt < CAROUSEL_BUFFER_STALL_SECONDS * 1000L) continue
                    carouselStallRecoveryCount++
                    lastPosition = position
                    lastProgressAt = now
                    carouselStallAnchorSeconds = position
                    logcat(LogPriority.WARN) {
                        "Carousel playback stalled at ${"%.2f".format(Locale.ROOT, position)}s " +
                            "(attempt $carouselStallRecoveryCount)"
                    }
                    when (carouselStallRecoveryCount) {
                        1 -> {
                            val total = duration.value
                            val seekTarget = if (total > 0f && position + 0.25f < total) {
                                position + 0.25f
                            } else {
                                position
                            }
                            lastPosition = seekTarget
                            carouselStallAnchorSeconds = seekTarget
                            runCatching {
                                MPVLib.command(
                                    arrayOf(
                                        "seek",
                                        activity.toMpvSeekSeconds(seekTarget.coerceAtLeast(0f)).toString(),
                                        "absolute",
                                    ),
                                )
                            }
                        }
                        2 -> {
                            val item = state.items.getOrNull(state.currentIndex)
                            if (item != null && state.sourceId != -1L) {
                                HosterCache.shared().invalidateEpisode(state.sourceId, item.episodeUrl)
                            }
                            currentHosterList = null
                            playCarouselItem(
                                state.currentIndex,
                                resumePositionMs = (position * 1000f).toLong().takeIf { it > 0L },
                            )
                            break
                        }
                        else -> {
                            _carouselState.update { current ->
                                if (current.currentIndex != state.currentIndex) {
                                    current
                                } else {
                                    current.copy(
                                        itemLoading = false,
                                        itemError = activity.stringResource(
                                            AYMR.strings.player_video_stalled,
                                            CAROUSEL_BUFFER_STALL_SECONDS,
                                        ),
                                    )
                                }
                            }
                            break
                        }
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

    /**
     * The activity is visible again. A seek whose PLAYBACK_RESTART was dropped while paused must
     * not leave the chapter skip waiting for an event that will never arrive.
     */
    fun onPlayerResumed(position: Float? = null) {
        chapterSkipPlanner.onSeekFinished(position?.takeIf { it.isFinite() })
    }

    /** mpv is ready to play the video handed to it as [playbackId] from [position]. */
    fun onPlaybackRestart(playbackId: Int, position: Float) {
        if (playbackId != this.playbackId) return
        stallDetector.onPlaybackRestart(position)
        // Use the same effective duration as position updates: HLS streams often report no
        // duration, and without it every resume/seek jump looked like a jump to the last frame.
        earlyEndDetector.onPlaybackRestart(position, effectiveDurationSeconds().takeIf { it > 0f })
        chapterSkipPlanner.onSeekFinished(position)
        commitPendingPlaybackChoice(playbackId)
    }

    /**
     * Only a quality that actually restarted playback is remembered as the last played video. A
     * link that fails before playing stays re-resolvable on the next attempt.
     */
    private fun commitPendingPlaybackChoice(playbackId: Int) {
        if (pendingPlaybackChoicePlaybackId != playbackId || committedPlaybackChoiceId == playbackId) return
        if (failedPlaybackId.get() == playbackId) return
        committedPlaybackChoiceId = playbackId
        val choice = pendingPlaybackChoice
        val sourceId = pendingPlaybackChoiceSourceId
        val episodeUrl = pendingPlaybackChoiceEpisodeUrl
        pendingPlaybackChoice = null
        pendingPlaybackChoicePlaybackId = -1
        // The failover attempt/refresh sets belong to this episode/session: a quality that already
        // started and failed later must not become selectable again on the next PLAYBACK_RESTART.
        if (choice == null) return
        if (incognitoMode || !playerPreferences.rememberLastVideo().get()) return
        lastVideoChoice = choice
        if (sourceId != null && episodeUrl != null) {
            LastPlayedVideoStore.shared(activity).put(sourceId, episodeUrl, choice)
        }
    }

    /** The video just handed to mpv starts playing from [seconds]. */
    fun onVideoStartSet(seconds: Float) {
        // Keep the reported position in sync with the new file before the first time-pos arrives;
        // otherwise a stale position from the previous episode can trigger chapter skips at once.
        _pos.update { seconds }
        playbackStartPosition = seconds
        playbackProgressed = false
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
        val mpvDuration = duration.value.takeIf { it > 0f }
        val metadataDuration = activePlaybackEpisode()?.totalSeconds?.takeIf { it > 0 }
            ?: currentEpisode.value?.total_seconds
            ?: 0L
        val metadataSeconds = episodeDurationSecondsFromMillis(metadataDuration).toFloat()
        val expectedDuration = mpvDuration ?: metadataSeconds
        if (expectedDuration < 1f) return false
        // A spurious eof during a transition stays at the start; only an end after real progress counts.
        if (isLoadingEpisode.value && pos.value < 1f) return false
        if (!earlyEndDetector.endedEarly(expectedDuration, trustedDuration = mpvDuration != null)) return false
        // mpv pauses at the end of a file (keep-open), and the next video it loads would stay paused.
        if (playerPreferences.switchOnFailure().get()) unpause()
        onPlaybackError(playbackId, activity.stringResource(AYMR.strings.player_video_ended_early))
        return true
    }

    /**
     * Called when mpv fails to open or play a video. Only the first error of the current video is
     * handled: it's marked as failed and, if enabled, playback continues with the next video in
     * order after refreshing the failed hoster's links.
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
        if (pendingPlaybackChoicePlaybackId == playbackId) {
            pendingPlaybackChoice = null
            pendingPlaybackChoicePlaybackId = -1
        }
        stopStallWatchdog()
        activity.showToast(message)

        val (hosterIdx, videoIdx) = _selectedHosterVideoIndex.value
        val source = currentSource.value ?: return true
        val selectedState = _hosterState.value.getOrNull(hosterIdx) as? HosterState.Ready
        val failedVideo = selectedState?.videoList?.getOrNull(videoIdx)

        // Nothing is selected when the list was reloaded under a video that was already playing.
        if (failedVideo != null) {
            updateHosterVideoState(hosterIdx, videoIdx, failedVideo, Video.State.ERROR)
        }

        if (!playerPreferences.switchOnFailure().get()) {
            updateIsLoadingEpisode(false)
            return true
        }

        autoSwitchJob?.cancel()
        autoSwitchJob = viewModelScope.launchIO {
            videoSelectionMutex.withLock {
                _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
                val episodeUrl = activePlaybackEpisodeUrl()
                val failedHoster = currentHosterList?.getOrNull(hosterIdx)
                    ?: hosterList.value.getOrNull(hosterIdx)
                val failedHosterName = failedHoster?.hosterName
                    ?: (_hosterState.value.getOrNull(hosterIdx) as? HosterState.Ready)?.name
                if (failedVideo != null && hosterIdx >= 0) {
                    attemptedVideosInFailover += failoverVideoKey(
                        source.id,
                        episodeUrl,
                        failedHosterName,
                        hosterIdx,
                        failedVideo,
                    )
                }
                val rateLimited = HosterLoader.isRateLimited(message)
                if (failedVideo != null && hosterIdx >= 0) {
                    if (rateLimited && failedHosterName != Hoster.NO_HOSTER_LIST) {
                        // A real rate limit applies to the shared host: skip its untried qualities
                        // for this chain, but never mark qualities that already played as failed.
                        val failedState = _hosterState.value.getOrNull(hosterIdx) as? HosterState.Ready
                        if (failedState != null) {
                            _hosterState.updateAt(
                                hosterIdx,
                                HosterLoader.withUntriedFailed(failedState),
                            )
                        }
                    } else {
                        val refreshKey = "${source.id}|$episodeUrl|${failedHosterName ?: hosterIdx}"
                        if (refreshedHostersInFailover.add(refreshKey)) {
                            val refreshed = try {
                                refreshHosterForRetry(
                                    source,
                                    hosterIdx,
                                    failedVideo,
                                    markFailedError = true,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                logcat(LogPriority.ERROR, e) { "Failed to refresh the hoster after an error" }
                                null
                            }
                            if (refreshed == null) {
                                // Allow a later failed quality to retry the extraction once more.
                                refreshedHostersInFailover.remove(refreshKey)
                                if (failedHoster != null &&
                                    failedHosterName != Hoster.NO_HOSTER_LIST &&
                                    episodeUrl.isNotEmpty()
                                ) {
                                    HosterCache.shared().invalidateVideos(source.id, failedHoster, episodeUrl)
                                }
                            }
                        }
                    }
                }
                fun isAttempted(hosterIndex: Int, video: Video): Boolean {
                    val hosterName = (_hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready)?.name
                        ?: currentHosterList?.getOrNull(hosterIndex)?.hosterName
                        ?: hosterList.value.getOrNull(hosterIndex)?.hosterName
                    val key = failoverVideoKey(source.id, episodeUrl, hosterName, hosterIndex, video)
                    return key in attemptedVideosInFailover
                }
                var candidate = HosterLoader.selectNextInOrder(_hosterState.value) { hIdx, video ->
                    isAttempted(hIdx, video)
                }
                var attempts = 0
                while (candidate != null && candidate.first != -1 && attempts++ < 50) {
                    val state = _hosterState.value[candidate.first] as HosterState.Ready
                    val candidateVideo = state.videoList.getOrNull(candidate.second)
                    val targetName = HosterLoader.switchTargetName(state, candidateVideo)
                    if (candidateVideo != null) {
                        attemptedVideosInFailover += failoverVideoKey(
                            source.id,
                            episodeUrl,
                            state.name,
                            candidate.first,
                            candidateVideo,
                        )
                    }
                    activity.showToast(
                        activity.stringResource(AYMR.strings.player_hoster_switching, targetName),
                    )
                    logcat(LogPriority.INFO) {
                        "Switching to $targetName: ${candidateVideo?.videoTitle}"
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
                    candidate = HosterLoader.selectNextInOrder(_hosterState.value) { hIdx, video ->
                        isAttempted(hIdx, video)
                    }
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

    private fun sameVideoTitle(a: Video, b: Video): Boolean =
        a.videoTitle.trim().equals(b.videoTitle.trim(), ignoreCase = true)

    private fun failoverVideoKey(
        sourceId: Long,
        episodeUrl: String,
        hosterName: String?,
        hosterIndex: Int,
        video: Video,
    ): String = listOf(
        sourceId,
        episodeUrl,
        hosterName ?: hosterIndex,
        video.videoTitle.trim().lowercase(),
    ).joinToString("|")

    /** Updates one quality in the latest hoster state, without overwriting concurrent changes. */
    private fun updateHosterVideoState(
        hosterIndex: Int,
        videoIndex: Int,
        expected: Video,
        newState: Video.State,
        newVideo: Video = expected,
    ) {
        _hosterState.update { states ->
            val ready = states.getOrNull(hosterIndex) as? HosterState.Ready ?: return@update states
            val exact = videoIndex.takeIf {
                it in ready.videoList.indices && sameVideoTitle(ready.videoList[it], expected)
            }
            val index = exact ?: ready.videoList.indexOfFirst { sameVideoTitle(it, expected) }
            if (index == -1) return@update states
            states.toMutableList().apply {
                set(hosterIndex, ready.getChangedAt(index, newVideo, newState))
            }
        }
    }

    /**
     * Extracts fresh links for [hosterIndex] after [failedVideo] failed. The failed quality is
     * marked failed for automatic switching and the fresh unresolved list replaces the stale one
     * in memory and in the hoster cache.
     */
    private suspend fun refreshHosterForRetry(
        source: AnimeSource,
        hosterIndex: Int,
        failedVideo: Video,
        markFailedError: Boolean,
    ): HosterState.Ready? {
        if (source !is AnimeHttpSource) return null
        val hoster = currentHosterList?.getOrNull(hosterIndex)
            ?: hosterList.value.getOrNull(hosterIndex)
            ?: return null
        val anime = activePlaybackAnime() ?: return null
        val episode = activePlaybackEpisode() ?: return null
        val previous = _hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready
        val fromEpisodeList = hoster.hosterName == Hoster.NO_HOSTER_LIST
        val freshHoster = if (fromEpisodeList) {
            // Extensions without a hoster list keep every quality inside this single entry, so the
            // episode hoster list itself has to be fetched again.
            HosterCache.shared().invalidateEpisode(source.id, episode.url)
            val hosters = try {
                EpisodeLoader.getHosters(episode, anime, source)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Error refreshing hosters for a retry" }
                emptyList()
            }
            hosters.getOrNull(hosterIndex)?.takeIf { it.hosterName == hoster.hosterName }
                ?: hosters.firstOrNull { it.hosterName == hoster.hosterName }
                ?: return null
        } else {
            hoster
        }
        val loaded = try {
            EpisodeLoader.loadHosterVideos(
                source = source,
                hoster = freshHoster,
                force = true,
                episodeUrl = episode.url,
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Error refreshing hoster videos for a retry" }
            null
        } as? HosterState.Ready ?: return null
        if (loaded.videoList.isEmpty()) return null
        if (fromEpisodeList) {
            currentHosterList = currentHosterList?.toMutableList()?.apply {
                if (hosterIndex in indices) set(hosterIndex, freshHoster) else add(freshHoster)
            } ?: currentHosterList
            if (hosterIndex in hosterList.value.indices) {
                _hosterList.updateAt(hosterIndex, freshHoster)
            }
        }
        val merged = HosterLoader.mergeRefreshedState(
            previous = previous,
            refreshed = loaded,
            failedTitle = failedVideo.videoTitle,
            markFailedError = markFailedError,
        )
        if (!incognitoMode) {
            HosterCache.shared().putVideos(
                sourceId = source.id,
                hoster = freshHoster,
                videoList = loaded.videoList,
                persist = true,
                episodeUrl = episode.url,
            )
        }
        _hosterState.updateAt(hosterIndex, merged)
        return merged
    }

    /** Near the end of the episode, resolve the next one so it opens faster. */
    private fun maybePreloadNextEpisode(position: Float) {
        if (isCarouselMode.value) return
        if (!playerPreferences.preloadNextEpisode().get()) return
        val duration = effectiveDurationSeconds()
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
            // A video that finishes loading while casting would otherwise start playing on the phone too.
            if (it || isCasting.value) {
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
        if (!isCarouselMode.value) {
            activity.windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
        }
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

    // A seek on the phone, even while paused, moves it away from where the cast device stopped.
    private fun forgetCastPosition() {
        currentEpisode.value?.id?.let(CastProgressSync::forgetLastSeen)
    }

    fun seekBy(offset: Int, precise: Boolean = false) {
        forgetCastPosition()
        chapterSkipPlanner.onUserSeek()
        earlyEndDetector.onSeekRequested(target = null, duration = null)
        val currentEpisodePosition = activity.currentEpisodePositionSeconds()
        if (currentEpisodePosition != null) {
            val target = (currentEpisodePosition + offset).roundToInt().coerceAtLeast(0)
            if (activity.restartTranscodeIfNeeded(target)) return
        }
        MPVLib.command(arrayOf("seek", offset.toString(), if (precise) "relative+exact" else "relative"))
    }

    fun seekTo(position: Int, precise: Boolean = true) {
        forgetCastPosition()
        chapterSkipPlanner.onUserSeek()
        seekToInternal(position, precise)
    }

    /** Seeks to an exact position, for what has to match another device. */
    fun seekToMillis(positionMillis: Long) {
        forgetCastPosition()
        chapterSkipPlanner.onUserSeek()
        val seconds = (positionMillis.coerceAtLeast(0L)) / 1000.0
        val total = activity.currentEpisodeDurationSeconds()?.toInt()?.takeIf { it > 0 }
            ?: effectiveDurationSeconds().toInt().takeIf { it > 0 }
            ?: 0
        val targetSeconds = if (total > 0) seconds.coerceAtMost(total.toDouble()) else seconds
        val targetInt = targetSeconds.roundToInt()
        earlyEndDetector.onSeekRequested(targetSeconds.toFloat(), total.takeIf { it > 0 }?.toFloat())
        chapterSkipPlanner.onSeekStarted()
        if (activity.restartTranscodeIfNeeded(targetInt)) return
        val mpvSeconds = (targetSeconds - activity.transcodeOffsetSeconds).coerceAtLeast(0.0)
        MPVLib.command(arrayOf("seek", mpvSeconds.toString(), "absolute+exact"))
    }

    private fun seekToInternal(position: Int, precise: Boolean) {
        val total = activity.currentEpisodeDurationSeconds()?.toInt()?.takeIf { it > 0 }
            ?: effectiveDurationSeconds().toInt().takeIf { it > 0 }
            ?: 0
        if (position < 0) return
        val target = if (total > 0) position.coerceAtMost(total) else position
        earlyEndDetector.onSeekRequested(target.toFloat(), total.takeIf { it > 0 }?.toFloat())
        chapterSkipPlanner.onSeekStarted()
        if (activity.restartTranscodeIfNeeded(target)) return
        val mpvTarget = activity.toMpvSeekSeconds(target.toFloat()).roundToInt()
        MPVLib.command(arrayOf("seek", mpvTarget.toString(), if (precise) "absolute+exact" else "absolute+keyframes"))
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
                val dm = activity.resources.displayMetrics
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
        activity.windowInsetsController.show(WindowInsetsCompat.Type.ime())
    }

    private fun forceHideSoftwareKeyboard() {
        activity.windowInsetsController.hide(WindowInsetsCompat.Type.ime())
    }

    private val doubleTapToSeekDuration = gesturePreferences.skipLengthPreference().get()
    private val preciseSeek = gesturePreferences.playerSmoothSeek().get()
    private val showSeekBar = gesturePreferences.showSeekBar().get()

    private fun seekToWithText(
        seekValue: Int,
        text: String?,
        precise: Boolean = preciseSeek,
        userSeek: Boolean = true,
    ) {
        if (userSeek) chapterSkipPlanner.onUserSeek()
        _isSeekingForwards.value = seekValue > 0
        _doubleTapSeekAmount.value = seekValue - pos.value.toInt()
        _seekText.update { _ -> text }
        seekToInternal(seekValue, precise)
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
        cancelAutoSwitch()
        resetFallbackSession()
        currentAnime.value?.let { anime ->
            runCatching { sourceManager.getOrStub(anime.source) }.getOrNull()?.let { primarySource ->
                _currentSource.update { _ -> primarySource }
            }
        }
        chapterSkippingReady = false
        _pausedState.update { _ -> false }
        _currentVideo.update { _ -> null }
        pendingPlaybackChoice = null
        pendingPlaybackChoicePlaybackId = -1
        refreshedHostersInFailover.clear()
        attemptedVideosInFailover.clear()
        playbackProgressed = false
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

        val queueIndex = playbackQueue.indexOfFirst { it.second == currentEpisode.value?.id }
        val target = if (queueIndex >= 0) playbackQueue.getOrNull(queueIndex + if (previous) -1 else 1) else null
        if (target != null && target.first != currentAnime.value?.id) {
            eventChannel.trySend(Event.ChangeQueueTitle(target.first, target.second))
        } else {
            activity.changeEpisode(
                episodeId = target?.second ?: getAdjacentEpisodeId(previous = previous),
                autoPlay = autoPlay,
            )
        }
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
        carouselFeedJob?.cancel()
        carouselLoadMoreJob?.cancel()
        carouselSearchJob?.cancel()
        carouselSearchOpenJob?.cancel()
        carouselPlayJob?.cancel()
        carouselPrefetchJob?.cancel()
        carouselProfileJob?.cancel()
        VideoCacheProxy.stopPreviewPrefetching()
        runCatching { VideoCacheProxy.resetEvictionGroup(activity) }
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

    /**
     * Shows the cast device's position and, while it plays this same episode, saves its progress
     * like local playback does. A queue may have moved the device on to another episode.
     */
    fun updateCastProgress(position: Float, castDuration: Float, castEpisodeId: Long?) {
        _pos.update { position }
        if (castEpisodeId == null || castEpisodeId != currentEpisode.value?.id) return
        // The phone may not have loaded the video yet, so its duration can be 0 and would skip the
        // save; the device's own duration is used first. Nothing is saved only when neither is known.
        onSecondReached(position.toInt(), castDuration.toInt().takeIf { it > 0 } ?: duration.value.toInt())
    }

    fun resumeFromCast() {
        val lastPosition = _pos.value
        if (lastPosition > 0) {
            seekTo(lastPosition.toInt())
        }
    }

    // ====== OLD ======

    private val eventChannel = Channel<Event>(Channel.UNLIMITED)
    val eventFlow = eventChannel.receiveAsFlow()

    internal val incognitoMode: Boolean by lazy { getIncognitoState.await(currentAnime.value?.source) }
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

    private var playbackQueue = emptyList<Pair<Long, Long>>()

    private fun filterEpisodeList(episodes: List<Episode>): List<Episode> {
        if (playbackQueue.isNotEmpty()) {
            val byId = episodes.associateBy { it.id }
            return playbackQueue.mapNotNull { (_, id) -> byId[id] }
        }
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
                    it.url,
                    anime.title,
                    anime.source,
                ) ||
                anime.downloadedFilterRaw == Anime.EPISODE_SHOW_NOT_DOWNLOADED &&
                downloadManager.isEpisodeDownloaded(
                    it.name,
                    it.scanlator,
                    it.url,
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

    fun updateEpisodeNavigation() {
        val queueIndex = playbackQueue.indexOfFirst { it.second == currentEpisode.value?.id }
        val (index, lastIndex) = if (queueIndex >= 0) {
            queueIndex to playbackQueue.lastIndex
        } else {
            getCurrentEpisodeIndex() to currentPlaylist.value.lastIndex
        }
        updateHasPreviousEpisode(index > 0)
        updateHasNextEpisode(index < lastIndex)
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
        if (isCarouselMode.value || isNetworkStreamSession) return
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
    private var isNetworkStreamSession: Boolean = false
    internal val isNetworkStream: Boolean get() = isNetworkStreamSession

    // Hoster + quality played last time for this episode, preferred when the player opens fresh.
    private var rememberedVideo: LastPlayedVideo? = null

    // The last hoster/quality that actually started playing, inherited by the next episode.
    private var lastVideoChoice: LastPlayedVideo? = null
    private var pendingPlaybackChoice: LastPlayedVideo? = null
    private var pendingPlaybackChoiceSourceId: Long? = null
    private var pendingPlaybackChoiceEpisodeUrl: String? = null
    private var pendingPlaybackChoicePlaybackId = -1
    private var committedPlaybackChoiceId = -1
    private val refreshedHostersInFailover = ConcurrentHashMap.newKeySet<String>()
    private val attemptedVideosInFailover = ConcurrentHashMap.newKeySet<String>()

    // Opt-in fallback: when the current source can't provide a PLAYABLE video, try the same episode from
    // other installed sources, one at a time, advancing to the next if the chosen one won't actually
    // play (see [onFallbackPlaybackFailed]). The queue is the remaining candidates for this episode.
    private val episodeSourceFallback = EpisodeSourceFallback()
    private val fallbackMutex = Mutex()
    private val fallbackLock = Any()
    private val fallbackSessionToken = AtomicInteger(0)

    @Volatile
    private var fallbackQueue: ArrayDeque<AnimeCatalogueSource>? = null

    @Volatile
    private var fallbackAnime: Anime? = null

    @Volatile
    private var fallbackEpisode: tachiyomi.domain.items.episode.model.Episode? = null

    @Volatile
    private var fallbackResultAnime: Anime? = null

    @Volatile
    private var fallbackResultEpisode: tachiyomi.domain.items.episode.model.Episode? = null

    @Volatile
    private var playingFallback = false

    @Volatile
    private var advancingFallback = false

    /** True while playback is coming from a fallback source (so the player can retry on failure). */
    fun isPlayingFallback(): Boolean = playingFallback

    private fun activePlaybackAnime(): Anime? =
        if (playingFallback) fallbackResultAnime ?: currentAnime.value else currentAnime.value

    private fun activePlaybackEpisode(): tachiyomi.domain.items.episode.model.Episode? =
        if (playingFallback) {
            fallbackResultEpisode ?: currentEpisode.value?.toDomainEpisode()
        } else {
            currentEpisode.value?.toDomainEpisode()
        }

    private fun activePlaybackEpisodeUrl(): String = activePlaybackEpisode()?.url.orEmpty()

    /**
     * Clears the fallback session of the current episode. Bumping the token also invalidates any
     * fallback search still in flight, so it cannot swap the source/results of the new episode.
     */
    private fun resetFallbackSession() {
        synchronized(fallbackLock) {
            fallbackSessionToken.incrementAndGet()
            fallbackQueue = null
            fallbackAnime = null
            fallbackEpisode = null
            fallbackResultAnime = null
            fallbackResultEpisode = null
            playingFallback = false
            advancingFallback = false
        }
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
        val sessionToken = synchronized(fallbackLock) { fallbackSessionToken.get() }
        val needsQueue = synchronized(fallbackLock) {
            sessionToken == fallbackSessionToken.get() && fallbackQueue == null
        }
        if (needsQueue) {
            val candidates = episodeSourceFallback.orderedCandidates(anime)
            val queued = synchronized(fallbackLock) {
                if (sessionToken != fallbackSessionToken.get()) return@synchronized false
                if (fallbackQueue == null) {
                    fallbackAnime = anime
                    fallbackEpisode = episode
                    fallbackQueue = ArrayDeque(candidates)
                }
                true
            }
            if (!queued) return false
        }
        return loadNextFallbackFromQueue(sessionToken)
    }

    /**
     * Pops candidate sources until one yields playable hosters (state is swapped to it), else false.
     * Guarded by [fallbackMutex] so a load-time failure and a playback-time failure can't consume the
     * queue at the same time. A session reset while a search is suspended makes this abort without
     * touching the new episode's state.
     */
    private suspend fun loadNextFallbackFromQueue(expectedToken: Int): Boolean = fallbackMutex.withLock {
        val (queue, anime, episode) = synchronized(fallbackLock) {
            if (expectedToken != fallbackSessionToken.get()) return@withLock false
            val q = fallbackQueue ?: return@withLock false
            val a = fallbackAnime ?: return@withLock false
            val e = fallbackEpisode ?: return@withLock false
            Triple(q, a, e)
        }
        if (queue.isNotEmpty()) {
            val active = synchronized(fallbackLock) { expectedToken == fallbackSessionToken.get() }
            if (!active) return@withLock false
            updateIsLoadingEpisode(true)
            activity.showToast(activity.stringResource(AYMR.strings.player_source_fallback_searching))
        }
        while (true) {
            val source = synchronized(fallbackLock) {
                if (expectedToken != fallbackSessionToken.get()) return@withLock false
                queue.removeFirstOrNull()
            } ?: break
            val result = episodeSourceFallback.tryOne(source, anime, episode) ?: continue
            val applied = synchronized(fallbackLock) {
                if (expectedToken != fallbackSessionToken.get()) return@synchronized false
                currentHosterList = result.hosters
                fallbackResultAnime = result.anime
                fallbackResultEpisode = result.episode
                _currentSource.update { _ -> result.source }
                playingFallback = true
                true
            }
            if (!applied) return@withLock false
            activity.showToast(
                activity.stringResource(AYMR.strings.player_source_fallback_toast, result.source.name),
            )
            return@withLock true
        }
        synchronized(fallbackLock) {
            if (expectedToken == fallbackSessionToken.get()) playingFallback = false
        }
        return@withLock false
    }

    /**
     * Called when a fallback source's video failed to actually play (e.g. it loaded but decoded to
     * nothing). Advances to the next candidate source and reloads, or surfaces the error if exhausted.
     */
    fun onFallbackPlaybackFailed() {
        val sessionToken = synchronized(fallbackLock) {
            if (advancingFallback || fallbackQueue == null) return
            advancingFallback = true
            // Keep the fallback identity until the next candidate replaces it (or the queue is
            // exhausted), so activePlayback* never mixes the fallback episode with the primary one.
            fallbackSessionToken.get()
        }
        logcat { "F1 fallback: current source failed to play, advancing to next candidate" }
        viewModelScope.launchIO {
            try {
                if (loadNextFallbackFromQueue(sessionToken)) {
                    synchronized(fallbackLock) {
                        if (sessionToken == fallbackSessionToken.get()) {
                            currentSource.value?.let { source ->
                                loadHosters(source, currentHosterList.orEmpty(), -1, 0)
                            }
                        }
                    }
                } else {
                    val active = synchronized(fallbackLock) { sessionToken == fallbackSessionToken.get() }
                    if (active) {
                        logcat { "F1 fallback: no more candidate sources to try" }
                        updateIsLoadingEpisode(false)
                        activity.showToast(activity.stringResource(AYMR.strings.no_available_videos))
                    }
                }
            } finally {
                synchronized(fallbackLock) {
                    if (fallbackSessionToken.get() == sessionToken) advancingFallback = false
                }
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
        queue: List<Pair<Long, Long>> = emptyList(),
    ): Pair<InitResult, Result<Boolean>> {
        val defaultResult = InitResult(currentHosterList, qualityIndex, null)
        isNetworkStreamSession = false
        if (!needsInit(animeId, initialEpisodeId) && playbackQueue == queue) {
            return Pair(defaultResult, Result.success(true))
        }
        playbackQueue = queue
        if (playbackQueue.isNotEmpty()) qualityIndex = Pair(-1, -1)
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

                updateEpisodeNavigation()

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

    suspend fun prepareNetworkStream(request: NetworkStreamRequest) {
        cancelHosterVideoLinksJob()
        cancelAutoSwitch()
        isNetworkStreamSession = true
        playbackQueue = emptyList()
        isLoading.update { false }
        updateIsLoadingHosters(false)

        val fallbackTitle = request.title.ifBlank { request.url }
        val anime = Anime.create().copy(
            id = NETWORK_STREAM_ANIME_ID,
            source = NetworkStreamSource.id,
            title = fallbackTitle,
        )
        val episode = EpisodeImpl().apply {
            id = NETWORK_STREAM_EPISODE_ID
            anime_id = NETWORK_STREAM_ANIME_ID
            url = request.url
            name = fallbackTitle
            episode_number = 1f
            date_upload = System.currentTimeMillis()
        }

        val video = request.toVideo()
        val hoster = Hoster(
            hosterUrl = request.url,
            hosterName = Hoster.NO_HOSTER_LIST,
            videoList = listOf(video),
        )

        currentHosterList = listOf(hoster)
        qualityIndex = Pair(0, 0)
        episodeId = -1L
        episodePosition = 0L

        animeTitle.update { fallbackTitle }
        mediaTitle.update { fallbackTitle }
        _currentAnime.update { anime }
        _currentEpisode.update { episode }
        _currentPlaylist.update { listOf(episode) }
        _currentSource.update { NetworkStreamSource }
        _isEpisodeOnline.update { true }
        updateHasNextEpisode(false)
        updateHasPreviousEpisode(false)

        _hosterList.update { listOf(hoster) }
        _hosterExpandedList.update { listOf(true) }
        _hosterState.update {
            listOf(
                HosterState.Ready(
                    name = hoster.hosterName,
                    videoList = listOf(video),
                    videoState = listOf(Video.State.READY),
                ),
            )
        }
        _selectedHosterVideoIndex.update { Pair(0, 0) }
        _currentVideo.update { video }

        // The loading flag makes setVideo start from the new episode's position instead of the previous video's.
        updateIsLoadingEpisode(true)
        activity.setVideo(video)
    }

    private fun updateEpisode(episode: Episode) {
        mediaTitle.update { _ -> episode.name }
        _isEpisodeOnline.update { _ -> isEpisodeOnline() == true }
        MPVLib.setPropertyDouble("user-data/current-anime/episode-number", episode.episode_number.toDouble())
    }

    private fun initEpisodeList(anime: Anime): List<Episode> {
        val episodes = runBlocking { getEpisodesByAnimeId.await(anime.id) }
        if (playbackQueue.isNotEmpty()) return episodes.map { it.toDbEpisode() }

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

    /** Stops the automatic failover that may still be trying other videos after an error. */
    private fun cancelAutoSwitch() {
        autoSwitchJob?.cancel()
        autoSwitchJob = null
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
        val anime = activePlaybackAnime() ?: return
        val episode = activePlaybackEpisode() ?: return

        cancelAutoSwitch()
        if (forceVideos) {
            // Sources without a hoster list keep their videos inside the hoster entry, so drop
            // the whole episode to get fresh links for the retry.
            HosterCache.shared().invalidateEpisode(source.id, episode.url)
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
        // The episode may have recovered its primary source after a previous fallback session.
        _currentSource.update { _ -> source }
        refreshedHostersInFailover.clear()
        attemptedVideosInFailover.clear()
        getHosterVideoLinksJob?.cancel()
        updateIsLoadingHosters(true)
        getHosterVideoLinksJob = viewModelScope.launchIO {
            try {
                runHosterVideoLinks(source, hosterList, hosterIndex, videoIndex)
                updateIsLoadingHosters(false)
                if (isCarouselMode.value) {
                    _carouselState.update { state ->
                        if (state.itemLoading) state.copy(itemLoading = false, itemError = null) else state
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                updateIsLoadingHosters(false)
                if (isCarouselMode.value) {
                    logcat(LogPriority.ERROR, e) { "Carousel hosters failed" }
                    _carouselState.update {
                        it.copy(itemLoading = false, itemError = e.message ?: "Error")
                    }
                } else {
                    throw e
                }
            }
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
        refreshedHostersInFailover.clear()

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
                            episodeUrl = activePlaybackEpisodeUrl(),
                        )

                        _hosterState.updateAt(hosterIdx, hosterState)

                        if (hosterState is HosterState.Ready) {
                            val saved = rememberedVideo
                            if (saved != null &&
                                hosterIndex == -1 &&
                                saved.hosterName.equals(hoster.hosterName, ignoreCase = true)
                            ) {
                                val savedIdx = hosterState.videoList.indexOfFirst {
                                    it.videoTitle.trim().equals(saved.videoTitle.trim(), ignoreCase = true)
                                }
                                if (savedIdx != -1 && hasFoundPreferredVideo.compareAndSet(false, true)) {
                                    val success = loadVideoSelection(
                                        source,
                                        hosterState.videoList[savedIdx],
                                        hosterIdx,
                                        savedIdx,
                                    )
                                    if (success) {
                                        rememberedVideo = null
                                    } else {
                                        hasFoundPreferredVideo.set(false)
                                    }
                                }
                            }

                            if (hosterIdx == hosterIndex) {
                                hosterState.videoList.getOrNull(videoIndex)?.let {
                                    hasFoundPreferredVideo.set(true)
                                    val success = loadVideoSelection(source, it, hosterIndex, videoIndex)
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
                                        if (!loadVideoSelection(source, video, hIdx, vIdx)) {
                                            hasFoundPreferredVideo.set(false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }.awaitAll()

                if (hasFoundPreferredVideo.compareAndSet(false, true)) {
                    var loaded = false
                    var attempts = 0
                    while (!loaded && attempts++ < MAX_VIDEO_SELECTION_ATTEMPTS) {
                        val (hosterIdx, videoIdx) = HosterLoader.selectBestVideo(hosterState.value)
                        if (hosterIdx == -1) break
                        val video = (hosterState.value[hosterIdx] as HosterState.Ready).videoList[videoIdx]
                        loaded = loadVideoSelection(source, video, hosterIdx, videoIdx)
                        // A failed selection is marked ERROR by loadVideo; keep trying the rest of
                        // the candidates instead of discarding the false result.
                    }
                    if (!loaded) {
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
                        updateIsLoadingEpisode(false)
                        throw ExceptionWithStringResource("No available videos", AYMR.strings.no_available_videos)
                    }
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
        val episodeUrl = activePlaybackEpisodeUrl()
        if (episodeUrl.isBlank()) return null
        val (hosterIndex, videoIndex) = _selectedHosterVideoIndex.value.let { selected ->
            if (selected.first >= 0) selected else qualityIndex
        }
        val state = _hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready
        val hosterName = state?.name
            ?: currentHosterList?.getOrNull(hosterIndex)?.hosterName
            ?: hosterList.value.getOrNull(hosterIndex)?.hosterName
        val hosterKey = hosterName?.takeIf { it.isNotBlank() } ?: "hoster-$hosterIndex"
        val qualityKey = video.videoTitle.trim().takeIf { it.isNotEmpty() }
            ?: state?.videoList?.getOrNull(videoIndex)?.videoTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: "video-$videoIndex"
        return listOf(source.id, episodeUrl, hosterKey, qualityKey).joinToString("|")
    }

    /** Replaces the current video after its localhost URLs were rewritten to the extension's server. */
    fun updateVideo(video: Video) {
        _currentVideo.update { _ -> video }
        if (isCarouselMode.value) {
            _carouselState.update { state ->
                if (state.currentQualityTitle == video.videoTitle) {
                    state
                } else {
                    state.copy(currentQualityTitle = video.videoTitle)
                }
            }
        }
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

    private suspend fun loadVideoSelection(
        source: AnimeSource?,
        video: Video,
        hosterIndex: Int,
        videoIndex: Int,
    ): Boolean = videoSelectionMutex.withLock {
        loadVideo(source, video, hosterIndex, videoIndex)
    }

    private suspend fun loadVideo(source: AnimeSource?, video: Video, hosterIndex: Int, videoIndex: Int): Boolean {
        val selectedHosterState = (_hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready) ?: return false
        if (videoIndex !in selectedHosterState.videoList.indices) return false
        val previousVideoState = selectedHosterState.videoState.getOrNull(videoIndex) ?: return false
        updateIsLoadingEpisode(true)

        val oldSelectedIndex = _selectedHosterVideoIndex.value
        _selectedHosterVideoIndex.update { _ -> Pair(hosterIndex, videoIndex) }
        updateHosterVideoState(hosterIndex, videoIndex, video, Video.State.LOAD_VIDEO)

        // Pause until everything has loaded
        updatePausedState()
        pause()

        val resolvedVideo = try {
            if (previousVideoState != Video.State.READY) {
                HosterLoader.getResolvedVideo(source, video)
            } else {
                video
            }
        } catch (e: CancellationException) {
            restoreCancelledVideoSelection(
                hosterIndex,
                videoIndex,
                video,
                previousVideoState,
                oldSelectedIndex,
            )
            throw e
        }

        if (resolvedVideo == null || resolvedVideo.videoUrl.isEmpty()) {
            updateHosterVideoState(hosterIndex, videoIndex, video, Video.State.ERROR)
            if (currentVideo.value == null) {
                val (newHosterIdx, newVideoIdx) = HosterLoader.selectBestVideo(hosterState.value)
                if (newHosterIdx == -1) {
                    // Leave the fallback decision to runHosterVideoLinks after every hoster settles
                    // instead of throwing inside its async block (which skipped the fallback).
                    _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
                    return false
                }

                val newState = _hosterState.value[newHosterIdx] as HosterState.Ready
                val newVideo = newState.videoList[newVideoIdx]

                return loadVideo(source, newVideo, newHosterIdx, newVideoIdx)
            } else {
                _selectedHosterVideoIndex.update { _ -> oldSelectedIndex }
                return false
            }
        }

        updateHosterVideoState(
            hosterIndex,
            videoIndex,
            video,
            Video.State.READY,
            newVideo = resolvedVideo,
        )

        val sourceId = currentSource.value?.id
        val episodeUrl = activePlaybackEpisodeUrl().takeIf { it.isNotEmpty() }

        _currentVideo.update { _ -> resolvedVideo }
        if (isCarouselMode.value) {
            _carouselState.update { state ->
                if (state.currentQualityTitle == resolvedVideo.videoTitle) {
                    state
                } else {
                    state.copy(currentQualityTitle = resolvedVideo.videoTitle)
                }
            }
        }
        // Any successful load supersedes the remembered choice of a previous session.
        rememberedVideo = null

        qualityIndex = Pair(hosterIndex, videoIndex)

        val hosterName = (_hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready)?.name
        pendingPlaybackChoice = if (
            hosterName != null &&
            !incognitoMode &&
            playerPreferences.rememberLastVideo().get()
        ) {
            LastPlayedVideo(hosterName, resolvedVideo.videoTitle)
        } else {
            null
        }
        pendingPlaybackChoiceSourceId = sourceId
        pendingPlaybackChoiceEpisodeUrl = episodeUrl
        pendingPlaybackChoicePlaybackId = -1

        viewModelScope.launchIO {
            loadThumbnails(resolvedVideo, source)
        }

        if (isCarouselMode.value) {
            wireCarouselEviction(resolvedVideo)
        }
        val pendingResume = if (isCarouselMode.value) {
            carouselPendingResumeMs?.also { carouselPendingResumeMs = null }
        } else {
            null
        }
        activity.setVideo(resolvedVideo, pendingResume)
        if (isCarouselMode.value) {
            scheduleCarouselPrefetchAndCleanup()
        }
        return true
    }

    /** Undoes the loading marker when a selection is cancelled before reaching mpv. */
    private fun restoreCancelledVideoSelection(
        hosterIndex: Int,
        videoIndex: Int,
        video: Video,
        previousVideoState: Video.State,
        oldSelectedIndex: Pair<Int, Int>,
    ) {
        _hosterState.update { states ->
            val current = states.getOrNull(hosterIndex) as? HosterState.Ready ?: return@update states
            val exact = videoIndex.takeIf {
                it in current.videoList.indices && sameVideoTitle(current.videoList[it], video)
            }
            val index = exact ?: current.videoList.indexOfFirst { sameVideoTitle(it, video) }
            if (index == -1 || current.videoState.getOrNull(index) != Video.State.LOAD_VIDEO) {
                return@update states
            }
            states.toMutableList().apply {
                set(
                    hosterIndex,
                    current.getChangedAt(index, current.videoList[index], previousVideoState),
                )
            }
        }
        _selectedHosterVideoIndex.update { selected ->
            if (selected == Pair(hosterIndex, videoIndex)) oldSelectedIndex else selected
        }
    }

    fun onVideoClicked(hosterIndex: Int, videoIndex: Int) {
        val hosterState = _hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready ?: return
        hosterState.videoList.getOrNull(videoIndex) ?: return
        hosterState.videoState.getOrNull(videoIndex) ?: return

        // A manual choice takes over from an automatic failover still trying other videos and
        // starts a fresh failover chain.
        cancelAutoSwitch()
        attemptedVideosInFailover.clear()
        refreshedHostersInFailover.clear()

        viewModelScope.launchIO {
            videoSelectionMutex.withLock {
                val currentState = _hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready
                    ?: return@withLock
                val video = currentState.videoList.getOrNull(videoIndex) ?: return@withLock
                val videoState = currentState.videoState.getOrNull(videoIndex) ?: return@withLock
                val success = try {
                    if (videoState == Video.State.ERROR) {
                        retryFailedVideo(hosterIndex, videoIndex, video)
                    } else {
                        loadVideo(currentSource.value, video, hosterIndex, videoIndex)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to load selected video" }
                    false
                }
                if (success) {
                    if (sheetShown.value == Sheets.QualityTracks) {
                        dismissSheet()
                    }
                } else {
                    updateIsLoadingEpisode(false)
                    activity.showToast(activity.stringResource(AYMR.strings.player_hoster_failed))
                }
            }
        }
    }

    /**
     * Retries a video the user picked after it failed. That hoster's links are refreshed and the
     * clicked quality is played with the fresh list.
     */
    private suspend fun retryFailedVideo(hosterIndex: Int, videoIndex: Int, failedVideo: Video): Boolean {
        val source = currentSource.value
        val previousState = _hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready
        if (previousState == null || videoIndex !in previousState.videoList.indices) return false

        if (source is AnimeHttpSource) {
            updateIsLoadingEpisode(true)
            updatePausedState()
            pause()
            updateHosterVideoState(hosterIndex, videoIndex, failedVideo, Video.State.LOAD_VIDEO)

            val refreshed = try {
                refreshHosterForRetry(
                    source,
                    hosterIndex,
                    failedVideo,
                    markFailedError = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to refresh hoster for a retry" }
                null
            }
            if (refreshed != null) {
                val matched = refreshed.videoList.indexOfFirst { sameVideoTitle(it, failedVideo) }
                val newIndex = if (matched != -1) {
                    matched
                } else {
                    videoIndex.coerceIn(refreshed.videoList.indices)
                }
                return loadVideo(source, refreshed.videoList[newIndex], hosterIndex, newIndex)
            }

            updateHosterVideoState(hosterIndex, videoIndex, failedVideo, Video.State.ERROR)
            return false
        }

        val latest = _hosterState.value.getOrNull(hosterIndex) as? HosterState.Ready ?: return false
        if (videoIndex !in latest.videoList.indices) return false
        val resetState = latest.copy(
            videoState = latest.videoState.toMutableList().also { it[videoIndex] = Video.State.QUEUE },
        )
        _hosterState.updateAt(hosterIndex, resetState)
        return loadVideo(source, resetState.videoList[videoIndex], hosterIndex, videoIndex)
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
                        episodeUrl = activePlaybackEpisodeUrl(),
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
        isNetworkStreamSession = false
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
        // A known episode uses the video remembered for it (so switching back reuses its cached
        // quality); a new episode inherits the one that was playing when it offers the same names.
        rememberedVideo = if (!incognitoMode && playerPreferences.rememberLastVideo().get()) {
            LastPlayedVideoStore.shared(activity).get(source.id, chosenEpisode.url) ?: lastVideoChoice
        } else {
            null
        }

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
        if (isNetworkStreamSession || episodeId == -1L) return
        if (duration == 0) return

        val seconds = position * 1000L
        val totalSeconds = duration * 1000L
        // Save last second seen and mark as seen if needed
        currentEp.last_second_seen = seconds
        currentEp.total_seconds = totalSeconds

        episodePosition = seconds

        if (isCarouselMode.value) {
            // The current chapter loops in carousel mode: keep its position but don't mark it
            // seen, count watches, auto-download or clear the cache on every loop.
            return
        }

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
        if (isCarouselMode.value) {
            markCurrentCarouselItemWatched()
            return
        }
        currentEpisode.value?.let { saveWatchingProgress(it) }
    }

    /**
     * Called when episode is changed in player or when activity is paused.
     */
    private fun saveWatchingProgress(episode: Episode) {
        if (isCarouselMode.value) {
            markCurrentCarouselItemWatched()
            return
        }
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
        if (isNetworkStreamSession) return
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
        if (isNetworkStreamSession) return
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
        if (isNetworkStreamSession) return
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
        if (isNetworkStreamSession) return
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
    suspend fun aniSkipResponse(playerDuration: Int?): AniSkipResult? {
        val anime = currentAnime.value ?: return null
        val episode = currentEpisode.value ?: return null
        // Some qualities never report a duration: AniSkip accepts 0 and returns every uploaded
        // length, from which the closest/most common one is selected.
        val duration = playerDuration?.takeIf { it > 0 } ?: 0
        val episodeNumber = resolveEpisodeNumber(episode)?.takeIf { it > 0 } ?: return null

        return withContext(Dispatchers.IO) {
            val tracks = getTracks.await(anime.id)
            val trackerManager = Injekt.get<TrackerManager>()
            var result: AniSkipResult? = null
            for (track in tracks) {
                val malId = when (val tracker = trackerManager.get(track.trackerId)) {
                    is MyAnimeList -> track.remoteId
                    is Anilist -> AniSkipApi().getMalIdFromAL(track.remoteId)
                    else -> null
                }
                if (malId == null || malId <= 0) continue
                result = AniSkipApi().getResultWithLength(malId.toInt(), episodeNumber, duration.toLong())
                if (result != null) break
            }
            if (result == null) {
                // No tracker (or the tracked entry has no MAL id): resolve by title so AniSkip still
                // works for people who don't use MAL/AniList.
                val malId = AniSkipApi().findMalId(anime.title)
                if (malId > 0) {
                    result = AniSkipApi().getResultWithLength(malId.toInt(), episodeNumber, duration.toLong())
                }
                if (tracks.isEmpty()) {
                    logcat { "AniSkip: no tracks for anime ${anime.id}; title lookup malId=$malId" }
                }
            }
            result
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
        _skipIntroText.update { null }
    }

    private val chapterSkipPlanner = ChapterSkipPlanner()

    private fun plannerChapters() = chapters.value.map {
        ChapterSkipPlanner.Chapter(start = it.start, type = it.chapterType, name = it.name)
    }

    /** Called once the new file's chapter layers are installed, before track loading finishes. */
    fun onChaptersReady() {
        chapterSkippingReady = true
        setChapter(pos.value)
    }

    /** mpv's duration when available; otherwise the AniSkip/episode length is enough to skip. */
    fun effectiveDurationSeconds(): Float =
        duration.value.takeIf { it > 0f }
            ?: chapterDurationSeconds?.takeIf { it > 0 }?.toFloat()
            ?: episodeDurationSecondsFromMillis(currentEpisode.value?.total_seconds ?: 0L)
                .takeIf { it > 0 }?.toFloat()
            ?: 0f

    /**
     * End of the current video: the duration mpv reported wins when available (some HLS streams
     * report one), otherwise the best known estimate is used.
     */
    private fun playbackEndSeconds(): Int {
        duration.value.takeIf { it > 0f }?.let { return it.toInt() }
        return listOf(
            chapterDurationSeconds?.toFloat() ?: 0f,
            episodeDurationSecondsFromMillis(currentEpisode.value?.total_seconds ?: 0L).toFloat(),
        ).maxOrNull()?.toInt()?.coerceAtLeast(0) ?: 0
    }

    fun setChapter(position: Float) {
        getCurrentChapter(position)?.let { (_, chapter) ->
            if (currentChapter.value != chapter) {
                _currentChapter.update { _ -> chapter }
            }
        }

        // The carousel loops the current item; skip-ending/next-episode plans don't apply there.
        if (isCarouselMode.value) return

        // Chapters and positions can still belong to the previous video while one is loading
        if (!chapterSkippingReady) return

        val action = chapterSkipPlanner.onPosition(
            episodeKey = currentEpisode.value?.id,
            position = position,
            duration = effectiveDurationSeconds(),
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
        if (isCarouselMode.value || !chapterSkippingReady) return
        applyChapterSkipAction(
            chapterSkipPlanner.onButtonPressed(
                position = pos.value,
                duration = effectiveDurationSeconds(),
                chapters = plannerChapters(),
            ),
        )
    }

    private fun applyChapterSkipAction(action: ChapterSkipPlanner.Action) {
        if (action !is ChapterSkipPlanner.Action.None &&
            action !is ChapterSkipPlanner.Action.ShowSkipButton
        ) {
            logcat(LogPriority.INFO) {
                "Chapter skip $action at pos=${pos.value} duration=${effectiveDurationSeconds()}"
            }
        }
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
                    // Seek to whole seconds, so round up to land past the chapter's end. Chapter
                    // skipping always seeks precisely: a keyframe-only seek can land before the
                    // end and leave playback inside the opening/ending instead of skipping it.
                    seekValue = ceil(action.position).toInt(),
                    text = activity.stringResource(AYMR.strings.player_aniskip_skip, action.chapter.name),
                    precise = true,
                    userSeek = false,
                )
            }

            is ChapterSkipPlanner.Action.EndOfEpisode -> {
                if (playerPreferences.autoplayEnabled().get() && hasNextEpisode.value) {
                    playNextEpisodeAfterEnding()
                } else {
                    // The ending runs to the end of the video: hide its button before seeking so
                    // it does not stay over the final frame.
                    _skipIntroText.update { _ -> null }
                    // Let the video end; mpv keeps the last frame (keep-open)
                    seekToWithText(
                        seekValue = playbackEndSeconds(),
                        text = activity.stringResource(AYMR.strings.player_aniskip_skip, action.chapter.name),
                        precise = true,
                        userSeek = false,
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
        val totalSeconds = playbackEndSeconds()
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

    // ====== Carousel player ======

    private fun observeCarouselLiveState() {
        viewModelScope.launch {
            val playbackFlow = combine(paused, isLoading, playbackSpeed, holdSpeed) { paused, loading, speed, hold ->
                CarouselPlaybackCore(paused, loading, speed, hold)
            }
            val progressFlow = combine(pos, duration, readAhead) { position, duration, readAhead ->
                CarouselProgressCore(position, duration, readAhead)
            }
            combine(
                playbackFlow,
                progressFlow,
                isLoadingEpisode,
                isEpisodeOnline,
                isCarouselMode,
            ) { playback, progress, loadingEpisode, online, inCarousel ->
                if (!inCarousel) {
                    null
                } else {
                    CarouselLiveState(
                        paused = playback.paused,
                        isLoading = playback.isLoading || loadingEpisode,
                        playbackSpeed = playback.playbackSpeed,
                        holdSpeed = playback.holdSpeed,
                        playbackPosition = progress.position,
                        playbackDuration = progress.duration,
                        bufferedPosition = progress.readAhead,
                        isOnlineSource = online,
                    )
                }
            }.collect { live ->
                if (live == null) return@collect
                _carouselState.update { state ->
                    state.copy(
                        paused = live.paused,
                        isLoading = live.isLoading,
                        playbackSpeed = live.playbackSpeed,
                        holdSpeed = live.holdSpeed,
                        playbackPosition = live.playbackPosition,
                        playbackDuration = live.playbackDuration,
                        bufferedPosition = live.bufferedPosition,
                        isOnlineSource = live.isOnlineSource,
                    )
                }
            }
        }
    }

    fun startCarousel(sourceId: Long) {
        if (_isCarouselMode.value) {
            markCurrentCarouselItemWatched()
        }
        enterCarouselLoopMode()
        _isCarouselMode.value = true
        cancelCarouselJobs()
        resetCarouselTokens()
        carouselPage = 1
        carouselFilters = AnimeFilterList()
        carouselCleanedIndices.clear()
        carouselMaterializer.clear()
        carouselAllowWatched = false
        carouselPendingAdvance = false
        carouselFollowedEntryUrls = emptySet()
        carouselExtensionMutedChannels = emptySet()
        carouselStallRecoveryCount = 0
        carouselStallAnchorSeconds = null
        carouselPendingResumeMs = null

        val sourceName = sourceManager.get(sourceId)?.name.orEmpty()
        val recent = recentQueriesFor(sourceId)
        clearCarouselSubtitleTracking()
        _carouselState.value = CarouselUiState(
            sourceId = sourceId,
            sourceName = sourceName,
            feedState = CarouselFeedState.Loading,
            itemLoading = true,
            search = CarouselSearchUiState(recentQueries = recent),
        )
        val source = sourceManager.get(sourceId)
        if (sourceManager.isInitialized.value &&
            (source !is CarouselAnimeSource || !isCarouselSourceAvailable(source))
        ) {
            _carouselState.update { it.copy(feedState = CarouselFeedState.Error(null), itemLoading = false) }
            syncCarouselLiveState()
            return
        }
        reloadCarouselFeed(
            sourceId = sourceId,
            sectionId = null,
            preferredPlayIndex = 0,
        )
        syncCarouselLiveState()
    }

    fun startCarouselEntry(animeId: Long, episodeId: Long, sourceId: Long? = null) {
        enterCarouselLoopMode()
        _isCarouselMode.value = true
        cancelCarouselJobs()
        resetCarouselTokens()
        carouselPage = 1
        carouselFilters = AnimeFilterList()
        carouselCleanedIndices.clear()
        carouselMaterializer.clear()
        carouselAllowWatched = false
        carouselPendingAdvance = false
        carouselFollowedEntryUrls = emptySet()
        carouselExtensionMutedChannels = emptySet()
        carouselStallRecoveryCount = 0
        carouselStallAnchorSeconds = null
        carouselPendingResumeMs = null

        val anime = currentAnime.value
        val playlist = currentPlaylist.value.ifEmpty { listOfNotNull(currentEpisode.value) }
        val items = if (anime != null) buildCarouselEntryItems(anime, playlist) else emptyList()
        val itemId = anime?.let { "entry:${it.id}:$episodeId" }
        val pickedIndex = items.indexOfFirst { it.feedItemId == itemId }.takeIf { it >= 0 } ?: 0
        val currentIndex = pickedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        val source = sourceId?.let { sourceManager.get(it) } ?: currentSource.value
            ?: anime?.let { sourceManager.get(it.source) }
        val resolvedSourceId = sourceId ?: source?.id ?: currentSource.value?.id ?: anime?.source ?: -1L
        val sourceName = source?.name ?: currentSource.value?.name.orEmpty()
        val episode = currentEpisode.value
        val online = resolveIsOnlineSource(source ?: currentSource.value, anime, episode)
        val (downloadState, downloadProgress) = currentDownloadSnapshot(anime, episode, resolvedSourceId)
        val recent = recentQueriesFor(resolvedSourceId)
        clearCarouselSubtitleTracking()
        _carouselState.value = CarouselUiState(
            sourceId = resolvedSourceId,
            sourceName = sourceName,
            config = CarouselConfig(),
            items = items,
            currentIndex = currentIndex,
            feedState = when {
                anime == null -> CarouselFeedState.Error(null)
                items.isEmpty() -> CarouselFeedState.Empty
                else -> CarouselFeedState.Ready
            },
            itemLoading = false,
            itemError = null,
            entryAnimeId = animeId,
            episodeId = episodeId,
            isFavorite = items.getOrNull(currentIndex)?.let { item ->
                carouselPreferences.isFavorite(resolvedSourceId, item.entryUrl)
            } == true,
            downloadState = downloadState,
            downloadProgress = downloadProgress,
            followEnabled = false,
            isOnlineSource = online,
            search = CarouselSearchUiState(recentQueries = recent),
            availableSections = emptyList(),
            selectedFeedSectionId = null,
            hasNextPage = false,
            isLoadingMore = false,
            isEntryPlaylistMode = true,
        )
        syncCarouselLiveState()
    }

    fun stopCarousel() {
        val wasCarousel = _isCarouselMode.value
        cancelCarouselJobs()
        resetCarouselTokens()
        if (carouselHoldOriginalSpeed != null) {
            carouselHoldSpeedEnd()
        }
        if (wasCarousel) {
            markCurrentCarouselItemWatched()
            restoreCarouselLoopState()
        }
        _isCarouselMode.value = false
        clearCarouselSubtitleTracking()
        _carouselState.value = CarouselUiState()
        carouselCleanedIndices.clear()
        carouselMaterializer.clear()
        carouselAllowWatched = false
        carouselPendingAdvance = false
        carouselFollowedEntryUrls = emptySet()
        carouselExtensionMutedChannels = emptySet()
        carouselStallRecoveryCount = 0
        carouselStallAnchorSeconds = null
        carouselPendingResumeMs = null
        runCatching { VideoCacheProxy.resetEvictionGroup(activity) }
    }

    /** Mirrors mpv's current subtitle line into the carousel overlay state. */
    fun updateCarouselSubtitle(
        text: String,
        startSeconds: Double? = null,
        endSeconds: Double? = null,
    ) {
        if (!_isCarouselMode.value || isLoadingEpisode.value) return
        carouselSubtitleRaw = text
        carouselSubtitleStartSeconds = startSeconds?.takeIf { it.isFinite() }
        carouselSubtitleEndSeconds = endSeconds?.takeIf { it.isFinite() }
        refreshCarouselSubtitle(currentCarouselPositionSeconds())
    }

    fun updateCarouselSubtitleStart(startSeconds: Double) {
        if (!_isCarouselMode.value || !startSeconds.isFinite()) return
        carouselSubtitleStartSeconds = startSeconds
        refreshCarouselSubtitle(currentCarouselPositionSeconds())
    }

    fun updateCarouselSubtitleEnd(endSeconds: Double) {
        if (!_isCarouselMode.value || !endSeconds.isFinite()) return
        carouselSubtitleEndSeconds = endSeconds
        refreshCarouselSubtitle(currentCarouselPositionSeconds())
    }

    private fun currentCarouselPositionSeconds(): Double {
        val mpvPosition = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
            ?.takeIf { it.isFinite() }
        return mpvPosition?.plus(activity.transcodeOffsetSeconds.toDouble()) ?: pos.value.toDouble()
    }

    private fun refreshCarouselSubtitle(
        positionSeconds: Double,
        scheduleHide: Boolean = true,
    ) {
        if (!_isCarouselMode.value) return
        val raw = carouselSubtitleRaw
        val start = carouselSubtitleStartSeconds
        val end = carouselSubtitleEndSeconds
        val hasWindow = start != null && end != null && end >= start
        val visible = raw.isNotBlank() &&
            when {
                hasWindow -> {
                    positionSeconds >= start - CAROUSEL_SUBTITLE_SYNC_TOLERANCE_SECONDS &&
                        positionSeconds <= end + CAROUSEL_SUBTITLE_SYNC_TOLERANCE_SECONDS
                }
                else -> true
            }
        val display = if (visible) raw else ""
        _carouselState.update { state ->
            if (state.subtitleText == display) state else state.copy(subtitleText = display)
        }
        carouselSubtitleHideJob?.cancel()
        if (visible && hasWindow && scheduleHide) {
            val remaining = end + CAROUSEL_SUBTITLE_SYNC_TOLERANCE_SECONDS - positionSeconds
            val speed = playbackSpeed.value.coerceAtLeast(0.1f)
            if (remaining > 0.0) {
                carouselSubtitleHideJob = viewModelScope.launch {
                    delay(((remaining / speed) * 1000.0).toLong().coerceAtLeast(1L) + 20L)
                    if (!_isCarouselMode.value) return@launch
                    refreshCarouselSubtitle(currentCarouselPositionSeconds(), scheduleHide = false)
                }
            }
        }
    }

    private fun clearCarouselSubtitleTracking() {
        carouselSubtitleHideJob?.cancel()
        carouselSubtitleHideJob = null
        carouselSubtitleRaw = ""
        carouselSubtitleStartSeconds = null
        carouselSubtitleEndSeconds = null
    }

    private fun resetCarouselSubtitle() {
        clearCarouselSubtitleTracking()
        _carouselState.update { state ->
            if (state.subtitleText.isEmpty()) state else state.copy(subtitleText = "")
        }
    }

    fun onCarouselPageSettled(index: Int) {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (index !in state.items.indices) return
        if (index == state.currentIndex) return
        carouselPendingAdvance = false
        playCarouselItem(index)
    }

    /** Emulator/gamepad D-pad down: switch to the next item, loading more when at the end. */
    fun onCarouselNext() {
        stepCarouselItem(1)
    }

    /** Emulator/gamepad D-pad up: switch to the previous item. */
    fun onCarouselPrevious() {
        stepCarouselItem(-1)
    }

    private fun stepCarouselItem(delta: Int) {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (state.profileVisible || state.search.visible || sheetShown.value != Sheets.None) return
        val target = state.currentIndex + delta
        if (target in state.items.indices) {
            carouselPendingAdvance = false
            if (target != state.currentIndex) playCarouselItem(target)
        } else if (delta > 0 && state.hasNextPage && !state.isLoadingMore) {
            carouselPendingAdvance = true
            onCarouselLoadMore()
        }
    }

    fun onCarouselSearchOpen() {
        if (!_isCarouselMode.value) return
        if (_carouselState.value.profileVisible) {
            onCarouselProfileClose()
        }
        val state = _carouselState.value
        val source = sourceManager.get(state.sourceId) as? CarouselAnimeSource
        val initialSections = state.availableSections.ifEmpty { state.search.sections }
        val filters = state.search.filters ?: source?.let { freshCarouselFilters(it) }
        val recent = recentQueriesFor(state.sourceId)
        carouselSearchJob?.cancel()
        carouselSearchToken.incrementAndGet()
        _carouselState.update { current ->
            current.copy(
                profileVisible = false,
                search = current.search.copy(
                    visible = true,
                    query = "",
                    isLoading = false,
                    hasSearched = false,
                    items = emptyList(),
                    error = null,
                    sections = if (initialSections.isNotEmpty()) {
                        initialSections
                    } else {
                        current.search.sections
                    },
                    filters = current.search.filters ?: filters,
                    recentQueries = recent,
                ),
            )
        }
        if (initialSections.isNotEmpty() && filters != null) return
        carouselSearchOpenJob?.cancel()
        val sourceId = state.sourceId
        carouselSearchOpenJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                sourceManager.isInitialized.first { it }
                val src = sourceManager.get(sourceId) as? CarouselAnimeSource ?: return@launch
                val loadedSections = if (initialSections.isEmpty()) {
                    runCatching { src.getCarouselSections() }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        emptyList()
                    }
                } else {
                    initialSections
                }
                val loadedFilters = filters ?: freshCarouselFilters(src)
                if (!_isCarouselMode.value || _carouselState.value.sourceId != sourceId) return@launch
                _carouselState.update { current ->
                    if (!current.search.visible) return@update current
                    current.copy(
                        search = current.search.copy(
                            sections = current.search.sections.ifEmpty { loadedSections },
                            filters = current.search.filters ?: loadedFilters,
                        ),
                        availableSections = current.availableSections.ifEmpty { loadedSections },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun onCarouselSearchClose() {
        carouselSearchJob?.cancel()
        carouselSearchToken.incrementAndGet()
        _carouselState.update {
            it.copy(search = it.search.copy(visible = false, isLoading = false))
        }
    }

    fun onCarouselProfileOpen() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val sourceId = state.sourceId
        if (!state.profileVisible && !paused.value) {
            resumeCarouselAfterProfileOverlay = true
            pause()
        }
        markCurrentCarouselItemWatched()
        carouselSearchJob?.cancel()
        val source = sourceManager.get(sourceId)
        val extension = extensionManager.installedExtensionsFlow.value
            .firstOrNull { ext -> ext.sources.any { it.id == sourceId } }
        _carouselState.update { current ->
            val previous = current.profile.takeIf { it.sourceId == sourceId }
            current.copy(
                profileVisible = true,
                search = current.search.copy(visible = false, isLoading = false),
                profile = CarouselSourceProfile(
                    sourceId = sourceId,
                    sourceName = source?.name ?: extension?.name ?: current.sourceName,
                    packageVersion = extension?.versionName.orEmpty(),
                    language = source?.lang ?: extension?.lang.orEmpty(),
                    selectedTab = previous?.selectedTab ?: CarouselProfileTab.MyList,
                    isLoading = true,
                    error = null,
                    myList = previous?.myList.orEmpty(),
                    downloads = previous?.downloads.orEmpty(),
                    bookmarked = previous?.bookmarked.orEmpty(),
                    history = previous?.history.orEmpty(),
                    following = previous?.following.orEmpty(),
                ),
            )
        }
        launchCarouselProfileLoad(sourceId)
    }

    fun onCarouselProfileClose() {
        val current = _carouselState.value
        val wasVisible = current.profileVisible
        _carouselState.update {
            it.copy(
                profileVisible = false,
                profile = it.profile.copy(categoryDialog = null),
            )
        }
        if (wasVisible && resumeCarouselAfterProfileOverlay) {
            resumeCarouselAfterProfileOverlay = false
            if (paused.value) pauseUnpause()
        }
    }

    fun onCarouselSelectProfileTab(tab: CarouselProfileTab) {
        _carouselState.update { current ->
            if (!current.profileVisible) {
                current
            } else {
                current.copy(profile = current.profile.copy(selectedTab = tab))
            }
        }
    }

    fun onCarouselRefreshProfile() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (!state.profileVisible) return
        val sourceId = state.sourceId
        _carouselState.update { current ->
            if (current.sourceId != sourceId) {
                current
            } else {
                current.copy(profile = current.profile.copy(isLoading = true, error = null))
            }
        }
        launchCarouselProfileLoad(sourceId)
    }

    private fun launchCarouselProfileLoad(sourceId: Long) {
        carouselProfileJob?.cancel()
        carouselProfileJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                persistCurrentCarouselEpisodeNow()
                val selectedTab = _carouselState.value.profile.selectedTab
                val loaded = buildCarouselSourceProfile(sourceId, selectedTab)
                if (!_isCarouselMode.value) return@launch
                _carouselState.update { current ->
                    if (!current.profileVisible || current.sourceId != sourceId) {
                        current
                    } else {
                        current.copy(profile = loaded.copy(selectedTab = current.profile.selectedTab))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Carousel source profile failed" }
                if (!_isCarouselMode.value) return@launch
                _carouselState.update { current ->
                    if (!current.profileVisible || current.sourceId != sourceId) {
                        current
                    } else {
                        current.copy(
                            profile = current.profile.copy(
                                isLoading = false,
                                error = e.message ?: "Error",
                            ),
                        )
                    }
                }
            }
        }
    }

    private suspend fun buildCarouselSourceProfile(
        sourceId: Long,
        selectedTab: CarouselProfileTab,
    ): CarouselSourceProfile {
        sourceManager.isInitialized.first { it }
        val source = sourceManager.get(sourceId)
        val extension = extensionManager.installedExtensionsFlow.value
            .firstOrNull { ext -> ext.sources.any { it.id == sourceId } }
        val allAnime = runCarouselCatching { animeRepository.getAllAnime() }
            .getOrDefault(emptyList())
            .filter { it.source == sourceId }
        val historyItems = runCarouselCatching {
            getAnimeHistory.subscribe("").first()
        }.getOrDefault(emptyList())
            .filter { it.coverData.sourceId == sourceId && (it.seenAt?.time ?: 0L) > 0L }
        val historyByAnime = historyItems.associateBy { it.animeId }
        val favoriteEntries = carouselPreferences.favoritesForSource(sourceId)
        val favoriteUrls = favoriteEntries.mapTo(mutableSetOf()) { it.entryUrl }
        val favoriteAnimeIds = favoriteEntries.mapTo(mutableSetOf()) { it.animeId }
        val myList = mutableListOf<CarouselProfileEntry>()
        val downloads = mutableListOf<CarouselProfileEntry>()
        val bookmarked = mutableListOf<CarouselProfileEntry>()
        val entriesByAnime = mutableMapOf<Long, CarouselProfileEntry>()
        for (anime in allAnime) {
            val episodes = runCarouselCatching { getEpisodesByAnimeId.await(anime.id) }
                .getOrDefault(emptyList())
            val downloaded = runCarouselCatching { downloadManager.getDownloadCount(anime) > 0 }
                .getOrDefault(false)
            val hasBookmark = episodes.any { it.bookmark }
            val watchedEpisodes = episodes.filter { it.seen || it.lastSecondSeen > 0 }
            val progress = if (watchedEpisodes.isEmpty() && anime.id !in historyByAnime) {
                null
            } else {
                val best = watchedEpisodes.maxOfOrNull { ep ->
                    when {
                        ep.seen -> 1f
                        ep.totalSeconds > 0L -> (ep.lastSecondSeen.toFloat() / ep.totalSeconds)
                            .coerceIn(0f, 1f)
                        else -> 0.05f
                    }
                } ?: 0.05f
                best.coerceAtLeast(0.02f)
            }
            val entry = CarouselProfileEntry(
                animeId = anime.id,
                title = anime.title,
                coverUrl = anime.thumbnailUrl,
                totalEpisodes = episodes.size.takeIf { it > 0 },
                downloaded = downloaded,
                bookmarked = hasBookmark,
                progress = progress,
            )
            entriesByAnime[anime.id] = entry
            if (anime.favorite || anime.id in favoriteAnimeIds || anime.url in favoriteUrls) {
                myList += entry
            }
            if (downloaded) downloads += entry
            if (hasBookmark) bookmarked += entry
        }
        val historyTimes = LinkedHashMap<Long, Long>()
        val historyEntries = HashMap<Long, CarouselProfileEntry>()
        historyItems.forEach { historyItem ->
            val seenAt = historyItem.seenAt?.time ?: 0L
            if (seenAt <= 0L) return@forEach
            val entry = entriesByAnime[historyItem.animeId] ?: CarouselProfileEntry(
                animeId = historyItem.animeId,
                title = historyItem.title,
                coverUrl = historyItem.coverData.url,
            )
            historyEntries[entry.animeId] = entry
            historyTimes[entry.animeId] = maxOf(historyTimes[entry.animeId] ?: 0L, seenAt)
        }
        val animeByUrl = allAnime.associateBy { it.url }
        carouselPreferences.historyForSource(sourceId).forEach { watched ->
            val anime = animeByUrl[watched.entryUrl] ?: return@forEach
            val entry = entriesByAnime[anime.id] ?: CarouselProfileEntry(
                animeId = anime.id,
                title = watched.entryTitle.ifBlank { anime.title },
                coverUrl = watched.thumbnailUrl ?: anime.thumbnailUrl,
            )
            historyEntries[entry.animeId] = entry
            historyTimes[entry.animeId] = maxOf(historyTimes[entry.animeId] ?: 0L, watched.watchedAt)
        }
        val history = historyTimes.entries
            .sortedByDescending { it.value }
            .mapNotNull { (animeId, _) -> historyEntries[animeId] }
        val historyIds = history.mapTo(mutableSetOf()) { it.animeId }
        val extraHistory = entriesByAnime.values
            .filter { it.animeId !in historyIds && (it.progress ?: 0f) > 0f }
        val extensionFollowing = (source as? CarouselAnimeSource)?.let { carouselSource ->
            runCarouselCatching { carouselSource.getCarouselFollowedProfiles() }.getOrElse { e ->
                logcat(LogPriority.WARN, e) { "Carousel followed profiles failed" }
                emptyList()
            }
        }.orEmpty()
        val localFollowing = carouselPreferences.followedProfilesForSource(sourceId)
        val entryMetadata = carouselPreferences.entryProfilesForSource(sourceId)
        val mergedFollowing = LinkedHashMap<String, CarouselFollowedProfile>()
        localFollowing.forEach { profile ->
            if (profile.entryUrl.isNotBlank()) mergedFollowing[profile.entryUrl] = profile
        }
        extensionFollowing.forEach { profile ->
            if (profile.entryUrl.isBlank()) return@forEach
            val previous = mergedFollowing[profile.entryUrl]
            val metadata = entryMetadata[profile.entryUrl]
            val fallbackTitle = carouselFollowFallbackTitle(profile.entryUrl)
            val extensionTitle = profile.title.takeIf { it.isNotBlank() && it != fallbackTitle }
            mergedFollowing[profile.entryUrl] = CarouselFollowedProfile(
                entryUrl = profile.entryUrl,
                title = extensionTitle
                    ?: previous?.title?.takeIf { it.isNotBlank() && it != fallbackTitle }
                    ?: metadata?.title?.takeIf { it.isNotBlank() }
                    ?: fallbackTitle,
                avatarUrl = profile.avatarUrl?.takeIf { it.isNotBlank() }
                    ?: previous?.avatarUrl?.takeIf { it.isNotBlank() }
                    ?: metadata?.avatarUrl,
                description = profile.description?.takeIf { it.isNotBlank() }
                    ?: previous?.description,
            )
        }
        carouselPreferences.followedEntryUrlsForSource(sourceId).forEach { entryUrl ->
            if (entryUrl.isBlank() || mergedFollowing.containsKey(entryUrl)) return@forEach
            val metadata = entryMetadata[entryUrl]
            mergedFollowing[entryUrl] = CarouselFollowedProfile(
                entryUrl = entryUrl,
                title = metadata?.title?.takeIf { it.isNotBlank() }
                    ?: carouselFollowFallbackTitle(entryUrl),
                avatarUrl = metadata?.avatarUrl,
                description = metadata?.description,
            )
        }
        val extensionMuted = (source as? CarouselAnimeSource)?.let { carouselSource ->
            runCarouselCatching { carouselSource.getCarouselMutedChannels() }
                .getOrDefault(emptyList())
        }.orEmpty()
        val localMutedChannels = carouselPreferences.notInterestedChannelsForSource(sourceId)
        val localMutedChannelKeys = localMutedChannels.mapTo(mutableSetOf()) { it.key }
        val mutedRecommendationCount = carouselPreferences.notInterestedCountForSource(sourceId) +
            extensionMuted.count { normalizeCarouselChannel(it.entryUrl) !in localMutedChannelKeys }
        return CarouselSourceProfile(
            sourceId = sourceId,
            sourceName = source?.name ?: extension?.name.orEmpty(),
            packageVersion = extension?.versionName.orEmpty(),
            language = source?.lang ?: extension?.lang.orEmpty(),
            selectedTab = selectedTab,
            isLoading = false,
            error = null,
            myList = myList.sortedBy { it.title.lowercase(Locale.ROOT) },
            downloads = downloads.sortedBy { it.title.lowercase(Locale.ROOT) },
            bookmarked = bookmarked.sortedBy { it.title.lowercase(Locale.ROOT) },
            history = history + extraHistory.sortedBy { it.title.lowercase(Locale.ROOT) },
            following = mergedFollowing.values.sortedBy { it.title.lowercase(Locale.ROOT) },
            mutedRecommendationCount = mutedRecommendationCount,
        )
    }

    /** Opens the existing category picker for an entry in the source profile. */
    fun onCarouselProfileEntryLongPress(animeId: Long) {
        if (!_isCarouselMode.value) return
        val sourceId = _carouselState.value.sourceId
        viewModelScope.launch(Dispatchers.IO) {
            val categories = runCarouselCatching { getAnimeCategories.await() }
                .getOrDefault(emptyList())
                .filterNot { it.isSystemCategory }
            val selected = runCarouselCatching { getAnimeCategories.await(animeId) }
                .getOrDefault(emptyList())
                .map { it.id }
                .toSet()
            if (categories.isEmpty()) {
                // No user categories to pick: long-press saves directly to the default library.
                if (_isCarouselMode.value) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCarouselCatching {
                            updateAnime.awaitUpdateFavorite(animeId, true)
                        }.onFailure { e ->
                            logcat(LogPriority.WARN, e) { "Carousel profile library update failed" }
                        }
                    }
                }
                return@launch
            }
            if (!_isCarouselMode.value) return@launch
            _carouselState.update { current ->
                if (!current.profileVisible || current.sourceId != sourceId) {
                    current
                } else {
                    current.copy(
                        profile = current.profile.copy(
                            categoryDialog = CarouselProfileCategoryDialog(
                                animeId = animeId,
                                categories = categories,
                                selectedIds = selected,
                            ),
                        ),
                    )
                }
            }
        }
    }

    fun onCarouselDismissProfileCategoryDialog() {
        if (!_isCarouselMode.value) return
        _carouselState.update { current ->
            if (current.profile.categoryDialog == null) {
                current
            } else {
                current.copy(profile = current.profile.copy(categoryDialog = null))
            }
        }
    }

    /** Saves a profile entry to the normal library under the chosen categories. */
    fun onCarouselConfirmProfileCategories(categoryIds: List<Long>) {
        if (!_isCarouselMode.value) return
        val dialog = _carouselState.value.profile.categoryDialog ?: return
        onCarouselDismissProfileCategoryDialog()
        viewModelScope.launch(Dispatchers.IO) {
            runCarouselCatching {
                setAnimeCategories.await(dialog.animeId, categoryIds)
                updateAnime.awaitUpdateFavorite(dialog.animeId, true)
            }.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Carousel profile categories update failed" }
            }
        }
    }

    /** Restores recommendations for every channel/video muted in this source profile. */
    fun onCarouselResetRecommendations() {
        if (!_isCarouselMode.value) return
        val sourceId = _carouselState.value.sourceId
        if (sourceId == -1L) return
        carouselPreferences.clearNotInterestedForSource(sourceId)
        carouselExtensionMutedChannels = emptySet()
        _carouselState.update { current ->
            if (current.sourceId != sourceId) {
                current
            } else {
                current.copy(profile = current.profile.copy(mutedRecommendationCount = 0))
            }
        }
        val source = sourceManager.get(sourceId) as? CarouselAnimeSource
        viewModelScope.launch(Dispatchers.IO) {
            if (source == null) return@launch
            runCarouselCatching { source.clearCarouselMutedChannels() }.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Carousel extension reset recommendations failed" }
            }
        }
    }

    /**
     * "Don't recommend this channel/video" from quick actions. The app keeps its own soft
     * downranking (muted channels keep only about 1 in 8 items, videos are hidden) and also
     * notifies the extension so it can persist and honor the preference natively.
     */
    fun onCarouselNotInterested(muteChannel: Boolean) {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val sourceId = state.sourceId
        val current = state.items.getOrNull(state.currentIndex) ?: return
        if (sourceId == -1L) return
        if (muteChannel) {
            carouselPreferences.addNotInterestedChannel(
                sourceId = sourceId,
                entryUrl = current.entryUrl,
                title = current.entryTitle.ifBlank { current.title },
                avatarUrl = current.coverUrl,
            )
        } else {
            carouselPreferences.addNotInterestedVideo(
                sourceId = sourceId,
                feedKey = current.carouselStableKey(),
                episodeUrl = current.episodeUrl,
                title = current.title,
            )
        }
        val source = sourceManager.get(sourceId) as? CarouselAnimeSource
        viewModelScope.launch(Dispatchers.IO) {
            if (source == null) return@launch
            runCarouselCatching { source.onCarouselNotInterested(current, muteChannel) }
                .onFailure { e ->
                    logcat(LogPriority.WARN, e) { "Carousel not-interested hook failed" }
                }
        }
        val remaining = applyCarouselRecommendationFilter(
            sourceId,
            state.items.filterNot { it.carouselStableKey() == current.carouselStableKey() },
        )
        carouselStallRecoveryCount = 0
        carouselStallAnchorSeconds = null
        val target = state.currentIndex.coerceIn(0, (remaining.size - 1).coerceAtLeast(0))
        _carouselState.update { latest ->
            if (latest.sourceId != sourceId) {
                latest
            } else {
                latest.copy(
                    items = remaining,
                    currentIndex = if (remaining.isEmpty()) 0 else target,
                    feedState = if (remaining.isEmpty()) CarouselFeedState.Empty else CarouselFeedState.Ready,
                )
            }
        }
        activity.showToast(
            activity.stringResource(
                if (muteChannel) AYMR.strings.carousel_channel_reduced else AYMR.strings.carousel_video_hidden,
            ),
        )
        if (remaining.isNotEmpty()) {
            playCarouselItem(target)
        } else if (state.hasNextPage) {
            carouselPendingAdvance = false
            onCarouselLoadMore()
        }
    }

    private fun applyCarouselRecommendationFilter(
        sourceId: Long,
        items: List<CarouselFeedItem>,
    ): List<CarouselFeedItem> {
        if (sourceId == -1L || items.isEmpty()) return items
        val mutedChannels = carouselPreferences.notInterestedChannelsForSource(sourceId)
            .mapTo(mutableSetOf()) { it.key }
        mutedChannels += carouselExtensionMutedChannels
        val mutedVideos = carouselPreferences.notInterestedVideosForSource(sourceId)
        if (mutedChannels.isEmpty() && mutedVideos.isEmpty()) return items
        val withoutMutedVideos = if (mutedVideos.isEmpty()) {
            items
        } else {
            items.filterNot { item ->
                val key = item.carouselStableKey()
                mutedVideos.any { muted ->
                    (muted.key.isNotBlank() && key == muted.key) ||
                        (muted.secondaryKey.isNotBlank() && item.episodeUrl == muted.secondaryKey)
                }
            }
        }
        if (mutedChannels.isEmpty()) return withoutMutedVideos
        val reduced = withoutMutedVideos.filter { item ->
            val channel = normalizeCarouselChannel(item.entryUrl)
            channel !in mutedChannels || mutedChannelItemKept(item)
        }
        // Soft downranking: if literally nothing else was available, still show the page.
        return if (reduced.isEmpty() && withoutMutedVideos.isNotEmpty()) withoutMutedVideos else reduced
    }

    /** Deterministic ~1/8 survival rate so a muted channel is drastically rarer, not banned. */
    private fun mutedChannelItemKept(item: CarouselFeedItem): Boolean {
        val key = item.carouselStableKey() + "|" + normalizeCarouselChannel(item.entryUrl)
        return abs(key.hashCode()) % 8 == 0
    }

    private fun carouselFollowFallbackTitle(entryUrl: String): String =
        entryUrl.substringAfterLast('/').substringBefore('?').ifBlank { entryUrl }

    /** Pauses playback when opening the real entry profile and resumes when the player returns. */
    fun onCarouselExternalProfileOpen() {
        if (!_isCarouselMode.value) return
        markCurrentCarouselItemWatched()
        if (!paused.value) {
            resumeCarouselAfterExternalProfile = true
            pause()
        }
    }

    fun onCarouselHostResumed() {
        if (isCarouselMode.value) {
            if (resumeCarouselAfterExternalProfile) {
                resumeCarouselAfterExternalProfile = false
                if (paused.value && !_carouselState.value.profileVisible) {
                    pauseUnpause()
                }
            }
            scheduleCarouselPrefetchAndCleanup()
        }
    }

    fun onCarouselSearchQueryChange(query: String) {
        _carouselState.update { it.copy(search = it.search.copy(query = query)) }
    }

    fun onCarouselSearchSubmit() {
        launchCarouselSearch()
    }

    fun onCarouselSearchRecentClick(query: String) {
        _carouselState.update { it.copy(search = it.search.copy(query = query)) }
        launchCarouselSearch()
    }

    fun onCarouselSearchSectionChange(sectionIds: Set<String>) {
        val hasSearched = _carouselState.value.search.hasSearched
        _carouselState.update { it.copy(search = it.search.copy(selectedSectionIds = sectionIds)) }
        if (hasSearched) launchCarouselSearch()
    }

    fun onCarouselSearchFiltersChange(filters: AnimeFilterList) {
        val hasSearched = _carouselState.value.search.hasSearched
        _carouselState.update { it.copy(search = it.search.copy(filters = filters)) }
        if (hasSearched) launchCarouselSearch()
    }

    fun onCarouselSearchFilterReset() {
        val state = _carouselState.value
        val source = sourceManager.get(state.sourceId) as? CarouselAnimeSource
        val filters = source?.let { freshCarouselFilters(it) } ?: AnimeFilterList()
        _carouselState.update { it.copy(search = it.search.copy(filters = filters)) }
        if (state.search.hasSearched) launchCarouselSearch()
    }

    fun onCarouselSearchResultClick(index: Int) {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (index !in state.search.items.indices) return
        val items = state.search.items
        markCurrentCarouselItemWatched()
        carouselFeedJob?.cancel()
        carouselLoadMoreJob?.cancel()
        carouselFeedToken.incrementAndGet()
        carouselCleanedIndices.clear()
        _carouselState.update { current ->
            current.copy(
                items = items,
                currentIndex = index,
                feedState = CarouselFeedState.Ready,
                hasNextPage = false,
                isLoadingMore = false,
                selectedFeedSectionId = null,
                isEntryPlaylistMode = false,
                itemLoading = true,
                itemError = null,
                profileVisible = false,
                search = current.search.copy(
                    visible = false,
                    showingResultsInFeed = true,
                    items = emptyList(),
                    isLoading = false,
                    error = null,
                ),
            )
        }
        playCarouselItem(index)
    }

    /** Leaves the search-results feed loaded by [onCarouselSearchResultClick] and reloads the normal feed. */
    fun onCarouselExitSearchResults() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (!state.search.showingResultsInFeed || state.isEntryPlaylistMode) return
        _carouselState.update { current ->
            current.copy(
                search = current.search.copy(
                    visible = false,
                    showingResultsInFeed = false,
                    items = emptyList(),
                    isLoading = false,
                    error = null,
                ),
            )
        }
        reloadCarouselFeed(
            sourceId = state.sourceId,
            sectionId = null,
            preferredPlayIndex = null,
        )
    }

    fun onCarouselSelectFeedSection(sectionId: String?) {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (state.isEntryPlaylistMode) return
        _carouselState.update { it.copy(selectedFeedSectionId = sectionId) }
        reloadCarouselFeed(
            sourceId = state.sourceId,
            sectionId = sectionId,
            preferredPlayIndex = 0,
        )
    }

    fun onCarouselLoadMore() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (state.isEntryPlaylistMode || !state.hasNextPage || state.isLoadingMore) return
        val sourceId = state.sourceId
        val sectionId = state.selectedFeedSectionId
        val startPage = carouselPage
        val token = carouselFeedToken.get()
        val filters = carouselFilters
        _carouselState.update { it.copy(isLoadingMore = true) }
        carouselLoadMoreJob?.cancel()
        carouselLoadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                sourceManager.isInitialized.first { it }
                if (token != carouselFeedToken.get() || !_isCarouselMode.value) return@launch
                val source = sourceManager.get(sourceId) as? CarouselAnimeSource
                    ?: error("Source unavailable")
                val existingKeys = _carouselState.value.items
                    .mapTo(mutableSetOf()) { it.carouselStableKey() }
                val appended = mutableListOf<CarouselFeedItem>()
                val fallback = mutableListOf<CarouselFeedItem>()
                var loadedPage = startPage
                var lastHasNextPage = false
                var pagesFetched = 0
                while (pagesFetched < CAROUSEL_MAX_WATCHED_SKIP_PAGES) {
                    val page = source.getCarouselFeed(
                        sectionId = sectionId,
                        page = loadedPage + 1,
                        filters = filters,
                    )
                    if (token != carouselFeedToken.get() || !_isCarouselMode.value) return@launch
                    loadedPage++
                    pagesFetched++
                    lastHasNextPage = page.hasNextPage
                    val unique = page.items
                        .distinctBy { it.carouselStableKey() }
                        .filter { it.carouselStableKey() !in existingKeys }
                    if (unique.isNotEmpty() && fallback.isEmpty()) fallback += unique
                    val filtered = filterUnwatchedCarouselItems(sourceId, unique)
                        .filter { existingKeys.add(it.carouselStableKey()) }
                    if (filtered.isNotEmpty()) appended += filtered
                    if (appended.isNotEmpty() || !page.hasNextPage) break
                }
                if (appended.isEmpty() && fallback.isNotEmpty()) {
                    // All newly fetched pages were already watched: replay them instead of leaving
                    // the feed stuck at its current last item.
                    val visibleFallback = applyCarouselRecommendationFilter(sourceId, fallback)
                    if (visibleFallback.isNotEmpty()) {
                        appended += visibleFallback
                        carouselAllowWatched = true
                    }
                }
                val wasEmpty = _carouselState.value.items.isEmpty()
                carouselPage = loadedPage
                _carouselState.update { current ->
                    val newItems = current.items + appended
                    current.copy(
                        items = newItems,
                        feedState = if (newItems.isEmpty()) {
                            current.feedState
                        } else if (current.feedState == CarouselFeedState.Ready) {
                            current.feedState
                        } else {
                            CarouselFeedState.Ready
                        },
                        hasNextPage = lastHasNextPage,
                        isLoadingMore = false,
                    )
                }
                val shouldPlay = appended.isNotEmpty()
                if (shouldPlay) {
                    scheduleCarouselPrefetchAndCleanup()
                    val itemsNow = _carouselState.value.items
                    val target = if (carouselPendingAdvance) {
                        _carouselState.value.currentIndex + 1
                    } else if (wasEmpty) {
                        _carouselState.value.currentIndex.coerceIn(0, itemsNow.lastIndex)
                    } else {
                        -1
                    }
                    carouselPendingAdvance = false
                    if (target in itemsNow.indices) {
                        viewModelScope.launch { playCarouselItem(target) }
                    }
                } else {
                    carouselPendingAdvance = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (token == carouselFeedToken.get() && _isCarouselMode.value) {
                    logcat(LogPriority.WARN, e) { "Carousel load more failed" }
                    carouselPendingAdvance = false
                    _carouselState.update { it.copy(isLoadingMore = false) }
                }
            }
        }
    }

    fun onCarouselRetry() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        when {
            state.feedState is CarouselFeedState.Error || state.feedState is CarouselFeedState.Empty -> {
                if (state.isEntryPlaylistMode) {
                    if (state.items.isNotEmpty()) {
                        carouselStallRecoveryCount = 0
                        carouselStallAnchorSeconds = null
                        playCarouselItem(state.currentIndex.coerceIn(state.items.indices))
                    } else {
                        onCarouselRefresh()
                    }
                } else {
                    // Retry must make progress even when every page was hidden by the watched
                    // filter; allow watched items until a fresh unwatched page is found.
                    carouselAllowWatched = true
                    carouselPendingAdvance = false
                    carouselStallRecoveryCount = 0
                    carouselStallAnchorSeconds = null
                    reloadCarouselFeed(
                        sourceId = state.sourceId,
                        sectionId = state.selectedFeedSectionId,
                        preferredPlayIndex = state.currentIndex,
                    )
                }
            }

            state.itemError != null -> {
                if (state.items.isNotEmpty()) {
                    val item = state.items.getOrNull(state.currentIndex.coerceIn(state.items.indices))
                    item?.let {
                        HosterCache.shared().invalidateEpisode(state.sourceId, it.episodeUrl)
                    }
                    currentHosterList = null
                    carouselStallRecoveryCount = 0
                    carouselStallAnchorSeconds = null
                    playCarouselItem(state.currentIndex.coerceIn(state.items.indices))
                }
            }
        }
    }

    fun onCarouselRefresh() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (state.isEntryPlaylistMode) {
            val anime = currentAnime.value
            if (anime == null) {
                _carouselState.update { it.copy(feedState = CarouselFeedState.Error(null), itemLoading = false) }
                return
            }
            val playlist = currentPlaylist.value.ifEmpty { listOfNotNull(currentEpisode.value) }
            val items = buildCarouselEntryItems(anime, playlist)
            val target = if (items.isEmpty()) 0 else state.currentIndex.coerceIn(0, items.lastIndex)
            carouselCleanedIndices.clear()
            _carouselState.update { current ->
                current.copy(
                    items = items,
                    currentIndex = target,
                    feedState = if (items.isEmpty()) CarouselFeedState.Empty else CarouselFeedState.Ready,
                    itemLoading = false,
                    itemError = null,
                    availableSections = emptyList(),
                    selectedFeedSectionId = null,
                    hasNextPage = false,
                    isLoadingMore = false,
                    search = CarouselSearchUiState(recentQueries = current.search.recentQueries),
                )
            }
            if (items.isEmpty()) {
                scheduleCarouselPrefetchAndCleanup()
            } else {
                playCarouselItem(target)
            }
            return
        }
        reloadCarouselFeed(
            sourceId = state.sourceId,
            sectionId = state.selectedFeedSectionId,
            preferredPlayIndex = state.currentIndex,
        )
    }

    /**
     * Favorites the current entry inside the extension profile only. The normal anime library is
     * untouched; long-pressing a profile entry can still add it to library categories.
     */
    fun onCarouselToggleLibrary() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val item = state.items.getOrNull(state.currentIndex) ?: return
        val animeId = state.entryAnimeId
        if (state.sourceId == -1L || item.entryUrl.isBlank()) return
        val target = !carouselPreferences.isFavorite(state.sourceId, item.entryUrl)
        carouselPreferences.setFavorite(
            sourceId = state.sourceId,
            entryUrl = item.entryUrl,
            animeId = animeId ?: -1L,
            title = item.entryTitle.ifBlank { item.title },
            coverUrl = item.thumbnailUrl ?: item.coverUrl,
            favorite = target,
        )
        _carouselState.update { current ->
            if (current.sourceId != state.sourceId) {
                current
            } else {
                current.copy(isFavorite = target)
            }
        }
    }

    fun onCarouselDownload() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val animeId = state.entryAnimeId ?: return
        val episodeId = state.episodeId ?: return
        if (state.downloadState == CarouselDownloadUiState.Queued ||
            state.downloadState == CarouselDownloadUiState.Downloading ||
            state.downloadState == CarouselDownloadUiState.Downloaded
        ) {
            return
        }
        _carouselState.update { it.copy(downloadState = CarouselDownloadUiState.Queued) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val anime = currentAnime.value?.takeIf { it.id == animeId }
                    ?: getAnime.await(animeId)
                if (anime == null) {
                    updateCarouselDownloadState(episodeId, CarouselDownloadUiState.Failed)
                    return@launch
                }
                val episode = currentEpisode.value?.toDomainEpisode()?.takeIf { it.id == episodeId }
                    ?: getEpisodeInteractor.await(episodeId)
                if (episode == null) {
                    updateCarouselDownloadState(episodeId, CarouselDownloadUiState.Failed)
                    return@launch
                }
                val downloaded = runCarouselCatching {
                    downloadManager.isEpisodeDownloaded(
                        episode.name,
                        episode.scanlator,
                        episode.url,
                        anime.title,
                        anime.source,
                    )
                }.getOrDefault(false)
                if (downloaded) {
                    updateCarouselDownloadState(episodeId, CarouselDownloadUiState.Downloaded, 100)
                    return@launch
                }
                downloadManager.downloadEpisodes(anime, listOf(episode))
                updateCarouselDownloadState(episodeId, CarouselDownloadUiState.Queued)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Carousel download failed" }
                updateCarouselDownloadState(episodeId, CarouselDownloadUiState.Failed)
            }
        }
    }

    fun onCarouselToggleFollow() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (!state.config.supportsFollow) return
        val item = state.items.getOrNull(state.currentIndex) ?: return
        val source = sourceManager.get(state.sourceId) as? CarouselAnimeSource ?: return
        val key = carouselFollowKey(state.sourceId, item.entryUrl)
        val previous = carouselFollowState[key] ?: state.followEnabled
        val optimistic = !previous
        val profile = CarouselFollowedProfile(
            entryUrl = item.entryUrl,
            title = item.entryTitle.ifBlank { item.title },
            avatarUrl = item.coverUrl,
            description = item.description,
        )
        carouselFollowState[key] = optimistic
        _carouselState.update { it.copy(followEnabled = optimistic) }
        viewModelScope.launchIO {
            val result = runCarouselCatching {
                source.setCarouselFollow(profile, optimistic)
            }
            val finalState = result.getOrElse { e ->
                logcat(LogPriority.WARN, e) { "Carousel follow action failed" }
                previous
            }
            carouselFollowState[key] = finalState
            carouselPreferences.setFollowing(state.sourceId, item.entryUrl, finalState, profile)
            if (!_isCarouselMode.value) return@launchIO
            _carouselState.update { current ->
                var next = current
                if (current.sourceId == state.sourceId) {
                    val currentItem = current.items.getOrNull(current.currentIndex)
                    if (currentItem?.entryUrl == item.entryUrl) {
                        next = next.copy(followEnabled = finalState)
                    }
                    if (current.profile.sourceId == state.sourceId) {
                        val updatedFollowing = if (finalState) {
                            (current.profile.following.filterNot { it.entryUrl == profile.entryUrl } + profile)
                                .sortedBy { it.title.lowercase(Locale.ROOT) }
                        } else {
                            current.profile.following.filterNot { it.entryUrl == profile.entryUrl }
                        }
                        next = next.copy(profile = next.profile.copy(following = updatedFollowing))
                    }
                }
                next
            }
        }
    }

    fun onCarouselUnfollowProfile(entryUrl: String) {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val sourceId = state.sourceId
        if (entryUrl.isBlank() || !state.profileVisible) return
        val profile = state.profile.following.firstOrNull { it.entryUrl == entryUrl }
            ?: CarouselFollowedProfile(
                entryUrl = entryUrl,
                title = carouselFollowFallbackTitle(entryUrl),
            )
        val key = carouselFollowKey(sourceId, entryUrl)
        carouselFollowState[key] = false
        _carouselState.update { current ->
            if (current.sourceId != sourceId || current.profile.sourceId != sourceId) {
                current
            } else {
                current.copy(
                    profile = current.profile.copy(
                        following = current.profile.following.filterNot { it.entryUrl == entryUrl },
                    ),
                )
            }
        }
        updateCurrentFollowIfMatches(sourceId, entryUrl, false)
        viewModelScope.launchIO {
            val source = sourceManager.get(sourceId) as? CarouselAnimeSource
            val result = runCarouselCatching {
                source?.setCarouselFollow(profile, false) ?: false
            }
            result.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Carousel unfollow failed" }
                carouselFollowState[key] = true
                if (_isCarouselMode.value) {
                    _carouselState.update { current ->
                        if (current.sourceId != sourceId || current.profile.sourceId != sourceId) {
                            current
                        } else {
                            val restored = (current.profile.following.filterNot { it.entryUrl == entryUrl } + profile)
                                .sortedBy { it.title.lowercase(Locale.ROOT) }
                            current.copy(profile = current.profile.copy(following = restored))
                        }
                    }
                    updateCurrentFollowIfMatches(sourceId, entryUrl, true)
                }
            }.onSuccess {
                carouselPreferences.setFollowing(sourceId, entryUrl, false, profile)
                if (_isCarouselMode.value) {
                    _carouselState.update { current ->
                        if (current.sourceId != sourceId || current.profile.sourceId != sourceId) {
                            current
                        } else {
                            current.copy(
                                profile = current.profile.copy(
                                    following = current.profile.following.filterNot { it.entryUrl == entryUrl },
                                ),
                            )
                        }
                    }
                    updateCurrentFollowIfMatches(sourceId, entryUrl, false)
                }
            }
        }
    }

    private fun updateCurrentFollowIfMatches(sourceId: Long, entryUrl: String, followEnabled: Boolean) {
        if (!_isCarouselMode.value) return
        _carouselState.update { current ->
            if (current.sourceId != sourceId) {
                current
            } else {
                val currentItem = current.items.getOrNull(current.currentIndex)
                if (currentItem?.entryUrl == entryUrl) {
                    current.copy(followEnabled = followEnabled)
                } else {
                    current
                }
            }
        }
    }

    fun carouselHoldSpeedStart() {
        if (!_isCarouselMode.value) return
        if (carouselHoldOriginalSpeed != null) return
        carouselHoldOriginalSpeed = playbackSpeed.value
        carouselHoldCurrentSpeed = CAROUSEL_HOLD_SPEED_BASE
        applyCarouselHoldSpeed(carouselHoldCurrentSpeed)
    }

    fun carouselHoldSpeedChange(delta: Float) {
        if (!_isCarouselMode.value) return
        if (carouselHoldOriginalSpeed == null) return
        carouselHoldCurrentSpeed = (carouselHoldCurrentSpeed + delta * CAROUSEL_HOLD_SPEED_DRAG_SENSITIVITY)
            .coerceIn(CAROUSEL_HOLD_SPEED_MIN, CAROUSEL_HOLD_SPEED_MAX)
        applyCarouselHoldSpeed(carouselHoldCurrentSpeed)
    }

    fun carouselHoldSpeedEnd() {
        val original = carouselHoldOriginalSpeed
        carouselHoldOriginalSpeed = null
        if (original != null) {
            runCatching { MPVLib.setPropertyDouble("speed", original.toDouble()) }
            playbackSpeed.update { original }
        }
        _holdSpeed.value = null
        if (_isCarouselMode.value) {
            _carouselState.update { it.copy(holdSpeed = null) }
        }
    }

    fun onCarouselHostPaused() {
        if (_isCarouselMode.value) {
            markCurrentCarouselItemWatched()
        }
        carouselPrefetchJob?.cancel()
        carouselPrefetchJob = null
        runCatching { VideoCacheProxy.stopPreviewPrefetching() }
        carouselSearchToken.incrementAndGet()
        carouselSearchJob?.cancel()
        carouselSearchOpenJob?.cancel()
        if (_isCarouselMode.value) {
            _carouselState.update { state ->
                if (state.search.isLoading) {
                    state.copy(search = state.search.copy(isLoading = false))
                } else {
                    state
                }
            }
        }
    }

    private fun applyCarouselHoldSpeed(speed: Float) {
        val clamped = speed.coerceIn(CAROUSEL_HOLD_SPEED_MIN, CAROUSEL_HOLD_SPEED_MAX)
        carouselHoldCurrentSpeed = clamped
        runCatching { MPVLib.setPropertyDouble("speed", clamped.toDouble()) }
        _holdSpeed.value = clamped
        playbackSpeed.update { clamped }
        if (_isCarouselMode.value) {
            _carouselState.update { it.copy(holdSpeed = clamped) }
        }
    }

    private fun cancelCarouselJobs() {
        carouselFeedJob?.cancel()
        carouselLoadMoreJob?.cancel()
        carouselSearchJob?.cancel()
        carouselSearchOpenJob?.cancel()
        carouselPlayJob?.cancel()
        carouselPrefetchJob?.cancel()
        carouselPrefetchJob = null
        carouselProfileJob?.cancel()
        carouselProfileJob = null
        runCatching { VideoCacheProxy.stopPreviewPrefetching() }
    }

    private fun resetCarouselTokens() {
        carouselPlayToken.incrementAndGet()
        carouselFeedToken.incrementAndGet()
        carouselSearchToken.incrementAndGet()
        getHosterVideoLinksJob?.cancel()
        updateIsLoadingHosters(false)
    }

    private fun enterCarouselLoopMode() {
        if (!savedLoopStateValid) {
            savedLoopFile = runCatching { MPVLib.getPropertyString("loop-file") }.getOrNull()
            savedAbLoopA = runCatching { MPVLib.getPropertyString("ab-loop-a") }.getOrNull()
            savedAbLoopB = runCatching { MPVLib.getPropertyString("ab-loop-b") }.getOrNull()
            // Portrait full-screen surfaces make mpv scale subtitles with the screen height, which
            // turns normal landscape-sized captions into giant text. Compensate only in portrait
            // and restore the user's scale when leaving the carousel.
            savedSubScale = runCatching { MPVLib.getPropertyString("sub-scale") }.getOrNull()
            savedSubVisibility = runCatching { MPVLib.getPropertyString("sub-visibility") }.getOrNull()
            applyCarouselSubtitleScale()
            savedLoopStateValid = true
        }
        // Carousel draws the subtitle line itself above the author caption, so mpv must not
        // render a second copy at the bottom of the video.
        runCatching { MPVLib.setPropertyString("sub-visibility", "no") }
        runCatching { MPVLib.setPropertyString("loop-file", "inf") }
    }

    private fun applyCarouselSubtitleScale() {
        val base = savedSubScale?.toDoubleOrNull() ?: return
        val config = activity.resources.configuration
        val scale = if (config.screenHeightDp >= config.screenWidthDp) {
            base * CAROUSEL_SUBTITLE_SCALE
        } else {
            base
        }
        runCatching { MPVLib.setPropertyDouble("sub-scale", scale) }
    }

    fun onCarouselConfigurationChanged() {
        if (!isCarouselMode.value || !savedLoopStateValid) return
        applyCarouselSubtitleScale()
    }

    private fun restoreCarouselLoopState() {
        if (!savedLoopStateValid) return
        val loopFile = savedLoopFile ?: "no"
        val abA = savedAbLoopA ?: "no"
        val abB = savedAbLoopB ?: "no"
        runCatching { MPVLib.setPropertyString("loop-file", loopFile) }
        runCatching { MPVLib.setPropertyString("ab-loop-a", abA) }
        runCatching { MPVLib.setPropertyString("ab-loop-b", abB) }
        savedSubScale?.toDoubleOrNull()?.let { scale ->
            runCatching { MPVLib.setPropertyDouble("sub-scale", scale) }
        }
        runCatching {
            MPVLib.setPropertyString("sub-visibility", savedSubVisibility ?: "yes")
        }
        savedSubVisibility = null
        savedSubScale = null
        savedLoopFile = null
        savedAbLoopA = null
        savedAbLoopB = null
        savedLoopStateValid = false
    }

    private fun isCarouselSourceAvailable(source: CarouselAnimeSource): Boolean {
        val disabled = sourcePreferences.disabledAnimeSources().get()
        if (source.id.toString() in disabled) return false
        val enabledLanguages = sourcePreferences.enabledLanguages().get()
        if (source.lang !in enabledLanguages && "all" !in enabledLanguages) return false
        return true
    }

    private fun freshCarouselFilters(source: CarouselAnimeSource): AnimeFilterList = try {
        source.getFilterList()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        logcat(LogPriority.WARN, e) { "Carousel filters failed" }
        AnimeFilterList()
    }

    private fun markCurrentCarouselItemWatched() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        if (state.sourceId == -1L) return
        val item = state.items.getOrNull(state.currentIndex) ?: return
        val durationSeconds = duration.value.takeIf { it.isFinite() && it > 0f } ?: 0f
        val positionSeconds = pos.value.takeIf { it.isFinite() && it > 0f } ?: 0f
        val positionMs = (positionSeconds * 1000f).toLong()
        val durationMs = (durationSeconds * 1000f).toLong()
        carouselPreferences.recordWatched(
            sourceId = state.sourceId,
            item = item,
            positionMs = positionMs,
            durationMs = durationMs,
        )
        val episode = currentEpisode.value?.takeIf {
            it.id != null &&
                it.id == state.episodeId &&
                (state.entryAnimeId == null || it.anime_id == state.entryAnimeId)
        } ?: return
        viewModelScope.launchNonCancellable {
            runCarouselCatching {
                persistCarouselEpisode(episode, positionMs, durationMs)
            }.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Carousel progress save failed" }
            }
        }
    }

    private suspend fun persistCurrentCarouselEpisodeNow() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val durationSeconds = duration.value.takeIf { it.isFinite() && it > 0f } ?: 0f
        val positionSeconds = pos.value.takeIf { it.isFinite() && it > 0f } ?: 0f
        val episode = currentEpisode.value?.takeIf {
            it.id != null &&
                it.id == state.episodeId &&
                (state.entryAnimeId == null || it.anime_id == state.entryAnimeId)
        } ?: return
        persistCarouselEpisode(
            episode = episode,
            positionMs = (positionSeconds * 1000f).toLong(),
            durationMs = (durationSeconds * 1000f).toLong(),
        )
    }

    private suspend fun persistCarouselEpisode(
        episode: Episode,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (positionMs > episode.last_second_seen) {
            episode.last_second_seen = positionMs
        }
        if (durationMs > 0L) {
            episode.total_seconds = durationMs
        }
        if (durationMs > 0L && positionMs >= durationMs * 0.85) {
            episode.seen = true
        }
        // Keep the carousel's history out of the normal anime history table: only episode
        // progress/seen state is written so the library and entry screen stay up to date.
        runCarouselCatching {
            saveEpisodeProgress(episode)
        }.onFailure { e ->
            logcat(LogPriority.WARN, e) { "Carousel episode progress save failed" }
        }
    }

    private fun filterUnwatchedCarouselItems(
        sourceId: Long,
        items: List<CarouselFeedItem>,
    ): List<CarouselFeedItem> {
        val recommended = applyCarouselRecommendationFilter(sourceId, items)
        if (sourceId == -1L || carouselAllowWatched) return recommended
        val watched = carouselPreferences.watchedForSource(sourceId)
        if (watched.isEmpty()) return recommended
        val followed = carouselFollowedEntryUrls
        return recommended.filter { item ->
            val followedItem = followed.isNotEmpty() &&
                normalizeCarouselChannel(item.entryUrl) in followed
            followedItem || CarouselWatchedKey(item.entryUrl, item.episodeUrl) !in watched
        }
    }

    private fun reloadCarouselFeed(sourceId: Long, sectionId: String?, preferredPlayIndex: Int?) {
        carouselFeedJob?.cancel()
        carouselLoadMoreJob?.cancel()
        carouselPrefetchJob?.cancel()
        carouselPrefetchJob = null
        runCatching { VideoCacheProxy.stopPreviewPrefetching() }
        carouselPage = 1
        val token = carouselFeedToken.incrementAndGet()
        _carouselState.update { current ->
            current.copy(
                sourceId = sourceId,
                feedState = CarouselFeedState.Loading,
                itemLoading = true,
                itemError = null,
                isLoadingMore = false,
                hasNextPage = false,
                selectedFeedSectionId = sectionId,
                isEntryPlaylistMode = false,
                search = current.search.copy(showingResultsInFeed = false),
            )
        }
        carouselFeedJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                sourceManager.isInitialized.first { it }
                if (token != carouselFeedToken.get() || !_isCarouselMode.value) return@launch
                val animeSource = sourceManager.get(sourceId)
                val source = animeSource as? CarouselAnimeSource
                if (source == null || !isCarouselSourceAvailable(source)) {
                    if (token == carouselFeedToken.get() && _isCarouselMode.value) {
                        _carouselState.update {
                            it.copy(
                                sourceName = animeSource?.name ?: it.sourceName,
                                feedState = CarouselFeedState.Error(null),
                                itemLoading = false,
                                isLoadingMore = false,
                            )
                        }
                    }
                    return@launch
                }
                val config = runCatching { source.carouselConfig }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    CarouselConfig()
                }
                val filters = freshCarouselFilters(source)
                val sections = try {
                    source.getCarouselSections()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logcat(LogPriority.WARN, e) { "Carousel sections failed" }
                    emptyList()
                }
                if (token != carouselFeedToken.get() || !_isCarouselMode.value) return@launch
                _carouselState.update {
                    it.copy(
                        sourceName = source.name,
                        config = config,
                        availableSections = sections,
                    )
                }
                val followed = carouselPreferences.followedEntryUrlsForSource(sourceId)
                    .mapTo(mutableSetOf()) { normalizeCarouselChannel(it) }
                runCarouselCatching { source.getCarouselFollowedProfiles() }
                    .getOrDefault(emptyList())
                    .forEach { followed += normalizeCarouselChannel(it.entryUrl) }
                carouselFollowedEntryUrls = followed
                carouselExtensionMutedChannels = runCarouselCatching {
                    source.getCarouselMutedChannels()
                }.getOrDefault(emptyList())
                    .mapTo(mutableSetOf()) { normalizeCarouselChannel(it.entryUrl) }
                var loadedPage = 1
                var lastHasNextPage = false
                var items: List<CarouselFeedItem> = emptyList()
                var fallbackItems: List<CarouselFeedItem> = emptyList()
                while (loadedPage <= CAROUSEL_MAX_WATCHED_SKIP_PAGES) {
                    val page = source.getCarouselFeed(sectionId = sectionId, page = loadedPage, filters = filters)
                    if (token != carouselFeedToken.get() || !_isCarouselMode.value) return@launch
                    lastHasNextPage = page.hasNextPage
                    val unique = page.items.distinctBy { it.carouselStableKey() }
                    if (fallbackItems.isEmpty() && unique.isNotEmpty()) fallbackItems = unique
                    items = filterUnwatchedCarouselItems(sourceId, unique)
                    if (items.isNotEmpty() || !page.hasNextPage) break
                    loadedPage++
                }
                if (items.isEmpty() && fallbackItems.isNotEmpty()) {
                    // Every fetched item was already watched: show the original page instead of
                    // the misleading "no chapters available" state, and keep the session usable.
                    val visibleFallback = applyCarouselRecommendationFilter(sourceId, fallbackItems)
                    if (visibleFallback.isNotEmpty()) {
                        items = visibleFallback
                        carouselAllowWatched = true
                    }
                }
                carouselPage = loadedPage.coerceAtMost(CAROUSEL_MAX_WATCHED_SKIP_PAGES)
                carouselFilters = filters
                carouselCleanedIndices.clear()
                val targetIndex = preferredPlayIndex?.takeIf { it in items.indices } ?: 0
                _carouselState.update { current ->
                    current.copy(
                        sourceId = sourceId,
                        sourceName = source.name,
                        config = config,
                        availableSections = sections,
                        items = items,
                        currentIndex = targetIndex,
                        feedState = if (items.isEmpty()) CarouselFeedState.Empty else CarouselFeedState.Ready,
                        itemLoading = items.isNotEmpty(),
                        itemError = null,
                        hasNextPage = lastHasNextPage,
                        selectedFeedSectionId = sectionId,
                        isLoadingMore = false,
                        isEntryPlaylistMode = false,
                    )
                }
                if (items.isNotEmpty()) {
                    playCarouselItem(targetIndex)
                } else {
                    _carouselState.update { it.copy(itemLoading = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (token == carouselFeedToken.get() && _isCarouselMode.value) {
                    logcat(LogPriority.WARN, e) { "Carousel feed failed" }
                    _carouselState.update {
                        it.copy(
                            feedState = CarouselFeedState.Error(e.message),
                            itemLoading = false,
                            isLoadingMore = false,
                        )
                    }
                }
            }
        }
    }

    private fun launchCarouselSearch() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val sourceId = state.sourceId
        val initializedSource = sourceManager.get(sourceId)
        if (sourceManager.isInitialized.value &&
            (initializedSource !is CarouselAnimeSource || !isCarouselSourceAvailable(initializedSource))
        ) {
            _carouselState.update {
                it.copy(search = it.search.copy(isLoading = false, hasSearched = true, error = "Source unavailable"))
            }
            return
        }
        val query = state.search.query.trim()
        val sectionIds = state.search.selectedSectionIds
        val existingFilters = state.search.filters
        if (query.isNotEmpty()) {
            recordCarouselRecentQuery(sourceId, query)
        }
        val token = carouselSearchToken.incrementAndGet()
        carouselSearchJob?.cancel()
        _carouselState.update { current ->
            current.copy(
                search = current.search.copy(
                    isLoading = true,
                    hasSearched = true,
                    error = null,
                ),
            )
        }
        carouselSearchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                sourceManager.isInitialized.first { it }
                if (token != carouselSearchToken.get() || !_isCarouselMode.value) return@launch
                val source = sourceManager.get(sourceId) as? CarouselAnimeSource
                    ?: error("Source unavailable")
                if (!isCarouselSourceAvailable(source)) error("Source unavailable")
                val filters = existingFilters ?: freshCarouselFilters(source)
                if (existingFilters == null) {
                    _carouselState.update { current ->
                        if (current.sourceId == sourceId) {
                            current.copy(search = current.search.copy(filters = filters))
                        } else {
                            current
                        }
                    }
                }
                val page = source.searchCarousel(
                    query = query,
                    sectionIds = sectionIds,
                    page = 1,
                    filters = filters,
                )
                if (token != carouselSearchToken.get() || !_isCarouselMode.value) return@launch
                val unique = page.items.distinctBy { it.carouselStableKey() }
                val filtered = filterUnwatchedCarouselItems(sourceId, unique)
                val items = if (filtered.isEmpty() && unique.isNotEmpty()) {
                    val fallback = applyCarouselRecommendationFilter(sourceId, unique)
                    if (fallback.isNotEmpty()) carouselAllowWatched = true
                    fallback
                } else {
                    filtered
                }
                _carouselState.update { current ->
                    if (current.sourceId != sourceId) return@update current
                    current.copy(
                        search = current.search.copy(
                            isLoading = false,
                            hasSearched = true,
                            items = items,
                            error = null,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (token == carouselSearchToken.get() && _isCarouselMode.value) {
                    logcat(LogPriority.WARN, e) { "Carousel search failed" }
                    _carouselState.update { current ->
                        current.copy(
                            search = current.search.copy(
                                isLoading = false,
                                hasSearched = true,
                                items = emptyList(),
                                error = e.message ?: "Search failed",
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun recentQueriesFor(sourceId: Long): List<String> {
        val cached = carouselRecentBySource[sourceId]
        if (!cached.isNullOrEmpty()) return cached
        val stored = carouselPreferences.recentSearchesForSource(sourceId)
        if (stored.isNotEmpty()) carouselRecentBySource[sourceId] = stored
        return stored
    }

    private fun recordCarouselRecentQuery(sourceId: Long, query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val updated = (
            listOf(trimmed) + recentQueriesFor(sourceId)
                .filterNot { it.equals(trimmed, ignoreCase = true) }
            )
            .take(CAROUSEL_SEARCH_RECENT_LIMIT)
        carouselRecentBySource[sourceId] = updated
        carouselPreferences.setRecentSearches(sourceId, updated)
        _carouselState.update { current ->
            if (current.sourceId != sourceId) return@update current
            current.copy(search = current.search.copy(recentQueries = updated))
        }
    }

    private fun playCarouselItem(index: Int, resumePositionMs: Long? = null) {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val item = state.items.getOrNull(index)
        if (item == null) {
            _carouselState.update { it.copy(itemLoading = false, itemError = null) }
            return
        }
        if (state.currentIndex != index) {
            currentEpisode.value?.let { saveWatchingProgress(it) }
            carouselStallRecoveryCount = 0
            carouselStallAnchorSeconds = null
        }
        carouselPendingResumeMs = resumePositionMs
        carouselPlayJob?.cancel()
        getHosterVideoLinksJob?.cancel()
        resetCarouselSubtitle()
        updateIsLoadingHosters(false)
        carouselPrefetchJob?.cancel()
        carouselPrefetchJob = null
        runCatching { VideoCacheProxy.stopPreviewPrefetching() }
        thumbnailFetchJob?.cancel()
        dismissSheet()
        resetState()
        pause()
        carouselPendingAdvance = false
        val token = carouselPlayToken.incrementAndGet()
        _carouselState.update { current ->
            current.copy(
                currentIndex = index,
                itemLoading = true,
                itemError = null,
                entryAnimeId = null,
                episodeId = null,
                isFavorite = current.sourceId != -1L &&
                    carouselPreferences.isFavorite(current.sourceId, item.entryUrl),
                downloadState = CarouselDownloadUiState.NotDownloaded,
                downloadProgress = 0,
                currentQualityTitle = null,
                subtitleText = "",
                followEnabled = carouselFollowState[carouselFollowKey(current.sourceId, item.entryUrl)]
                    ?: carouselPreferences.isFollowing(current.sourceId, item.entryUrl),
            )
        }
        val entryMode = state.isEntryPlaylistMode
        carouselPlayJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!isCarouselPlayActive(token)) return@launch
                if (entryMode) {
                    playEntryCarouselItem(token, index, item)
                } else {
                    playRemoteCarouselItem(token, index, item)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (isCarouselPlayActive(token)) {
                    logcat(LogPriority.ERROR, e) { "Carousel item failed: ${item.feedItemId}" }
                    _carouselState.update { current ->
                        if (current.currentIndex != index) return@update current
                        current.copy(itemLoading = false, itemError = e.message ?: "Error")
                    }
                }
            }
        }
    }

    private suspend fun playEntryCarouselItem(token: Int, index: Int, item: CarouselFeedItem) {
        val anime = currentAnime.value ?: error("No anime loaded")
        val playlist = currentPlaylist.value.ifEmpty { listOfNotNull(currentEpisode.value) }
        val episode = playlist.getOrNull(index)?.takeIf { it.url == item.episodeUrl }
            ?: playlist.firstOrNull { it.url == item.episodeUrl }
            ?: error("Episode not found")
        val epId = episode.id ?: error("Episode without id")
        if (!isCarouselPlayActive(token)) return
        val sameEpisode = currentEpisode.value?.id == epId && currentAnime.value?.id == anime.id
        if (sameEpisode) {
            val source = currentSource.value ?: sourceManager.getOrStub(anime.source)
            val existingHosters = currentHosterList
            if (existingHosters != null && existingHosters.isNotEmpty()) {
                updateCarouselLoadedMetadata(token, index, anime.id, epId, source, anime, currentEpisode.value)
                loadHosters(source, existingHosters, qualityIndex.first, qualityIndex.second)
            } else {
                val domainEpisode = episode.toDomainEpisode() ?: error("Episode not available")
                var hosters = loadCarouselHosters(source, domainEpisode, anime)
                if (!isCarouselPlayActive(token)) return
                if (hosters.isEmpty()) {
                    hosters = recoverCarouselHosters(source, source.id, item.episodeUrl)
                        ?: emptyList()
                }
                if (hosters.isEmpty()) {
                    _carouselState.update {
                        it.copy(itemLoading = false, itemError = "No hosters", currentIndex = index)
                    }
                    return
                }
                currentHosterList = hosters
                updateCarouselLoadedMetadata(token, index, anime.id, epId, source, anime, episode)
                loadHosters(source, hosters, -1, -1)
            }
            return
        }

        val (initResult, initStatus) = init(anime.id, epId, "", -1, -1)
        if (!isCarouselPlayActive(token)) return
        if (initStatus.isFailure) {
            val error = initStatus.exceptionOrNull() ?: IllegalStateException("Could not play chapter")
            val source = currentSource.value ?: sourceManager.getOrStub(anime.source)
            val recovered = recoverCarouselHosters(source, source.id, item.episodeUrl)
            if (recovered != null) {
                val loadedAnime = currentAnime.value ?: anime
                val loadedEpisode = currentEpisode.value ?: episode
                updateCarouselLoadedMetadata(
                    token = token,
                    index = index,
                    entryAnimeId = loadedAnime.id,
                    episodeId = loadedEpisode.id ?: epId,
                    source = source,
                    anime = loadedAnime,
                    episode = loadedEpisode,
                )
                loadHosters(source, recovered, -1, -1)
                return
            }
            logcat(LogPriority.ERROR, error) { "Carousel entry init failed: ${item.feedItemId}" }
            _carouselState.update {
                it.copy(itemLoading = false, itemError = error.message ?: "Error", currentIndex = index)
            }
            return
        }
        if (!initStatus.getOrDefault(false)) {
            _carouselState.update {
                it.copy(itemLoading = false, itemError = "Could not load episode", currentIndex = index)
            }
            return
        }
        val source = currentSource.value ?: sourceManager.getOrStub(anime.source)
        var hosters = initResult.hosterList ?: currentHosterList
        if (hosters.isNullOrEmpty()) {
            hosters = recoverCarouselHosters(source, source.id, item.episodeUrl)
        }
        if (hosters.isNullOrEmpty()) {
            _carouselState.update {
                it.copy(itemLoading = false, itemError = "No hosters", currentIndex = index)
            }
            return
        }
        val loadedAnime = currentAnime.value ?: anime
        val loadedEpisode = currentEpisode.value ?: episode
        updateCarouselLoadedMetadata(
            token = token,
            index = index,
            entryAnimeId = loadedAnime.id,
            episodeId = loadedEpisode.id ?: epId,
            source = source,
            anime = loadedAnime,
            episode = loadedEpisode,
        )
        loadHosters(source, hosters, initResult.videoIndex.first, initResult.videoIndex.second)
    }

    private suspend fun playRemoteCarouselItem(token: Int, index: Int, item: CarouselFeedItem) {
        val sourceId = _carouselState.value.sourceId
        sourceManager.isInitialized.first { it }
        if (!isCarouselPlayActive(token)) return
        val source = sourceManager.get(sourceId) as? CarouselAnimeSource
        if (source == null || !isCarouselSourceAvailable(source)) {
            _carouselState.update {
                it.copy(itemLoading = false, itemError = "Source unavailable", currentIndex = index)
            }
            return
        }
        val config = runCatching { source.carouselConfig }.getOrElse { e ->
            if (e is CancellationException) throw e
            CarouselConfig()
        }
        _carouselState.update { if (it.config != config) it.copy(config = config) else it }
        val (animeId, episodeId) = withContext(Dispatchers.IO) {
            carouselMaterializer.materialize(source, item)
        }
        if (!isCarouselPlayActive(token)) return
        val (initResult, initStatus) = init(animeId, episodeId, "", -1, -1)
        if (!isCarouselPlayActive(token)) return
        if (initStatus.isFailure) {
            val error = initStatus.exceptionOrNull() ?: IllegalStateException("Could not play chapter")
            val recoveredSource = currentSource.value ?: source
            val recovered = recoverCarouselHosters(recoveredSource, sourceId, item.episodeUrl)
            if (recovered != null) {
                val loadedAnime = currentAnime.value
                val loadedEpisode = currentEpisode.value
                updateCarouselLoadedMetadata(
                    token = token,
                    index = index,
                    entryAnimeId = loadedAnime?.id ?: animeId,
                    episodeId = loadedEpisode?.id ?: episodeId,
                    source = recoveredSource,
                    anime = loadedAnime,
                    episode = loadedEpisode,
                )
                loadHosters(recoveredSource, recovered, -1, -1)
                return
            }
            logcat(LogPriority.ERROR, error) { "Carousel remote init failed: ${item.feedItemId}" }
            _carouselState.update {
                it.copy(itemLoading = false, itemError = error.message ?: "Error", currentIndex = index)
            }
            return
        }
        if (!initStatus.getOrDefault(false)) {
            _carouselState.update {
                it.copy(itemLoading = false, itemError = "Could not load episode", currentIndex = index)
            }
            return
        }
        val loadedSource = currentSource.value ?: source
        var hosters = initResult.hosterList ?: currentHosterList
        if (hosters.isNullOrEmpty()) {
            hosters = recoverCarouselHosters(loadedSource, sourceId, item.episodeUrl)
        }
        if (hosters.isNullOrEmpty()) {
            _carouselState.update {
                it.copy(itemLoading = false, itemError = "No hosters", currentIndex = index)
            }
            return
        }
        val loadedAnime = currentAnime.value
        val loadedEpisode = currentEpisode.value
        updateCarouselLoadedMetadata(
            token = token,
            index = index,
            entryAnimeId = loadedAnime?.id ?: animeId,
            episodeId = loadedEpisode?.id ?: episodeId,
            source = loadedSource,
            anime = loadedAnime,
            episode = loadedEpisode,
        )
        loadHosters(loadedSource, hosters, initResult.videoIndex.first, initResult.videoIndex.second)
    }

    /**
     * Retries after a failed/empty hoster list. A bad cached entry survives until the process
     * dies; dropping it lets the next carousel session load fresh links without restarting.
     */
    private suspend fun recoverCarouselHosters(
        source: AnimeSource,
        sourceId: Long,
        expectedEpisodeUrl: String,
    ): List<Hoster>? {
        val anime = currentAnime.value ?: return null
        val episode = currentEpisode.value?.toDomainEpisode() ?: return null
        if (episode.url != expectedEpisodeUrl) return null
        HosterCache.shared().invalidateEpisode(sourceId, expectedEpisodeUrl)
        val hosters = loadCarouselHosters(source, episode, anime)
        if (hosters.isEmpty()) return null
        currentHosterList = hosters
        return hosters
    }

    private suspend fun loadCarouselHosters(
        source: AnimeSource,
        episode: tachiyomi.domain.items.episode.model.Episode,
        anime: Anime,
    ): List<Hoster> = try {
        EpisodeLoader.getHosters(episode, anime, source)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        logcat(LogPriority.ERROR, e) { "Carousel hosters failed" }
        emptyList()
    }

    private fun isCarouselPlayActive(token: Int): Boolean =
        token == carouselPlayToken.get() && _isCarouselMode.value

    private fun syncCarouselLiveState() {
        if (!_isCarouselMode.value) return
        _carouselState.update { state ->
            state.copy(
                paused = paused.value,
                isLoading = isLoading.value || isLoadingEpisode.value,
                playbackSpeed = playbackSpeed.value,
                holdSpeed = holdSpeed.value,
                playbackPosition = pos.value,
                playbackDuration = duration.value,
                bufferedPosition = readAhead.value,
                isOnlineSource = isEpisodeOnline.value,
            )
        }
    }

    private fun updateCarouselLoadedMetadata(
        token: Int,
        index: Int,
        entryAnimeId: Long,
        episodeId: Long,
        source: AnimeSource?,
        anime: Anime?,
        episode: Episode?,
    ) {
        if (!isCarouselPlayActive(token)) return
        val resolvedAnime = anime ?: currentAnime.value
        val resolvedEpisode = episode ?: currentEpisode.value
        val resolvedSource = source ?: currentSource.value
        val online = resolveIsOnlineSource(resolvedSource, resolvedAnime, resolvedEpisode)
        val (downloadState, downloadProgress) = currentDownloadSnapshot(
            anime = resolvedAnime,
            episode = resolvedEpisode,
            sourceId = resolvedSource?.id ?: resolvedAnime?.source ?: -1L,
        )
        val item = _carouselState.value.items.getOrNull(index)
        val sourceId = _carouselState.value.sourceId
        val favoriteItem = item?.takeIf {
            sourceId != -1L && carouselPreferences.isFavorite(sourceId, it.entryUrl)
        }
        val isFavorite = favoriteItem != null
        if (favoriteItem != null) {
            carouselPreferences.refreshFavorite(
                sourceId = sourceId,
                entryUrl = favoriteItem.entryUrl,
                animeId = entryAnimeId,
                title = favoriteItem.entryTitle.ifBlank { favoriteItem.title },
                coverUrl = favoriteItem.thumbnailUrl ?: favoriteItem.coverUrl,
            )
        }
        _carouselState.update { current ->
            current.copy(
                currentIndex = index,
                feedState = CarouselFeedState.Ready,
                itemLoading = false,
                itemError = null,
                entryAnimeId = entryAnimeId,
                episodeId = episodeId,
                isFavorite = isFavorite,
                isOnlineSource = online,
                downloadState = downloadState,
                downloadProgress = downloadProgress,
                followEnabled = item?.let {
                    carouselFollowState[carouselFollowKey(current.sourceId, it.entryUrl)]
                        ?: carouselPreferences.isFollowing(current.sourceId, it.entryUrl)
                } ?: current.followEnabled,
            )
        }
    }

    private fun resolveIsOnlineSource(source: AnimeSource?, anime: Anime?, episode: Episode?): Boolean {
        if (source !is AnimeHttpSource) return false
        val domainEpisode = episode?.toDomainEpisode()
        return if (anime != null && domainEpisode != null) {
            !EpisodeLoader.isDownload(domainEpisode, anime)
        } else {
            true
        }
    }

    private fun currentDownloadSnapshot(
        anime: Anime?,
        episode: Episode?,
        sourceId: Long,
    ): Pair<CarouselDownloadUiState, Int> {
        if (anime == null || episode == null) {
            return CarouselDownloadUiState.NotDownloaded to 0
        }
        val resolvedSourceId = sourceId.takeIf { it != -1L } ?: anime.source
        val downloaded = runCatching {
            downloadManager.isEpisodeDownloaded(
                episode.name,
                episode.scanlator,
                episode.url,
                anime.title,
                resolvedSourceId,
            )
        }.getOrDefault(false)
        if (downloaded) return CarouselDownloadUiState.Downloaded to 100
        val episodeId = episode.id
        val queued = if (episodeId != null) {
            runCatching { downloadManager.getQueuedDownloadOrNull(episodeId) }.getOrNull()
        } else {
            null
        }
        if (queued != null) {
            val mapped = queued.status.toCarouselDownloadUiState()
            val state = if (mapped == CarouselDownloadUiState.NotDownloaded) {
                CarouselDownloadUiState.Queued
            } else {
                mapped
            }
            return state to queued.progress.coerceIn(0, 100)
        }
        return CarouselDownloadUiState.NotDownloaded to 0
    }

    private fun updateCarouselDownloadState(
        episodeId: Long,
        downloadState: CarouselDownloadUiState,
        progress: Int? = null,
    ) {
        if (!_isCarouselMode.value) return
        _carouselState.update { current ->
            if (current.episodeId != episodeId) return@update current
            current.copy(
                downloadState = downloadState,
                downloadProgress = progress ?: current.downloadProgress,
            )
        }
    }

    private fun AnimeDownload.State.toCarouselDownloadUiState(): CarouselDownloadUiState = when (this) {
        AnimeDownload.State.QUEUE -> CarouselDownloadUiState.Queued
        AnimeDownload.State.DOWNLOADING -> CarouselDownloadUiState.Downloading
        AnimeDownload.State.DOWNLOADED -> CarouselDownloadUiState.Downloaded
        AnimeDownload.State.ERROR -> CarouselDownloadUiState.Failed
        AnimeDownload.State.NOT_DOWNLOADED -> CarouselDownloadUiState.NotDownloaded
    }

    private fun carouselFollowKey(sourceId: Long, entryUrl: String): String = "$sourceId|$entryUrl"

    private fun wireCarouselEviction(video: Video) {
        runCatching {
            val cacheKey = videoCacheKey(video)?.takeIf { it.isNotEmpty() } ?: return@runCatching
            val sourceId = currentSource.value?.id ?: return@runCatching
            val episodeUrl = currentEpisode.value?.url.orEmpty()
            if (episodeUrl.isEmpty()) return@runCatching
            val otherUrls = LinkedHashSet<String>()
            _carouselState.value.items.forEach { otherUrls.add(it.episodeUrl) }
            currentPlaylist.value.forEach { otherUrls.add(it.url) }
            otherUrls.remove(episodeUrl)
            otherUrls.remove("")
            VideoCacheProxy.preferEvictingOtherVideos(
                context = activity,
                sourceId = sourceId,
                episodeUrl = episodeUrl,
                playingKey = cacheKey,
                otherEpisodeUrls = otherUrls,
            )
        }.onFailure { e ->
            if (e is CancellationException) throw e
            logcat(LogPriority.WARN, e) { "Could not set carousel cache eviction order" }
        }
    }

    @Synchronized
    private fun scheduleCarouselPrefetchAndCleanup() {
        carouselPrefetchJob?.cancel()
        carouselPrefetchJob = null
        runCatching { VideoCacheProxy.stopPreviewPrefetching() }
        if (!_isCarouselMode.value) return
        cleanupOldCarouselPreviews()
        val state = _carouselState.value
        if (state.itemLoading) return
        val sourceId = state.sourceId
        val nextItems = state.items.drop(state.currentIndex + 1).take(CAROUSEL_PREFETCH_NEXT_ITEMS)
        if (nextItems.isEmpty()) return
        val proxy = VideoCacheProxy.shared(activity)
        val token = carouselPlayToken.get()
        val entryMode = state.isEntryPlaylistMode
        val sourceReady = sourceManager.get(sourceId) as? CarouselAnimeSource
        if (sourceReady != null && !isCarouselSourceAvailable(sourceReady)) return
        carouselPrefetchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                delay(CAROUSEL_PREFETCH_DELAY_MS)
                sourceManager.isInitialized.first { it }
                if (!isCarouselMode.value || carouselPlayToken.get() != token) return@launch
                val carouselSource = if (entryMode) null else sourceManager.get(sourceId) as? CarouselAnimeSource
                // Materialization syncs the entry profile (channel/series) and caches local IDs;
                // run it alongside the hoster/video warm-up so a swipe finds both ready.
                val materializeJob = if (carouselSource != null) {
                    async {
                        for ((offset, item) in nextItems.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            if (!isCarouselMode.value || carouselPlayToken.get() != token) return@async
                            val currentState = _carouselState.value
                            if (currentState.itemLoading) return@async
                            val expectedIndex = currentState.currentIndex + 1 + offset
                            if (currentState.items.getOrNull(expectedIndex)?.feedItemId != item.feedItemId) {
                                return@async
                            }
                            runCarouselCatching {
                                carouselMaterializer.materialize(carouselSource, item)
                            }.onFailure { e ->
                                logcat(LogPriority.WARN, e) {
                                    "Carousel preload materialize failed: ${item.feedItemId}"
                                }
                            }
                        }
                    }
                } else {
                    null
                }
                for ((offset, item) in nextItems.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    if (!isCarouselMode.value || carouselPlayToken.get() != token) break
                    val currentState = _carouselState.value
                    if (currentState.itemLoading) break
                    val expectedIndex = currentState.currentIndex + 1 + offset
                    if (currentState.items.getOrNull(expectedIndex)?.feedItemId != item.feedItemId) break
                    runCarouselCatching {
                        carouselPrefetcher.prefetchItem(proxy, sourceId, item)
                    }.onFailure { e ->
                        logcat(LogPriority.WARN, e) { "Carousel prefetch failed: ${item.feedItemId}" }
                    }
                }
                materializeJob?.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Carousel prefetch failed" }
            }
        }
    }

    private fun cleanupOldCarouselPreviews() {
        if (!_isCarouselMode.value) return
        val state = _carouselState.value
        val sourceId = state.sourceId
        val items = state.items
        if (sourceId == -1L || items.isEmpty()) return
        val cutoff = state.currentIndex - CAROUSEL_PREFETCH_CLEANUP_DISTANCE
        if (cutoff < 0) return
        val protectedUrls = items.drop(state.currentIndex).map { it.episodeUrl }.toSet()
        for (index in 0..minOf(cutoff, items.lastIndex)) {
            if (!carouselCleanedIndices.add(index)) continue
            val episodeUrl = items[index].episodeUrl
            if (episodeUrl.isBlank() || episodeUrl in protectedUrls) continue
            runCatching {
                VideoCacheProxy.clearEpisodes(activity, sourceId, listOf(episodeUrl))
            }.onFailure { e ->
                if (e is CancellationException) throw e
                logcat(LogPriority.WARN, e) { "Could not clear carousel preview $episodeUrl" }
            }
        }
    }

    sealed class Event {
        data class SetArtResult(val result: SetAsArt, val artType: ArtType) : Event()
        data class SavedImage(val result: SaveImageResult) : Event()
        data class ShareImage(val uri: Uri, val seconds: String) : Event()
        data class ChangeQueueTitle(val animeId: Long, val episodeId: Long) : Event()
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
