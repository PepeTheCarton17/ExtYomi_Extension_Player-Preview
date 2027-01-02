package eu.kanade.tachiyomi.ui.main

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.app.SearchManager
import android.app.assist.AssistContent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.animation.doOnEnd
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.util.Consumer
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.interpolator.view.animation.LinearOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.NavigatorDisposeBehavior
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.source.anime.interactor.GetAnimeIncognitoState
import eu.kanade.domain.source.manga.interactor.GetMangaIncognitoState
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.presentation.components.AppStateBanners
import eu.kanade.presentation.components.DownloadedOnlyBannerBackgroundColor
import eu.kanade.presentation.components.IncognitoModeBannerBackgroundColor
import eu.kanade.presentation.components.IndexingBannerBackgroundColor
import eu.kanade.presentation.more.UpdateAvailableDialog
import eu.kanade.presentation.more.settings.screen.SettingsDeviceSyncScreen
import eu.kanade.presentation.more.settings.screen.browse.AnimeExtensionReposScreen
import eu.kanade.presentation.more.settings.screen.browse.MangaExtensionReposScreen
import eu.kanade.presentation.more.settings.screen.data.RestoreBackupScreen
import eu.kanade.presentation.util.AssistContentScreen
import eu.kanade.presentation.util.DefaultNavigatorScreenTransition
import eu.kanade.presentation.util.LocalNavigateUp
import eu.kanade.presentation.util.pushOnce
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.core.common.Constants
import eu.kanade.tachiyomi.crash.CrashContext
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadCache
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadCache
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.updater.AppUpdateChecker
import eu.kanade.tachiyomi.data.watchparty.connection.InvitationLink
import eu.kanade.tachiyomi.extension.anime.api.AnimeExtensionApi
import eu.kanade.tachiyomi.extension.manga.api.MangaExtensionApi
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.browse.anime.source.browse.BrowseAnimeSourceScreen
import eu.kanade.tachiyomi.ui.browse.anime.source.globalsearch.GlobalAnimeSearchScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.browse.BrowseMangaSourceScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.globalsearch.GlobalMangaSearchScreen
import eu.kanade.tachiyomi.ui.deeplink.DeepLinkScreenType
import eu.kanade.tachiyomi.ui.deeplink.anime.DeepLinkAnimeScreen
import eu.kanade.tachiyomi.ui.deeplink.manga.DeepLinkMangaScreen
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import eu.kanade.tachiyomi.ui.home.HeroPreviewRegistry
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.more.NewUpdateScreen
import eu.kanade.tachiyomi.ui.more.OnboardingScreen
import eu.kanade.tachiyomi.ui.player.ExternalIntents
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.cast.CastProgressSync
import eu.kanade.tachiyomi.ui.player.cast.components.CastBubble
import eu.kanade.tachiyomi.ui.player.external.ExternalSharePlayback
import eu.kanade.tachiyomi.ui.player.external.ExternalShareRelay
import eu.kanade.tachiyomi.ui.player.external.ExternalShareStatusDialog
import eu.kanade.tachiyomi.ui.player.external.ExternalShareTarget
import eu.kanade.tachiyomi.ui.player.external.ExternalShareUiState
import eu.kanade.tachiyomi.ui.player.external.PendingExternalShare
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.watchparty.WatchPartyRouteScreen
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncNotifier
import eu.kanade.tachiyomi.util.system.dpToPx
import eu.kanade.tachiyomi.util.system.isNavigationBarNeedsScrim
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.updaterEnabled
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import mihon.app.di.appGraph
import mihon.core.migration.Migrator
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy

class MainActivity : BaseActivity() {

    private val libraryPreferences: LibraryPreferences by injectLazy()
    private val preferences: BasePreferences by injectLazy()
    private val preferenceStore: PreferenceStore by injectLazy()
    private val playerPreferences: PlayerPreferences by injectLazy()

    private val animeDownloadCache: AnimeDownloadCache by injectLazy()
    private val downloadCache: MangaDownloadCache by injectLazy()
    private val chapterCache: ChapterCache by injectLazy()

    private val getAnimeIncognitoState: GetAnimeIncognitoState by injectLazy()
    private val getMangaIncognitoState: GetMangaIncognitoState by injectLazy()

    // To be checked by splash screen. If true then splash screen will be removed.
    var ready = false

    private var navigator: Navigator? = null

    private val externalShareState = MutableStateFlow<ExternalShareUiState>(ExternalShareUiState.Idle)
    private var externalShareJob: Job? = null
    private var externalShareToken = 0L
    private var externalShareNavigator: Navigator? = null
    private var lastExternalShare: PendingExternalShare? = null

    init {
        registerSecureActivity(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val isLaunch = savedInstanceState == null

        // Prevent splash screen showing up on configuration changes
        val splashScreen = if (isLaunch) installSplashScreen() else null

        super.onCreate(savedInstanceState)

        Migrator.awaitAndRelease()

        // Do not let the launcher create a new activity http://stackoverflow.com/questions/16283079
        if (!isTaskRoot) {
            finish()
            return
        }

        if (playerPreferences.enableCast().get()) CastProgressSync.start(this)

        setComposeContent {
            val context = LocalContext.current
            Box(modifier = Modifier.fillMaxSize()) {
                var incognito by remember { mutableStateOf(getMangaIncognitoState.await(null)) }
                var incognitoAnime by remember { mutableStateOf(getAnimeIncognitoState.await(null)) }
                val downloadOnly by preferences.downloadedOnly().collectAsState()
                val indexing by downloadCache.isInitializing.collectAsState()
                val indexingAnime by animeDownloadCache.isInitializing.collectAsState()

                val isSystemInDarkTheme = isSystemInDarkTheme()
                val statusBarBackgroundColor = when {
                    indexing || indexingAnime -> IndexingBannerBackgroundColor
                    downloadOnly -> DownloadedOnlyBannerBackgroundColor
                    incognito || incognitoAnime -> IncognitoModeBannerBackgroundColor
                    else -> MaterialTheme.colorScheme.surface
                }
                LaunchedEffect(isSystemInDarkTheme, statusBarBackgroundColor) {
                    // Draw edge-to-edge and set system bars color to transparent
                    val lightStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK)
                    val darkStyle = SystemBarStyle.dark(Color.TRANSPARENT)
                    enableEdgeToEdge(
                        statusBarStyle = if (statusBarBackgroundColor.luminance() > 0.5) lightStyle else darkStyle,
                        navigationBarStyle = if (isSystemInDarkTheme) darkStyle else lightStyle,
                    )
                }

                Navigator(
                    screen = HomeScreen,
                    disposeBehavior = NavigatorDisposeBehavior(
                        disposeNestedNavigators = false,
                        disposeSteps = true,
                    ),
                ) { navigator ->

                    LaunchedEffect(navigator) {
                        this@MainActivity.navigator = navigator
                        externalShareNavigator = navigator

                        if (isLaunch) {
                            // Set start screen
                            handleIntentAction(intent, navigator)

                            // Reset Incognito Mode on relaunch
                            preferences.incognitoMode().set(false)
                        }
                    }
                    LaunchedEffect(navigator.lastItem) {
                        CrashContext.recordScreen(navigator.lastItem)
                    }
                    LaunchedEffect(navigator.lastItem) {
                        (navigator.lastItem as? BrowseMangaSourceScreen)?.sourceId
                            .let(getMangaIncognitoState::subscribe)
                            .collectLatest { incognito = it }
                    }

                    LaunchedEffect(navigator.lastItem) {
                        (navigator.lastItem as? BrowseAnimeSourceScreen)?.sourceId
                            .let(getAnimeIncognitoState::subscribe)
                            .collectLatest { incognitoAnime = it }
                    }

                    val scaffoldInsets = WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)
                    // Provide one contextual back action to every screen. Pushed screens pop the root
                    // navigator; tab-level changes fall back to HomeScreen's real tab history.
                    CompositionLocalProvider(
                        LocalNavigateUp provides {
                            if (navigator.canPop) {
                                navigator.pop()
                            } else {
                                HomeScreen.navigateUp()
                            }
                        },
                    ) {
                        Scaffold(
                            topBar = {
                                AppStateBanners(
                                    downloadedOnlyMode = downloadOnly,
                                    incognitoMode = incognito || incognitoAnime,
                                    indexing = indexing || indexingAnime,
                                    modifier = Modifier.windowInsetsPadding(scaffoldInsets),
                                )
                            },
                            contentWindowInsets = scaffoldInsets,
                        ) { contentPadding ->
                            // Consume insets already used by app state banners
                            Box {
                                // Shows current screen
                                DefaultNavigatorScreenTransition(
                                    navigator = navigator,
                                    modifier = Modifier
                                        .padding(contentPadding)
                                        .consumeWindowInsets(contentPadding),
                                )
                                // Draw navigation bar scrim when needed
                                if (remember { isNavigationBarNeedsScrim() }) {
                                    Spacer(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .windowInsetsBottomHeight(WindowInsets.navigationBars)
                                            .alpha(0.8f)
                                            .background(MaterialTheme.colorScheme.surfaceContainer),
                                    )
                                }
                                CastBubble(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 8.dp),
                                )
                            }
                        }
                    }

                    // Pop source-related screens when incognito mode is turned off
                    LaunchedEffect(Unit) {
                        preferences.incognitoMode().changes()
                            .drop(1)
                            .filter { !it }
                            .onEach {
                                val currentScreen = navigator.lastItem
                                if ((
                                        currentScreen is BrowseMangaSourceScreen ||
                                            (currentScreen is MangaScreen && currentScreen.fromSource)
                                        ) ||
                                    (
                                        currentScreen is BrowseAnimeSourceScreen ||
                                            (currentScreen is AnimeScreen && currentScreen.fromSource)
                                        )
                                ) {
                                    navigator.popUntilRoot()
                                }
                            }
                            .launchIn(this)
                    }

                    HandleOnNewIntent(context = context, navigator = navigator)

                    CheckForUpdates()
                    ShowOnboarding()
                }

                val lastShownChangelogPreference = remember {
                    preferenceStore.getInt(
                        Preference.appStateKey("last_shown_changelog_version_code"),
                        0,
                    )
                }
                val onboardingComplete by preferences.shownOnboardingFlow().collectAsState()
                var changelogEntries by remember { mutableStateOf<List<AppChangelogEntry>>(emptyList()) }

                LaunchedEffect(Unit) {
                    if (!lastShownChangelogPreference.isSet() || lastShownChangelogPreference.get() <= 0) {
                        // A fresh install has no previous version to compare against. Record the
                        // installed version silently so onboarding is never interrupted and no
                        // historical release notes are shown.
                        lastShownChangelogPreference.set(BuildConfig.VERSION_CODE)
                    }
                }
                LaunchedEffect(onboardingComplete) {
                    if (BuildConfig.DEBUG || !onboardingComplete) return@LaunchedEffect
                    if (!lastShownChangelogPreference.isSet()) return@LaunchedEffect
                    val lastShownVersion = lastShownChangelogPreference.get()
                    val pending = AppChangelog.changesSince(lastShownVersion)
                    if (pending.isNotEmpty()) {
                        changelogEntries = pending
                    }
                }
                if (changelogEntries.isNotEmpty()) {
                    AppChangelogDialog(
                        entries = changelogEntries,
                        onDismiss = {
                            lastShownChangelogPreference.set(BuildConfig.VERSION_CODE)
                            changelogEntries = emptyList()
                        },
                    )
                }

                val shareState by externalShareState.collectAsState()
                ExternalShareStatusDialog(
                    state = shareState,
                    onCancel = ::cancelExternalShare,
                    onRetry = ::retryExternalShare,
                    onDismiss = ::dismissExternalShareError,
                    onOpenImages = { openMixedExternalShare(openImages = true) },
                    onOpenVideo = { openMixedExternalShare(openImages = false) },
                )
            }
        }

        val startTime = System.currentTimeMillis()
        splashScreen?.setKeepOnScreenCondition {
            val elapsed = System.currentTimeMillis() - startTime
            elapsed <= SPLASH_MIN_DURATION || !ready && elapsed <= SPLASH_MAX_DURATION
        }
        setSplashScreenExitAnimation(splashScreen)

        if (isLaunch && libraryPreferences.autoClearItemCache().get()) {
            lifecycleScope.launchIO {
                chapterCache.clear()
            }
        }

        externalPlayerResult = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result: ActivityResult ->
            if (result.resultCode == Activity.RESULT_OK) {
                val animeId = savedInstanceState?.getLong(SAVED_STATE_ANIME_KEY)
                val episodeId = savedInstanceState?.getLong(SAVED_STATE_EPISODE_KEY)

                if (animeId != null && episodeId != null) {
                    runBlocking {
                        ExternalIntents.externalIntents.initAnime(animeId, episodeId)
                    }
                }

                ExternalIntents.externalIntents.onActivityResult(result.data)
            }
        }
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        when (val screen = navigator?.lastItem) {
            is AssistContentScreen -> {
                screen.onProvideAssistUrl()?.let { outContent.webUri = it.toUri() }
            }
        }
    }

    /**
     * Opens the section that owns a shared item (anime, manga or novel), then starts its player or
     * reader. Resolution runs here, with MainActivity already visible, instead of in the
     * transparent share activity where a slow URL looked like a black screen. A blocking dialog
     * shows progress and only its explicit Cancel button aborts the pending launch.
     */
    private fun handleExternalShare(navigator: Navigator) {
        val pending = ExternalShareRelay.consume() ?: return
        externalShareNavigator = navigator
        // Return to HomeScreen so the target section/tab is actually composed when requested.
        navigator.popUntilRoot()
        startExternalShare(pending)
    }

    private fun startExternalShare(pending: PendingExternalShare) {
        externalShareToken++
        val token = externalShareToken
        externalShareJob?.cancel()
        val previous = lastExternalShare
        if (previous != null && previous !== pending) {
            closeExternalShare(previous)
        }
        lastExternalShare = pending
        val label = ExternalSharePlayback.describe(pending.intent)
        externalShareState.value = ExternalShareUiState.Resolving(label)
        externalShareJob = lifecycleScope.launch {
            try {
                val target = ExternalSharePlayback.prepare(
                    context = this@MainActivity,
                    share = pending.intent,
                    streamFileDescriptor = pending.streamFileDescriptor,
                    streamUri = pending.streamUri,
                    displayName = pending.displayName,
                    mimeType = pending.mimeType,
                )
                if (token != externalShareToken) return@launch
                if (lastExternalShare === pending) {
                    closeExternalShare(pending)
                    lastExternalShare = null
                }
                if (externalShareNavigator == null) {
                    externalShareState.value = ExternalShareUiState.Idle
                    return@launch
                }
                if (target is ExternalShareTarget.Mixed) {
                    externalShareState.value = ExternalShareUiState.Choose(label, target)
                    return@launch
                }
                openExternalShareTarget(target, token)
            } catch (e: CancellationException) {
                if (token == externalShareToken) {
                    externalShareState.value = ExternalShareUiState.Idle
                }
                throw e
            } catch (e: Throwable) {
                if (token != externalShareToken) return@launch
                val message = e.message?.takeIf { it.isNotBlank() }
                    ?: this@MainActivity.stringResource(AYMR.strings.url_player_error)
                externalShareState.value = ExternalShareUiState.Error(message, label)
            } finally {
                if (lastExternalShare !== pending) {
                    closeExternalShare(pending)
                }
            }
        }
    }

    private suspend fun openExternalShareTarget(target: ExternalShareTarget, token: Long) {
        when (target) {
            is ExternalShareTarget.Anime -> {
                HomeScreen.openTab(HomeScreen.Tab.AnimeLib(target.animeId))
                delay(SHARE_TAB_SETTLE_MS)
                if (token != externalShareToken) return
                externalShareState.value = ExternalShareUiState.Idle
                startPlayerActivity(
                    context = this,
                    animeId = target.animeId,
                    episodeId = target.episodeId,
                    extPlayer = false,
                    position = target.positionMs,
                )
            }
            is ExternalShareTarget.Manga -> {
                HomeScreen.openTab(HomeScreen.Tab.Library(target.mangaId))
                delay(SHARE_TAB_SETTLE_MS)
                if (token != externalShareToken) return
                externalShareState.value = ExternalShareUiState.Idle
                startActivity(
                    ReaderActivity.newIntent(this, target.mangaId, target.chapterId),
                )
            }
            is ExternalShareTarget.Novel -> {
                HomeScreen.openTab(HomeScreen.Tab.NovelLib(target.mangaId))
                delay(SHARE_TAB_SETTLE_MS)
                if (token != externalShareToken) return
                externalShareState.value = ExternalShareUiState.Idle
                startActivity(
                    ReaderActivity.newIntent(this, target.mangaId, target.chapterId),
                )
            }
            is ExternalShareTarget.Mixed -> Unit
        }
    }

    private fun openMixedExternalShare(openImages: Boolean) {
        val state = externalShareState.value as? ExternalShareUiState.Choose ?: return
        val target = state.mixed
        val chosen = if (openImages) {
            ExternalShareTarget.Manga(target.mangaId, target.chapterId)
        } else {
            ExternalShareTarget.Anime(target.animeId, target.episodeId, null)
        }
        externalShareToken++
        val token = externalShareToken
        externalShareState.value = ExternalShareUiState.Idle
        if (externalShareNavigator == null) return
        lifecycleScope.launch {
            try {
                openExternalShareTarget(chosen, token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (token == externalShareToken) {
                    val message = e.message?.takeIf { it.isNotBlank() }
                        ?: this@MainActivity.stringResource(AYMR.strings.url_player_error)
                    externalShareState.value = ExternalShareUiState.Error(message, state.label)
                }
            }
        }
    }

    private fun cancelExternalShare() {
        externalShareToken++
        externalShareJob?.cancel()
        externalShareJob = null
        val pending = lastExternalShare
        lastExternalShare = null
        closeExternalShare(pending)
        externalShareState.value = ExternalShareUiState.Idle
    }

    private fun dismissExternalShareError() {
        externalShareToken++
        val pending = lastExternalShare
        lastExternalShare = null
        closeExternalShare(pending)
        externalShareState.value = ExternalShareUiState.Idle
    }

    private fun retryExternalShare() {
        val pending = lastExternalShare ?: return
        startExternalShare(pending)
    }

    private fun closeExternalShare(pending: PendingExternalShare?) {
        runCatching { pending?.streamFileDescriptor?.close() }
    }

    override fun onDestroy() {
        externalShareToken++
        externalShareJob?.cancel()
        val pending = lastExternalShare
        lastExternalShare = null
        closeExternalShare(pending)
        super.onDestroy()
    }

    @Composable
    private fun HandleOnNewIntent(context: Context, navigator: Navigator) {
        LaunchedEffect(Unit) {
            callbackFlow {
                val componentActivity = context as ComponentActivity
                val consumer = Consumer<Intent> { trySend(it) }
                componentActivity.addOnNewIntentListener(consumer)
                awaitClose { componentActivity.removeOnNewIntentListener(consumer) }
            }
                .collectLatest { handleIntentAction(it, navigator) }
        }
    }

    @Composable
    private fun CheckForUpdates() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val dismissedUpdateVersion = remember {
            preferenceStore.getString(Preference.appStateKey("dismissed_app_update_version"), "")
        }
        val dismissedUpdateAt = remember {
            preferenceStore.getLong(Preference.appStateKey("dismissed_app_update_at"), 0L)
        }
        var pendingUpdate by remember { mutableStateOf<GetApplicationRelease.Result.NewUpdate?>(null) }

        // App updates: check whenever the main screen starts so a fresh release is not hidden by
        // the old three-day check cache.
        LaunchedEffect(Unit) {
            if (updaterEnabled && !StandaloneScope.isActive) {
                try {
                    val result = AppUpdateChecker().checkForUpdate(
                        context,
                        forceCheck = true,
                        notify = false,
                    )
                    if (result is GetApplicationRelease.Result.NewUpdate) {
                        val remindIntervalMs = 24L * 60 * 60 * 1000
                        val recentlyDismissed =
                            dismissedUpdateVersion.get() == result.release.version &&
                                System.currentTimeMillis() - dismissedUpdateAt.get() < remindIntervalMs
                        if (!recentlyDismissed) {
                            pendingUpdate = result
                        }
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e)
                }
            }
        }

        pendingUpdate?.let { result ->
            UpdateAvailableDialog(
                versionName = result.release.version,
                changelogInfo = result.release.info,
                onDismissRequest = {
                    dismissedUpdateVersion.set(result.release.version)
                    dismissedUpdateAt.set(System.currentTimeMillis())
                    pendingUpdate = null
                },
                onUpdateNow = {
                    pendingUpdate = null
                    val updateScreen = NewUpdateScreen(
                        versionName = result.release.version,
                        changelogInfo = result.release.info,
                        releaseLink = result.release.releaseLink,
                        downloadLink = result.release.downloadLink,
                    )
                    navigator.push(updateScreen)
                },
            )
        }

        // Extensions updates
        LaunchedEffect(Unit) {
            try {
                AnimeExtensionApi().checkForUpdates(context)
                MangaExtensionApi().checkForUpdates(context)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
            }
        }
    }

    @Composable
    private fun ShowOnboarding() {
        val navigator = LocalNavigator.currentOrThrow

        LaunchedEffect(Unit) {
            if (!preferences.shownOnboardingFlow().get() && navigator.lastItem !is OnboardingScreen) {
                navigator.push(OnboardingScreen())
            }
        }
    }

    /**
     * Sets custom splash screen exit animation on devices prior to Android 12.
     *
     * When custom animation is used, status and navigation bar color will be set to transparent and will be restored
     * after the animation is finished.
     */
    @Suppress("Deprecation")
    private fun setSplashScreenExitAnimation(splashScreen: SplashScreen?) {
        val root = findViewById<View>(android.R.id.content)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && splashScreen != null) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT

            splashScreen.setOnExitAnimationListener { splashProvider ->
                // For some reason the SplashScreen applies (incorrect) Y translation to the iconView
                splashProvider.iconView.translationY = 0F

                val activityAnim = ValueAnimator.ofFloat(1F, 0F).apply {
                    interpolator = LinearOutSlowInInterpolator()
                    duration = SPLASH_EXIT_ANIM_DURATION
                    addUpdateListener { va ->
                        val value = va.animatedValue as Float
                        root.translationY = value * 16.dpToPx
                    }
                }

                val splashAnim = ValueAnimator.ofFloat(1F, 0F).apply {
                    interpolator = FastOutSlowInInterpolator()
                    duration = SPLASH_EXIT_ANIM_DURATION
                    addUpdateListener { va ->
                        val value = va.animatedValue as Float
                        splashProvider.view.alpha = value
                    }
                    doOnEnd {
                        splashProvider.remove()
                    }
                }

                activityAnim.start()
                splashAnim.start()
            }
        }
    }

    private fun handleIntentAction(intent: Intent, navigator: Navigator): Boolean {
        if (intent.action == DeviceSyncNotifier.ACTION_OPEN_DEVICE_SYNC) {
            navigator.popUntilRoot()
            navigator.push(SettingsDeviceSyncScreen)
            ready = true
            return true
        }

        if (intent.action == ACTION_EXTERNAL_SHARE) {
            handleExternalShare(navigator)
            return true
        }

        if (intent.action == ACTION_OPEN_ANIME) {
            val animeId = intent.getLongExtra(Constants.ANIME_EXTRA, -1L)
            if (animeId <= 0L) return false
            val fromCarousel = intent.getBooleanExtra(EXTRA_FROM_CAROUSEL, false)
            navigator.popUntilRoot()
            navigator.push(AnimeScreen(animeId, fromSource = true, fromCarousel = fromCarousel))
            ready = true
            return true
        }

        val notificationId = intent.getIntExtra("notificationId", -1)
        if (notificationId > -1) {
            NotificationReceiver.dismissNotification(
                applicationContext,
                notificationId,
                intent.getIntExtra("groupId", 0),
            )
        }

        val tabToOpen = when (intent.action) {
            Constants.SHORTCUT_ANIMELIB -> HomeScreen.Tab.AnimeLib()
            Constants.SHORTCUT_LIBRARY -> HomeScreen.Tab.Library()
            Constants.SHORTCUT_MANGA -> {
                val idToOpen = intent.extras?.getLong(Constants.MANGA_EXTRA) ?: return false
                navigator.popUntilRoot()
                HomeScreen.Tab.Library(idToOpen)
            }
            Constants.SHORTCUT_ANIME -> {
                val idToOpen = intent.extras?.getLong(Constants.ANIME_EXTRA) ?: return false
                navigator.popUntilRoot()
                HomeScreen.Tab.AnimeLib(idToOpen)
            }
            Constants.SHORTCUT_UPDATES -> HomeScreen.Tab.Updates
            Constants.SHORTCUT_HISTORY -> HomeScreen.Tab.History
            Constants.SHORTCUT_SOURCES -> HomeScreen.Tab.Browse(false)
            Constants.SHORTCUT_ANIMEEXTENSIONS -> HomeScreen.Tab.Browse(true, true)
            Constants.SHORTCUT_EXTENSIONS -> HomeScreen.Tab.Browse(true)
            Constants.SHORTCUT_DOWNLOADS -> {
                navigator.popUntilRoot()
                HomeScreen.Tab.More(toDownloads = true)
            }
            Constants.SHORTCUT_ANIME_DOWNLOADS -> {
                navigator.popUntilRoot()
                HomeScreen.Tab.More(toDownloads = true)
            }
            Intent.ACTION_SEARCH, Intent.ACTION_SEND, "com.google.android.gms.actions.SEARCH_ACTION" -> {
                // If the intent match the "standard" Android search intent
                // or the Google-specific search intent (triggered by saying or typing "search *query* on *Tachiyomi*" in Google Search/Google Assistant)

                // A shared video URL is playback, not a search. Let the player parse and turn it
                // into a history entry; non-video text keeps the old global-search behaviour.
                if (intent.action == Intent.ACTION_SEND &&
                    eu.kanade.tachiyomi.ui.player.external.ExternalPlayback.fromIntent(intent) != null
                ) {
                    startActivity(
                        Intent(intent).setClass(this, PlayerActivity::class.java),
                    )
                    ready = true
                    return true
                }

                // Get the search query provided in extras, and if not null, perform a global search with it.
                val query = intent.getStringExtra(SearchManager.QUERY)
                    ?: intent.getStringExtra(Intent.EXTRA_TEXT)

                if (!query.isNullOrEmpty()) {
                    navigator.popUntilRoot()

                    val screenType = intent.getStringExtra(INTENT_SEARCH_TYPE).orEmpty()
                        .ifBlank { "ANIME" }
                        .let(DeepLinkScreenType::valueOf)

                    when (screenType) {
                        DeepLinkScreenType.MANGA -> {
                            navigator.push(GlobalMangaSearchScreen(query))
                            navigator.push(DeepLinkMangaScreen(query))
                        }
                        DeepLinkScreenType.ANIME -> {
                            navigator.push(GlobalAnimeSearchScreen(query))
                            navigator.push(DeepLinkAnimeScreen(query))
                        }
                    }
                }
                null
            }
            INTENT_SEARCH -> { // Used by extensions (url intent handlers)
                val query = intent.getStringExtra(INTENT_SEARCH_QUERY)
                if (!query.isNullOrEmpty()) {
                    val filter = intent.getStringExtra(INTENT_SEARCH_FILTER)
                    navigator.popUntilRoot()
                    navigator.push(GlobalMangaSearchScreen(query, filter))
                }
                null
            }
            INTENT_ANIMESEARCH -> { // Same as above
                val query = intent.getStringExtra(INTENT_SEARCH_QUERY)
                if (!query.isNullOrEmpty()) {
                    val filter = intent.getStringExtra(INTENT_SEARCH_FILTER)
                    navigator.popUntilRoot()
                    navigator.push(GlobalAnimeSearchScreen(query, filter))
                }
                null
            }
            Intent.ACTION_VIEW -> {
                // Handling opening of backup files
                if (intent.data.toString().endsWith(".tachibk")) {
                    navigator.popUntilRoot()
                    navigator.push(RestoreBackupScreen(intent.data.toString()))
                }
                // Deep link to join a watch party, or to go back to the current one
                else if (intent.scheme == InvitationLink.SCHEME && intent.data?.host == InvitationLink.HOST) {
                    navigator.popUntilRoot()
                    appGraph.watchPartyManager.openInvitation(intent.dataString?.let(InvitationLink::find))
                    navigator.pushOnce(WatchPartyRouteScreen())
                }
                // Deep link to add anime extension repo
                else if (intent.scheme == "aniyomi" && intent.data?.host == "add-repo") {
                    intent.data?.getQueryParameter("url")?.let { repoUrl ->
                        navigator.popUntilRoot()
                        navigator.push(AnimeExtensionReposScreen(repoUrl))
                    }
                } // Deep link to add extension repo
                else if (intent.scheme == "tachiyomi" && intent.data?.host == "add-repo") {
                    intent.data?.getQueryParameter("url")?.let { repoUrl ->
                        navigator.popUntilRoot()
                        navigator.push(MangaExtensionReposScreen(repoUrl))
                    }
                }
                null
            }
            else -> return false
        }

        if (tabToOpen != null) {
            lifecycleScope.launch { HomeScreen.openTab(tabToOpen) }
        }

        ready = true
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        ExternalIntents.externalIntents.animeId?.let {
            outState.putLong(SAVED_STATE_ANIME_KEY, it)
        }
        ExternalIntents.externalIntents.episodeId?.let {
            outState.putLong(SAVED_STATE_EPISODE_KEY, it)
        }
    }

    companion object {
        const val ACTION_EXTERNAL_SHARE = "eu.kanade.tachiyomi.EXTERNAL_SHARE"
        const val ACTION_OPEN_ANIME = "eu.kanade.tachiyomi.OPEN_ANIME_FROM_CAROUSEL"
        const val EXTRA_FROM_CAROUSEL = "from_carousel"
        const val INTENT_SEARCH = "eu.kanade.tachiyomi.SEARCH"
        const val INTENT_ANIMESEARCH = "eu.kanade.tachiyomi.ANIMESEARCH"
        const val INTENT_SEARCH_QUERY = "query"
        const val INTENT_SEARCH_FILTER = "filter"
        const val INTENT_SEARCH_TYPE = "type"

        const val SAVED_STATE_ANIME_KEY = "saved_state_anime_key"
        const val SAVED_STATE_EPISODE_KEY = "saved_state_episode_key"

        private var externalPlayerResult: ActivityResultLauncher<Intent>? = null

        fun openAnimeScreen(context: Context, animeId: Long, fromCarousel: Boolean = false) {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_ANIME
                putExtra(Constants.ANIME_EXTRA, animeId)
                if (fromCarousel) {
                    // Open the real AnimeScreen in its own task so the player task (and its
                    // carousel ViewModel/mpv state) is not cleared. Closing AnimeScreen finishes
                    // that task and returns directly to the exact carousel item being watched.
                    putExtra(EXTRA_FROM_CAROUSEL, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                } else {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            }
            context.startActivity(intent)
        }

        suspend fun startPlayerActivity(
            context: Context,
            animeId: Long,
            episodeId: Long,
            extPlayer: Boolean,
            video: Video? = null,
            hosterIndex: Int = -1,
            videoIndex: Int = -1,
            hosterList: List<Hoster>? = null,
            position: Long? = null,
        ) {
            // A guest of a watch party may only open what the room is watching.
            if (!context.appGraph.watchPartyManager.mayOpen(animeId, episodeId)) {
                Injekt.get<Application>().toast(TLMR.strings.watch_party_only_host_chooses)
                return
            }
            // libmpv is global: the hero must let go before the player creates its instance,
            // otherwise the player can show the hero's previous video. Compose removes the surface
            // first; after that we destroy any remaining instance and give the native teardown a
            // moment before initializing a new one. Doing this while the surface was still attached
            // killed the process on long-press.
            val handoff = Handler(Looper.getMainLooper())
            val releaseThen = { action: () -> Unit ->
                HeroPreviewRegistry.releaseCurrent()
                handoff.postDelayed(action, MPV_HANDOFF_GRACE_MS)
            }
            if (extPlayer) {
                val intent = try {
                    ExternalIntents.newIntent(context, animeId, episodeId, video)
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e)
                    Injekt.get<Application>().toast(e.message)
                    null
                } ?: return
                handoff.postDelayed(
                    { releaseThen { externalPlayerResult?.launch(intent) } },
                    MPV_HANDOFF_DELAY_MS,
                )
            } else {
                val intent = PlayerActivity.newIntent(
                    context,
                    animeId,
                    episodeId,
                    hosterList,
                    hosterIndex,
                    videoIndex,
                    position,
                )
                handoff.postDelayed(
                    { releaseThen { context.startActivity(intent) } },
                    MPV_HANDOFF_DELAY_MS,
                )
            }
        }
    }
}

// Splash screen
private const val SPLASH_MIN_DURATION = 500 // ms
private const val SPLASH_MAX_DURATION = 5000 // ms

/** Time to let the target library tab and entry settle before opening the shared media. */
private const val SHARE_TAB_SETTLE_MS = 250L

/** Time given to the hero's surface to leave the composition before releasing libmpv. */
private const val MPV_HANDOFF_DELAY_MS = 400L

/** Extra grace so the native instance finishes destroying before the player initializes. */
private const val MPV_HANDOFF_GRACE_MS = 250L
private const val SPLASH_EXIT_ANIM_DURATION = 400L // ms
