package eu.kanade.tachiyomi.ui.browse.manga.extension

import android.app.Application
import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.extension.ExtensionRepoOrigin
import eu.kanade.domain.extension.manga.interactor.GetMangaExtensionsByType
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.components.SEARCH_DEBOUNCE_MILLIS
import eu.kanade.tachiyomi.extension.InstallStep
import eu.kanade.tachiyomi.extension.manga.MangaExtensionManager
import eu.kanade.tachiyomi.extension.manga.model.MangaExtension
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.LocaleHelper
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.domain.extensionrepo.manga.interactor.GetMangaExtensionRepo
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.seconds

class MangaExtensionsScreenModel(
    basePreferences: BasePreferences = Injekt.get(),
    private val extensionManager: MangaExtensionManager = Injekt.get(),
    private val getExtensions: GetMangaExtensionsByType = Injekt.get(),
    private val getExtensionRepo: GetMangaExtensionRepo = Injekt.get(),
    private val sourcePreferences: SourcePreferences = Injekt.get(),
    // Filters which extensions this screen shows by package name. Used to split manga vs novel
    // extensions (novels are manga extensions in the tsundoku/NovelSourcery format).
    private val packageFilter: (String) -> Boolean = { true },
) : StateScreenModel<MangaExtensionsScreenModel.State>(State()) {

    private val context: Application = Injekt.get()
    private val downloadTokens = AtomicLong(0)
    private val currentDownloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    private var updateAllJob: Job? = null

    init {
        val extensionMapper: (
            Map<String, DownloadProgress>,
            Map<String, String>,
            Set<String>,
        ) -> ((MangaExtension) -> MangaExtensionUiModel.Item) = { downloads, repos, hiddenRepos ->
            { extension ->
                val repoUrl = when (extension) {
                    is MangaExtension.Available -> extension.repoUrl
                    is MangaExtension.Installed -> extension.repoUrl
                    is MangaExtension.Untrusted -> null
                }
                MangaExtensionUiModel.Item(
                    extension = extension,
                    installStep = downloads[extension.pkgName]?.step ?: InstallStep.Idle,
                    repoName = ExtensionRepoOrigin.visibleLabel(repoUrl, repos, hiddenRepos),
                )
            }
        }
        val queryFilter: (String) -> ((MangaExtension) -> Boolean) = { query ->
            filter@{ extension ->
                if (query.isEmpty()) return@filter true
                query.split(",").any { _input ->
                    val input = _input.trim()
                    if (input.isEmpty()) return@any false
                    when (extension) {
                        is MangaExtension.Available -> {
                            extension.sources.any {
                                it.name.contains(input, ignoreCase = true) ||
                                    it.baseUrl.contains(input, ignoreCase = true) ||
                                    it.id == input.toLongOrNull()
                            } ||
                                extension.name.contains(input, ignoreCase = true)
                        }
                        is MangaExtension.Installed -> {
                            extension.sources.any {
                                it.name.contains(input, ignoreCase = true) ||
                                    it.id == input.toLongOrNull() ||
                                    if (it is HttpSource) {
                                        it.baseUrl.contains(
                                            input,
                                            ignoreCase = true,
                                        )
                                    } else {
                                        false
                                    }
                            } ||
                                extension.name.contains(input, ignoreCase = true)
                        }
                        is MangaExtension.Untrusted -> extension.name.contains(
                            input,
                            ignoreCase = true,
                        )
                    }
                }
            }
        }

        screenModelScope.launchIO {
            combine(
                state.map { it.searchQuery }.distinctUntilChanged().debounce(SEARCH_DEBOUNCE_MILLIS),
                currentDownloads,
                getExtensions.subscribe(),
                getExtensionRepo.subscribeAll(),
                sourcePreferences.hiddenExtensionRepos().changes(),
            ) { query, downloads, (_updates, _installed, _available, _untrusted), repos, hiddenRepos ->
                val searchQuery = query ?: ""
                val reposMap = repos.associate { it.baseUrl to (it.shortName ?: it.name) }
                val hiddenRepoKeys = ExtensionRepoOrigin.normalizedHiddenRepos(hiddenRepos)

                val itemsGroups: ItemGroups = mutableMapOf()

                // The badge counts only this tab's pending updates. The shared manga-extension
                // counter includes novel extensions too, which made the Novel tab show Manga's number.
                val pendingUpdates = _updates.filter { packageFilter(it.pkgName) }
                val updates = pendingUpdates.filter(queryFilter(searchQuery)).map(
                    extensionMapper(downloads, reposMap, hiddenRepoKeys),
                )
                if (updates.isNotEmpty()) {
                    itemsGroups[MangaExtensionUiModel.Header.Resource(MR.strings.ext_updates_pending)] = updates
                }

                val installed = _installed.filter { packageFilter(it.pkgName) }.filter(queryFilter(searchQuery)).map(
                    extensionMapper(downloads, reposMap, hiddenRepoKeys),
                )
                val untrusted = _untrusted.filter { packageFilter(it.pkgName) }.filter(queryFilter(searchQuery)).map(
                    extensionMapper(downloads, reposMap, hiddenRepoKeys),
                )
                if (installed.isNotEmpty() || untrusted.isNotEmpty()) {
                    itemsGroups[MangaExtensionUiModel.Header.Resource(MR.strings.ext_installed)] = installed + untrusted
                }

                val languagesWithExtensions = _available
                    .filter { packageFilter(it.pkgName) }
                    .filter(queryFilter(searchQuery))
                    .groupBy { it.lang }
                    .toSortedMap(LocaleHelper.comparator)
                    .map { (lang, exts) ->
                        MangaExtensionUiModel.Header.Text(
                            LocaleHelper.getSourceDisplayName(lang, context),
                        ) to exts.map(extensionMapper(downloads, reposMap, hiddenRepoKeys))
                    }

                if (languagesWithExtensions.isNotEmpty()) {
                    itemsGroups.putAll(languagesWithExtensions)
                }

                itemsGroups to pendingUpdates.size
            }
                .collectLatest { (groups, updateCount) ->
                    mutableState.update { state ->
                        state.copy(
                            isLoading = false,
                            items = groups,
                            updates = updateCount,
                        )
                    }
                }
        }

        screenModelScope.launchIO { findAvailableExtensions() }

        basePreferences.extensionInstaller().changes()
            .onEach { mutableState.update { state -> state.copy(installer = it) } }
            .launchIn(screenModelScope)
    }

    fun search(query: String?) {
        mutableState.update {
            it.copy(searchQuery = query)
        }
    }

    fun updateAllExtensions() {
        if (updateAllJob?.isActive == true) return
        updateAllJob = screenModelScope.launchIO {
            try {
                val extensions = state.value.items.values.flatten()
                    .map { it.extension }
                    .filterIsInstance<MangaExtension.Installed>()
                    .filter { it.hasUpdate }
                    .distinctBy { it.pkgName }
                for (extension in extensions) {
                    if (currentDownloads.value[extension.pkgName]?.step?.isCompleted() == false) {
                        continue
                    }
                    if (extensionManager.installedExtensionsWithUpdate().none { it.pkgName == extension.pkgName }) {
                        continue
                    }
                    // Install one at a time: launching every update at once made the system prompts
                    // and per-package state fight each other, and a stuck one blocked the rest.
                    extensionManager.updateExtension(extension).collectToInstallUpdate(extension)
                }
            } finally {
                updateAllJob = null
            }
        }
    }

    fun installExtension(extension: MangaExtension.Available) {
        screenModelScope.launchIO {
            extensionManager.installExtension(extension).collectToInstallUpdate(extension)
        }
    }

    fun updateExtension(extension: MangaExtension.Installed) {
        screenModelScope.launchIO {
            extensionManager.updateExtension(extension).collectToInstallUpdate(extension)
        }
    }

    fun cancelInstallUpdateExtension(extension: MangaExtension) {
        extensionManager.cancelInstallUpdateExtension(extension)
        // Clear the row immediately; the installer also emits a terminal step for the flow.
        currentDownloads.update { it - extension.pkgName }
    }

    private suspend fun Flow<InstallStep>.collectToInstallUpdate(extension: MangaExtension) {
        val pkgName = extension.pkgName
        val token = downloadTokens.incrementAndGet()
        var lastStep = InstallStep.Idle
        try {
            this
                .onEach { installStep ->
                    lastStep = installStep
                    addDownloadState(pkgName, token, installStep)
                }
                .collect()
        } finally {
            removeDownloadState(pkgName, token)
            if (lastStep == InstallStep.Error) {
                withContext(NonCancellable) {
                    withUIContext { context.toast(MR.strings.ext_install_failed) }
                }
            }
        }
    }

    private fun addDownloadState(pkgName: String, token: Long, installStep: InstallStep) {
        currentDownloads.update { downloads ->
            val existing = downloads[pkgName]
            if (existing != null && existing.token > token) {
                downloads
            } else {
                downloads + (pkgName to DownloadProgress(token, installStep))
            }
        }
    }

    private fun removeDownloadState(pkgName: String, token: Long) {
        currentDownloads.update { downloads ->
            if (downloads[pkgName]?.token == token) downloads - pkgName else downloads
        }
    }

    fun uninstallExtension(extension: MangaExtension) {
        extensionManager.uninstallExtension(extension)
    }

    fun findAvailableExtensions() {
        screenModelScope.launchIO {
            mutableState.update { it.copy(isRefreshing = true) }

            extensionManager.findAvailableExtensions()

            // Fake slower refresh so it doesn't seem like it's not doing anything
            delay(1.seconds)

            mutableState.update { it.copy(isRefreshing = false) }
        }
    }

    fun trustExtension(extension: MangaExtension.Untrusted) {
        screenModelScope.launch {
            extensionManager.trust(extension)
        }
    }

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val items: ItemGroups = mutableMapOf(),
        val updates: Int = 0,
        val installer: BasePreferences.ExtensionInstaller? = null,
        val searchQuery: String? = null,
    ) {
        val isEmpty = items.isEmpty()
    }
}

typealias ItemGroups = MutableMap<MangaExtensionUiModel.Header, List<MangaExtensionUiModel.Item>>

private data class DownloadProgress(val token: Long, val step: InstallStep)

object MangaExtensionUiModel {
    sealed interface Header {
        data class Resource(val textRes: StringResource) : Header
        data class Text(val text: String) : Header
    }

    data class Item(
        val extension: MangaExtension,
        val installStep: InstallStep,
        val repoName: String? = null,
    )
}
