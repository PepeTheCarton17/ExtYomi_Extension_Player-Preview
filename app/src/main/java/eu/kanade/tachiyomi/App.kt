package eu.kanade.tachiyomi

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.util.DebugLogger
import dev.mihon.injekt.patchInjekt
import eu.kanade.domain.DomainModule
import eu.kanade.domain.SYDomainModule
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.setAppCompatDelegateThemeMode
import eu.kanade.tachiyomi.crash.CrashActivity
import eu.kanade.tachiyomi.crash.CrashContext
import eu.kanade.tachiyomi.crash.GlobalExceptionHandler
import eu.kanade.tachiyomi.data.coil.AnimeCoverKeyer
import eu.kanade.tachiyomi.data.coil.AnimeImageFetcher
import eu.kanade.tachiyomi.data.coil.AnimeKeyer
import eu.kanade.tachiyomi.data.coil.BufferedSourceFetcher
import eu.kanade.tachiyomi.data.coil.ImageDecoder
import eu.kanade.tachiyomi.data.coil.MangaCoverFetcher
import eu.kanade.tachiyomi.data.coil.MangaCoverKeyer
import eu.kanade.tachiyomi.data.coil.MangaKeyer
import eu.kanade.tachiyomi.data.coil.TachiyomiImageDecoder
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.data.sync.SyncDataJob
import eu.kanade.tachiyomi.di.AppModule
import eu.kanade.tachiyomi.di.PreferenceModule
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.ui.base.delegate.SecureActivityDelegate
import eu.kanade.tachiyomi.ui.main.AppIconManager
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncBackgroundScheduler
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncEngine
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncSettings
import eu.kanade.tachiyomi.util.devicesync.DeviceSyncStore
import eu.kanade.tachiyomi.util.devicesync.normalizeRepoUrl
import eu.kanade.tachiyomi.util.standalone.sync.StandaloneAutoSync
import eu.kanade.tachiyomi.util.system.CompositeLogcatLogger
import eu.kanade.tachiyomi.util.system.ConditionalLogcatLogger
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.FileLogcatLogger
import eu.kanade.tachiyomi.util.system.GLUtil
import eu.kanade.tachiyomi.util.system.RedactingLogcatLogger
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.animatorDurationScale
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.networkStateFlow
import eu.kanade.tachiyomi.util.system.notify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import logcat.AndroidLogcatLogger
import logcat.LogPriority
import logcat.LogcatLogger
import mihon.core.migration.Migrator
import mihon.core.migration.migrations.migrations
import mihon.domain.extensionrepo.anime.repository.AnimeExtensionRepoRepository
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import org.conscrypt.Conscrypt
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.anime.interactor.GetAnimeCategories
import tachiyomi.domain.category.anime.repository.AnimeCategoryRepository
import tachiyomi.domain.category.manga.interactor.GetMangaCategories
import tachiyomi.domain.category.manga.repository.MangaCategoryRepository
import tachiyomi.domain.category.model.CategoryUpdate
import tachiyomi.domain.category.novel.interactor.GetNovelCategories
import tachiyomi.domain.entries.anime.interactor.GetLibraryAnime
import tachiyomi.domain.entries.anime.repository.AnimeRepository
import tachiyomi.domain.entries.manga.interactor.GetLibraryManga
import tachiyomi.domain.entries.manga.interactor.GetNovelLibraryManga
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.history.anime.repository.AnimeHistoryRepository
import tachiyomi.domain.history.manga.repository.MangaHistoryRepository
import tachiyomi.domain.items.chapter.repository.ChapterRepository
import tachiyomi.domain.items.episode.repository.EpisodeRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.widget.entries.anime.AnimeWidgetManager
import tachiyomi.presentation.widget.entries.manga.MangaWidgetManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.security.Security
import java.util.Date

class App : Application(), DefaultLifecycleObserver, SingletonImageLoader.Factory {

    private val basePreferences: BasePreferences by injectLazy()
    private val networkPreferences: NetworkPreferences by injectLazy()
    private val libraryPreferences: LibraryPreferences by injectLazy()
    private val animeCategoryRepository: AnimeCategoryRepository by injectLazy()
    private val mangaCategoryRepository: MangaCategoryRepository by injectLazy()
    private val animeHistoryRepository: AnimeHistoryRepository by injectLazy()
    private val mangaHistoryRepository: MangaHistoryRepository by injectLazy()

    private val disableIncognitoReceiver = DisableIncognitoReceiver()

    private var syncTriggersArmed = false

    @SuppressLint("LaunchActivityFromNotification")
    override fun onCreate() {
        super<Application>.onCreate()
        patchInjekt()

        GlobalExceptionHandler.initialize(applicationContext, CrashActivity::class.java)
        registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) {
                    CrashContext.recordActivity(activity)
                }

                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )

        // TLS 1.3 support for Android < 10
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Security.insertProviderAt(Conscrypt.newProvider(), 1)
        }

        // Avoid potential crashes
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val process = getProcessName()
            if (packageName != process) WebView.setDataDirectorySuffix(process)
        }

        Injekt.importModule(PreferenceModule(this))
        Injekt.importModule(AppModule(this))
        Injekt.importModule(DomainModule())
        // SY -->
        Injekt.importModule(SYDomainModule())
        // SY <--

        // CrashActivity runs in its own ":error_handler" process. Running the sync, WorkManager and
        // migration startup there crash-looped the crash screen (WorkManager is not initialized in
        // that process), so a failure looked like the app closing instead of showing the panel.
        if (isCrashHandlerProcess()) return

        // Generated standalone apps carry their single-extension config as an asset.
        StandaloneScope.initializeFromAssets(this)

        // Keep the launcher icon alias in sync with the saved preference, so a chosen icon that was
        // removed in an update falls back to an enabled one instead of leaving no launcher entry.
        AppIconManager.apply(this, Injekt.get<UiPreferences>().appIcon().get())

        setupNotificationChannels()

        clearOldHistory()

        ProcessLifecycleOwner.get().lifecycle.addObserver(this)

        val scope = ProcessLifecycleOwner.get().lifecycleScope

        // Keep the periodic cloud sync in sync with the stored interval, including after a restore
        // or an app update that happened while the job did not exist.
        scope.launchIO { SyncDataJob.setupTask(this@App) }

        // Fallback only: real changes are pushed immediately by observeStandaloneChanges below.
        scope.launchIO {
            while (isActive) {
                delay(30_000L)
                StandaloneAutoSync.runIfEnabled(this@App)
            }
        }
        observeStandaloneChanges(scope)
        observeRepoChanges(scope)
        observeDeviceSyncPreferenceChanges(scope)

        // Restore a paired session at process start: derive the key, restart the transport and
        // keep polling the relay/mailboxes even if the user never opens the sync settings screen.
        scope.launchIO {
            // A process can be started by WorkManager while the app is closed: restore state and
            // credentials, but do not start the 2 s/3 s loops here. onStart() starts them only when
            // the user actually opens the app.
            DeviceSyncEngine.init(this@App, startLoops = false)
            // A process started only for WorkManager must not reset the idle window: force is
            // reserved for an actual onStart(), i.e. the user opening the app.
            DeviceSyncBackgroundScheduler.rescheduleIfEnabled(this@App, force = false)
        }

        // Coming back from a power-off often changes the Wi-Fi network and the local address. A
        // cancelled WorkManager chain has no pending work for the system to wake up, so re-arm it
        // on connectivity changes instead of waiting for the user to open the app.
        scope.launchIO {
            networkStateFlow()
                .map { network ->
                    val wifiOnly = DeviceSyncStore(this@App).loadConfig().wifiOnly
                    network.isConnected && (!wifiOnly || network.isUnmetered)
                }
                .distinctUntilChanged()
                .collect { usable ->
                    // Only the usable -> usable transition matters; a flapping validated flag must
                    // not keep resetting the idle window every few seconds.
                    if (usable) {
                        DeviceSyncBackgroundScheduler.rescheduleIfEnabled(this@App, force = true)
                    }
                }
        }

        // Show notification to disable Incognito Mode when it's enabled
        basePreferences.incognitoMode().changes()
            .onEach { enabled ->
                if (enabled) {
                    disableIncognitoReceiver.register()
                    notify(
                        Notifications.ID_INCOGNITO_MODE,
                        Notifications.CHANNEL_INCOGNITO_MODE,
                    ) {
                        setContentTitle(stringResource(MR.strings.pref_incognito_mode))
                        setContentText(stringResource(MR.strings.notification_incognito_text))
                        setSmallIcon(R.drawable.ic_glasses_24dp)
                        setOngoing(true)

                        val pendingIntent = PendingIntent.getBroadcast(
                            this@App,
                            0,
                            // Must be an EXPLICIT intent (package set): Android 14+ won't deliver an
                            // implicit broadcast to our RECEIVER_NOT_EXPORTED receiver, so tapping the
                            // notification did nothing. Use the real app id (getPackageName() is
                            // spoofed for WebView), so the disable-incognito receiver actually fires.
                            Intent(ACTION_DISABLE_INCOGNITO_MODE).setPackage(BuildConfig.APPLICATION_ID),
                            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
                        )
                        setContentIntent(pendingIntent)
                        // Explicit button so it's obvious the notification turns incognito off on tap.
                        addAction(
                            R.drawable.ic_glasses_24dp,
                            stringResource(MR.strings.action_disable),
                            pendingIntent,
                        )
                    }
                } else {
                    disableIncognitoReceiver.unregister()
                    cancelNotification(Notifications.ID_INCOGNITO_MODE)
                }
            }
            .launchIn(ProcessLifecycleOwner.get().lifecycleScope)

        basePreferences.hardwareBitmapThreshold().let { preference ->
            if (!preference.isSet()) preference.set(GLUtil.DEVICE_TEXTURE_LIMIT)
        }

        basePreferences.hardwareBitmapThreshold().changes()
            .onEach { ImageUtil.hardwareBitmapThreshold = it }
            .launchIn(scope)

        setAppCompatDelegateThemeMode(Injekt.get<UiPreferences>().themeMode().get())

        // Updates widget update
        with(MangaWidgetManager(Injekt.get(), Injekt.get())) {
            init(ProcessLifecycleOwner.get().lifecycleScope)
        }

        with(AnimeWidgetManager(Injekt.get(), Injekt.get())) {
            init(ProcessLifecycleOwner.get().lifecycleScope)
        }

        if (!LogcatLogger.isInstalled) {
            val minLogPriority = when {
                networkPreferences.verboseLogging().get() -> LogPriority.VERBOSE
                BuildConfig.DEBUG -> LogPriority.DEBUG
                else -> LogPriority.INFO
            }
            LogcatLogger.install(
                CompositeLogcatLogger(
                    listOf(
                        RedactingLogcatLogger(
                            AndroidLogcatLogger(minLogPriority),
                            { networkPreferences.redactSensitiveHeaders().get() },
                        ),
                        ConditionalLogcatLogger(
                            delegate = RedactingLogcatLogger(
                                FileLogcatLogger(FileLogcatLogger.currentFile(this), minLogPriority),
                                { networkPreferences.redactSensitiveHeaders().get() },
                            ),
                            enabled = { !basePreferences.incognitoMode().get() },
                        ),
                    ),
                ),
            )
        }

        initializeMigrator()
    }

    /**
     * Library and category changes are the events that matter for standalone sync. Watching the
     * flows avoids waiting for the next foreground or fallback tick; each flow's first emission is
     * the baseline and is dropped so opening the app does not trigger a sync by itself.
     */
    private fun observeStandaloneChanges(scope: CoroutineScope) {
        fun animeRelevant() = !StandaloneScope.isActive ||
            StandaloneScope.appliesTo(StandaloneScope.KIND_ANIME)

        fun mangaRelevant(kind: String) = !StandaloneScope.isActive ||
            StandaloneScope.appliesTo(kind)

        fun inScope(source: Long) = StandaloneScope.sourceId < 0 ||
            StandaloneScope.sourceId == source

        scope.launchIO {
            Injekt.get<GetLibraryAnime>().subscribe()
                .map { items ->
                    if (!animeRelevant()) return@map ""
                    items.asSequence()
                        .filter { inScope(it.anime.source) }
                        .map {
                            "${it.id}|${it.category}|${it.anime.source}|${it.anime.url}|" +
                                "${it.anime.title}|${it.anime.thumbnailUrl}|${it.anime.favorite}|" +
                                "${it.anime.status}|${it.anime.lastUpdate}|${it.anime.dateAdded}|" +
                                "${it.totalCount}|${it.seenCount}|${it.bookmarkCount}|" +
                                "${it.fillermarkCount}|${it.timesWatched}|${it.lastSeen}|" +
                                "${it.latestUpload}|${it.episodeFetchedAt}"
                        }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    StandaloneAutoSync.request(this@App)
                    DeviceSyncEngine.requestLocalChange(this@App)
                }
        }

        scope.launchIO {
            Injekt.get<GetLibraryManga>().subscribe()
                .map { items ->
                    if (!mangaRelevant(StandaloneScope.KIND_MANGA)) return@map ""
                    items.asSequence()
                        .filter { inScope(it.manga.source) }
                        .map {
                            "${it.id}|${it.category}|${it.manga.source}|${it.manga.url}|" +
                                "${it.manga.title}|${it.manga.thumbnailUrl}|${it.manga.favorite}|" +
                                "${it.manga.status}|${it.manga.lastUpdate}|${it.manga.dateAdded}|" +
                                "${it.totalChapters}|${it.readCount}|${it.bookmarkCount}|" +
                                "${it.timesRead}|${it.lastRead}|${it.latestUpload}|${it.chapterFetchedAt}"
                        }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    StandaloneAutoSync.request(this@App)
                    DeviceSyncEngine.requestLocalChange(this@App)
                }
        }

        scope.launchIO {
            Injekt.get<GetNovelLibraryManga>().subscribe()
                .map { items ->
                    if (!mangaRelevant(StandaloneScope.KIND_NOVEL)) return@map ""
                    items.asSequence()
                        .filter { inScope(it.manga.source) }
                        .map {
                            "${it.id}|${it.category}|${it.manga.source}|${it.manga.url}|" +
                                "${it.manga.title}|${it.manga.thumbnailUrl}|${it.manga.favorite}|" +
                                "${it.manga.status}|${it.manga.lastUpdate}|${it.manga.dateAdded}|" +
                                "${it.totalChapters}|${it.readCount}|${it.bookmarkCount}|" +
                                "${it.timesRead}|${it.lastRead}|${it.latestUpload}|${it.chapterFetchedAt}"
                        }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    StandaloneAutoSync.request(this@App)
                    DeviceSyncEngine.requestLocalChange(this@App)
                }
        }

        scope.launchIO {
            Injekt.get<GetAnimeCategories>().subscribe()
                .map { categories ->
                    if (!animeRelevant()) return@map ""
                    categories.asSequence()
                        .map { "${it.id}|${it.name}|${it.order}|${it.hidden}" }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    StandaloneAutoSync.request(this@App)
                    DeviceSyncEngine.requestLocalChange(this@App)
                }
        }

        scope.launchIO {
            Injekt.get<GetMangaCategories>().subscribe()
                .map { categories ->
                    if (!mangaRelevant(StandaloneScope.KIND_MANGA)) return@map ""
                    categories.asSequence()
                        .map { "${it.id}|${it.name}|${it.order}|${it.hidden}" }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    StandaloneAutoSync.request(this@App)
                    DeviceSyncEngine.requestLocalChange(this@App)
                }
        }

        scope.launchIO {
            Injekt.get<GetNovelCategories>().subscribe()
                .map { categories ->
                    if (!mangaRelevant(StandaloneScope.KIND_NOVEL)) return@map ""
                    categories.asSequence()
                        .map { "${it.id}|${it.name}|${it.order}|${it.hidden}" }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    StandaloneAutoSync.request(this@App)
                    DeviceSyncEngine.requestLocalChange(this@App)
                }
        }

        // Toggling auto-hide on an already hidden folder writes no category row, so without these
        // observers the privacy change would never reach the other device.
        scope.launchIO {
            libraryPreferences.autoHideAnimeCategories().changes()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
        scope.launchIO {
            libraryPreferences.autoHideMangaCategories().changes()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }

        // History deletion/reset affects synced readAt/history state even when the library
        // aggregates above do not change. Any history write invalidates the signal; the engine
        // fingerprints the real rows and only enqueues entries whose state actually changed.
        scope.launchIO {
            animeHistoryRepository.getSyncChangeSignal()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
        scope.launchIO {
            mangaHistoryRepository.getSyncChangeSignal()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }

        // Every synced chapter field (position, marks, counters, metadata) lives in these tables.
        // The query is only a constant-time write signal; the engine fingerprints real state.
        scope.launchIO {
            Injekt.get<EpisodeRepository>().getSyncChangeSignal()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
        scope.launchIO {
            Injekt.get<ChapterRepository>().getSyncChangeSignal()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }

        // Watched/read entries outside the library also travel in the sync snapshot, but the
        // library flows above do not include them, so their metadata edits need their own trigger.
        scope.launchIO {
            Injekt.get<AnimeRepository>().getWatchedAnimeNotInLibraryAsFlow()
                .map { items ->
                    if (!animeRelevant()) return@map ""
                    items.asSequence()
                        .filter { inScope(it.source) }
                        .map {
                            "${it.source}|${it.url}|${it.title}|${it.thumbnailUrl}|" +
                                "${it.favorite}|${it.status}|${it.lastUpdate}|${it.dateAdded}"
                        }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
        scope.launchIO {
            Injekt.get<MangaRepository>().getReadMangaNotInLibraryAsFlow()
                .map { items ->
                    items.asSequence()
                        .filter { inScope(it.source) }
                        .filter {
                            if (it.isNovel) {
                                mangaRelevant(StandaloneScope.KIND_NOVEL)
                            } else {
                                mangaRelevant(StandaloneScope.KIND_MANGA)
                            }
                        }
                        .map {
                            "${it.source}|${it.url}|${it.title}|${it.thumbnailUrl}|" +
                                "${it.favorite}|${it.status}|${it.lastUpdate}|${it.dateAdded}|${it.isNovel}"
                        }
                        .sorted()
                        .joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
    }

    /**
     * Repos under Ajustes → Explorar used to be invisible to device-sync. The first emission is
     * the baseline and is dropped, so opening the app does not invent a repo edit.
     */
    private fun observeRepoChanges(scope: CoroutineScope) {
        scope.launchIO {
            Injekt.get<AnimeExtensionRepoRepository>().subscribeAll()
                .map { repos ->
                    repos.map { normalizeRepoUrl(it.baseUrl) }.sorted().joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
        scope.launchIO {
            Injekt.get<MangaExtensionRepoRepository>().subscribeAll()
                .map { repos ->
                    repos.map { normalizeRepoUrl(it.baseUrl) }.sorted().joinToString(";")
                }
                .distinctUntilChanged()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
        scope.launchIO {
            Injekt.get<SourcePreferences>().novelExtensionRepos().changes()
                .map { urls -> urls.map(::normalizeRepoUrl).sorted().joinToString(";") }
                .distinctUntilChanged()
                .drop(1)
                .collect { DeviceSyncEngine.requestLocalChange(this@App) }
        }
    }

    /**
     * Library view/filter preferences are written straight to SharedPreferences, so no library
     * flow changes when the user picks a different sort, filter or privacy option. Forward the
     * keys that participate in device sync; the engine compares their encoded values.
     */
    private fun observeDeviceSyncPreferenceChanges(scope: CoroutineScope) {
        scope.launchIO {
            val preferences = PreferenceManager.getDefaultSharedPreferences(this@App)
            callbackFlow {
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == null || DeviceSyncSettings.canSync(key, includeDeviceSettings = true)) {
                        trySend(Unit)
                    }
                }
                preferences.registerOnSharedPreferenceChangeListener(listener)
                awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
            }.collect {
                DeviceSyncEngine.requestLocalChange(this@App)
            }
        }
    }

    /**
     * True when this process instance is the crash screen's own ":error_handler" process. API 26/27
     * don't expose [getProcessName], so fall back to the running-process list.
     */
    private fun isCrashHandlerProcess(): Boolean {
        val process = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            runCatching {
                val pid = android.os.Process.myPid()
                (getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager)
                    ?.runningAppProcesses
                    ?.firstOrNull { it.pid == pid }
                    ?.processName
            }.getOrNull()
        }
        return process?.endsWith(":error_handler") == true
    }

    private fun initializeMigrator() {
        val preferenceStore = Injekt.get<PreferenceStore>()
        val preference = preferenceStore.getInt(Preference.appStateKey("last_version_code"), 0)
        logcat { "Migration from ${preference.get()} to ${BuildConfig.VERSION_CODE}" }
        Migrator.initialize(
            old = preference.get(),
            new = BuildConfig.VERSION_CODE,
            migrations = migrations,
            onMigrationComplete = {
                logcat { "Updating last version to ${BuildConfig.VERSION_CODE}" }
                preference.set(BuildConfig.VERSION_CODE)
            },
        )
    }

    override fun newImageLoader(context: Context): ImageLoader {
        return ImageLoader.Builder(this).apply {
            val callFactoryLazy = lazy { Injekt.get<NetworkHelper>().client }
            components {
                // NetworkFetcher.Factory
                add(OkHttpNetworkFetcherFactory(callFactoryLazy::value))
                // Decoder.Factory
                add(TachiyomiImageDecoder.Factory())
                add(ImageDecoder.Factory())
                // Fetcher.Factory
                add(BufferedSourceFetcher.Factory())
                add(MangaCoverFetcher.MangaFactory(callFactoryLazy))
                add(MangaCoverFetcher.MangaCoverFactory(callFactoryLazy))
                add(AnimeImageFetcher.AnimeFactory(callFactoryLazy))
                add(AnimeImageFetcher.AnimeCoverFactory(callFactoryLazy))
                // Keyer
                add(AnimeKeyer())
                add(MangaKeyer())
                add(AnimeCoverKeyer())
                add(MangaCoverKeyer())
            }

            crossfade((300 * this@App.animatorDurationScale).toInt())
            allowRgb565(DeviceUtil.isLowRamDevice(this@App))
            if (networkPreferences.verboseLogging().get()) logger(DebugLogger())

            // Coil spawns a new thread for every image load by default
            fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(8))
            decoderCoroutineContext(Dispatchers.IO.limitedParallelism(3))
        }
            .build()
    }

    override fun onStart(owner: LifecycleOwner) {
        SecureActivityDelegate.onApplicationStart()
        DeviceSyncEngine.setForeground(true)

        val syncPreferences = Injekt.get<SyncPreferences>()
        val syncTriggers = syncPreferences.getSyncTriggerOptions()
        val shouldTriggerSync = if (!syncTriggersArmed) {
            syncTriggersArmed = true
            syncTriggers.syncOnAppStart
        } else {
            syncTriggers.syncOnAppResume
        }
        if (shouldTriggerSync && syncPreferences.isSyncEnabled()) {
            ProcessLifecycleOwner.get().lifecycleScope.launchIO { SyncDataJob.startNow(this@App) }
        }

        ProcessLifecycleOwner.get().lifecycleScope.launchIO {
            StandaloneAutoSync.runIfEnabled(this@App)
            // Opening the app resumes a paused background chain and restarts the foreground loops.
            DeviceSyncEngine.init(this@App)
            DeviceSyncBackgroundScheduler.rescheduleIfEnabled(this@App, force = true)
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        SecureActivityDelegate.onApplicationStopped()
        DeviceSyncEngine.setForeground(false)
        // A cached process must not keep polling after the user leaves the app. Hand off to the
        // worker first and with zero delay: with the opt-in on the chain must continue immediately,
        // not three seconds later (or never, if the old chain had already hit its idle timeout).
        // With the opt-in off this cancels the chain and nothing restarts until the app is opened.
        ProcessLifecycleOwner.get().lifecycleScope.launchIO {
            DeviceSyncBackgroundScheduler.rescheduleIfEnabled(this@App, immediate = true)
            // Keep the encrypted link, mailbox and an unfinished pairing alive across screen-off.
            // Only the fast foreground pumps are cancelled; a quiet link still expires on its own.
            DeviceSyncEngine.pauseForBackground()
        }
        reHideAutoHiddenCategories()
    }

    /**
     * Re-hides the categories the user marked as "private" whenever the app goes to the background,
     * so a category that was temporarily revealed is hidden again next time the app is opened.
     */
    private fun reHideAutoHiddenCategories() {
        val animeIds = libraryPreferences.autoHideAnimeCategories().get().mapNotNull(String::toLongOrNull)
        val mangaIds = libraryPreferences.autoHideMangaCategories().get().mapNotNull(String::toLongOrNull)
        if (animeIds.isEmpty() && mangaIds.isEmpty()) return
        // Run synchronously: launching an async IO coroutine here is racy because the process can be
        // killed right after onStop before the write commits (that's the "sometimes doesn't work").
        // It's only a few category rows, so the brief main-thread block on backgrounding is fine.
        runBlocking {
            if (animeIds.isNotEmpty()) {
                animeCategoryRepository.updatePartialAnimeCategories(
                    animeIds.map { CategoryUpdate(id = it, hidden = true) },
                )
            }
            if (mangaIds.isNotEmpty()) {
                mangaCategoryRepository.updatePartialMangaCategories(
                    mangaIds.map { CategoryUpdate(id = it, hidden = true) },
                )
            }
        }
    }

    /**
     * On startup, deletes reading/watching history entries older than the user-chosen retention
     * period (0 = keep forever). Runs off the main thread; failures are non-fatal.
     */
    private fun clearOldHistory() {
        val days = libraryPreferences.autoClearHistoryPeriod().get()
        if (days <= 0) return
        ProcessLifecycleOwner.get().lifecycleScope.launchIO {
            val threshold = Date(System.currentTimeMillis() - days.toLong() * MILLIS_IN_A_DAY)
            animeHistoryRepository.deleteAnimeHistoryBefore(threshold)
            mangaHistoryRepository.deleteMangaHistoryBefore(threshold)
        }
    }

    override fun getPackageName(): String {
        try {
            // Override the value passed as X-Requested-With in WebView requests
            val stackTrace = Looper.getMainLooper().thread.stackTrace
            val isChromiumCall = stackTrace.any { trace ->
                trace.className.equals("org.chromium.base.BuildInfo", ignoreCase = true) &&
                    setOf("getAll", "getPackageName", "<init>").any { trace.methodName.equals(it, ignoreCase = true) }
            }

            if (isChromiumCall) return WebViewUtil.spoofedPackageName(applicationContext)
        } catch (_: Exception) {
        }

        return super.getPackageName()
    }

    private fun setupNotificationChannels() {
        try {
            Notifications.createChannels(this)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to modify notification channels" }
        }
    }

    private inner class DisableIncognitoReceiver : BroadcastReceiver() {
        private var registered = false

        override fun onReceive(context: Context, intent: Intent) {
            basePreferences.incognitoMode().set(false)
        }

        fun register() {
            if (!registered) {
                ContextCompat.registerReceiver(
                    this@App,
                    this,
                    IntentFilter(ACTION_DISABLE_INCOGNITO_MODE),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                registered = true
            }
        }

        fun unregister() {
            if (registered) {
                unregisterReceiver(this)
                registered = false
            }
        }
    }
}

private const val ACTION_DISABLE_INCOGNITO_MODE = "tachi.action.DISABLE_INCOGNITO_MODE"

private const val MILLIS_IN_A_DAY = 86_400_000L
