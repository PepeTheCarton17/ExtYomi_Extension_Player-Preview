package eu.kanade.tachiyomi.ui.more

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.core.preference.asState
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.presentation.more.MoreScreen
import eu.kanade.presentation.util.Tab
import eu.kanade.presentation.util.pushOnce
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.ui.category.CategoriesTab
import eu.kanade.tachiyomi.ui.download.DownloadsTab
import eu.kanade.tachiyomi.ui.download.library.DownloadLibraryScreen
import eu.kanade.tachiyomi.ui.home.UrlPlaybackDialog
import eu.kanade.tachiyomi.ui.setting.PlayerSettingsScreen
import eu.kanade.tachiyomi.ui.setting.SettingsScreen
import eu.kanade.tachiyomi.ui.stats.StatsTab
import eu.kanade.tachiyomi.ui.storage.StorageTab
import eu.kanade.tachiyomi.ui.watchparty.WatchPartyRouteScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

data object MoreTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current.key == key
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_more_enter)
            return TabOptions(
                index = 4u,
                title = stringResource(MR.strings.label_more),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    override suspend fun onReselect(navigator: Navigator) {
        navigator.pushOnce(SettingsScreen())
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val screenModel = rememberScreenModel { MoreScreenModel() }
        val downloadQueueState by screenModel.downloadQueueState.collectAsState()
        val allowedStandaloneTabs = StandaloneScope.kind.takeIf { StandaloneScope.isActive }
            ?.let(NavTab::allowedInStandalone)
            ?.map { it.prefKey }
            ?.toSet()
        val uiPreferences: UiPreferences = remember { Injekt.get<UiPreferences>() }
        val unifiedLibrary by uiPreferences.unifiedLibrary().collectPreferenceAsState()
        val exploreShowNewHome by uiPreferences.exploreShowNewHome().collectPreferenceAsState()
        var showUrlDialog by remember { mutableStateOf(false) }
        val unifiedActive = unifiedLibrary && !StandaloneScope.isActive
        val navTabKeys = currentBottomNavTabs()
        val hiddenNavTabs = buildList {
            addAll(NavTab.hidden(navTabKeys, unifiedActive))
            // In unified mode the three libraries are gone from the bar; offer the one library here.
            if (unifiedActive && NavTab.LIBRARY_TABS.none { it.prefKey in navTabKeys }) {
                add(NavTab.Library)
            }
        }.filter { navTab ->
            // A standalone only exposes navigation that belongs to its own content kind.
            val allowed = allowedStandaloneTabs?.contains(navTab.prefKey) ?: true
            // The new Home already lives in Explore; do not offer it a second time from More.
            val duplicatedHome = navTab == NavTab.Home &&
                exploreShowNewHome &&
                NavTab.Browse.prefKey in navTabKeys
            allowed && !duplicatedHome
        }
        MoreScreen(
            downloadQueueStateProvider = { downloadQueueState },
            downloadedOnly = screenModel.downloadedOnly,
            onDownloadedOnlyChange = { screenModel.downloadedOnly = it },
            incognitoMode = screenModel.incognitoMode,
            onIncognitoModeChange = { screenModel.incognitoMode = it },
            hiddenNavTabs = hiddenNavTabs,
            onClickNavTab = { navigator.pushOnce(it.tab) },
            showDownloads = !screenModel.addDownloadsAsLocalSource,
            onClickDownloads = { navigator.pushOnce(DownloadLibraryScreen()) },
            onClickDownloadQueue = { navigator.pushOnce(DownloadsTab) },
            onClickCategories = { navigator.pushOnce(CategoriesTab) },
            onClickWatchParty = { navigator.pushOnce(WatchPartyRouteScreen()) },
            onClickStats = { navigator.pushOnce(StatsTab) },
            onClickStorage = { navigator.pushOnce(StorageTab) },
            onClickDataAndStorage = { navigator.pushOnce(SettingsScreen(SettingsScreen.Destination.DataAndStorage)) },
            onClickPlayerSettings = { navigator.pushOnce(PlayerSettingsScreen(mainSettings = false)) },
            onClickUrlPlayback = { showUrlDialog = true },
            showPlayerSettings = !StandaloneScope.appliesTo(StandaloneScope.KIND_MANGA) &&
                !StandaloneScope.appliesTo(StandaloneScope.KIND_NOVEL),
            onClickSettings = { navigator.pushOnce(SettingsScreen()) },
            onClickAbout = { navigator.pushOnce(SettingsScreen(SettingsScreen.Destination.About)) },
        )
        if (showUrlDialog) {
            UrlPlaybackDialog(onDismiss = { showUrlDialog = false })
        }
    }
}

private class MoreScreenModel(
    private val downloadManager: MangaDownloadManager = Injekt.get(),
    private val animeDownloadManager: AnimeDownloadManager = Injekt.get(),
    preferences: BasePreferences = Injekt.get(),
    downloadPreferences: DownloadPreferences = Injekt.get(),
) : ScreenModel {

    var downloadedOnly by preferences.downloadedOnly().asState(screenModelScope)
    var incognitoMode by preferences.incognitoMode().asState(screenModelScope)
    var addDownloadsAsLocalSource by downloadPreferences.addDownloadsAsLocalSource().asState(screenModelScope)

    private var _downloadQueueState: MutableStateFlow<DownloadQueueState> = MutableStateFlow(
        DownloadQueueState.Stopped,
    )
    val downloadQueueState: StateFlow<DownloadQueueState> = _downloadQueueState.asStateFlow()

    init {
        // Handle running/paused status change and queue progress updating
        screenModelScope.launchIO {
            combine(
                downloadManager.isDownloaderRunning,
                downloadManager.queueState,
            ) { isRunningManga, mangaDownloadQueue -> Pair(isRunningManga, mangaDownloadQueue.size) }
                .collectLatest { (isDownloadingManga, mangaDownloadQueueSize) ->
                    combine(
                        animeDownloadManager.isDownloaderRunning,
                        animeDownloadManager.queueState,
                    ) { isRunningAnime, animeDownloadQueue ->
                        Pair(
                            isRunningAnime,
                            animeDownloadQueue.size,
                        )
                    }
                        .collectLatest { (isDownloadingAnime, animeDownloadQueueSize) ->
                            val isDownloading = isDownloadingAnime || isDownloadingManga
                            val downloadQueueSize = mangaDownloadQueueSize + animeDownloadQueueSize
                            val pendingDownloadExists = downloadQueueSize != 0
                            _downloadQueueState.value = when {
                                !pendingDownloadExists -> DownloadQueueState.Stopped
                                !isDownloading -> DownloadQueueState.Paused(downloadQueueSize)
                                else -> DownloadQueueState.Downloading(downloadQueueSize)
                            }
                        }
                }
        }
    }
}

sealed interface DownloadQueueState {
    data object Stopped : DownloadQueueState
    data class Paused(val pending: Int) : DownloadQueueState
    data class Downloading(val pending: Int) : DownloadQueueState
}
