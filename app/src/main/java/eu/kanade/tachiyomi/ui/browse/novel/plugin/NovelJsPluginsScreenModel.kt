package eu.kanade.tachiyomi.ui.browse.novel.plugin

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginCatalog
import eu.kanade.tachiyomi.novelplugin.NovelPluginDescriptor
import eu.kanade.tachiyomi.novelplugin.NovelPluginManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.aniyomi.AYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Catalogue + installed list for LNReader-compatible JavaScript novel plugins.
 *
 * Installing, updating and uninstalling is delegated to [NovelPluginManager]; this model only
 * tracks the transient per-plugin spinner and the search query.
 */
class NovelJsPluginsScreenModel(
    private val pluginManager: NovelPluginManager = Injekt.get(),
) : StateScreenModel<NovelJsPluginsScreenModel.State>(State()) {

    private val _events: Channel<StringResource> = Channel(Int.MAX_VALUE)
    val events = _events.receiveAsFlow()

    data class State(
        val query: String = "",
        val catalog: NovelPluginCatalog = NovelPluginCatalog(),
        val loading: Boolean = true,
        val working: Set<String> = emptySet(),
    ) {
        val installedIds: Set<String> get() = catalog.installed.mapTo(mutableSetOf()) { it.descriptor.id }

        fun matches(descriptor: NovelPluginDescriptor): Boolean {
            val needle = query.trim()
            if (needle.isEmpty()) return true
            return descriptor.name.contains(needle, ignoreCase = true) ||
                descriptor.id.contains(needle, ignoreCase = true) ||
                descriptor.lang.contains(needle, ignoreCase = true) ||
                descriptor.site.contains(needle, ignoreCase = true)
        }

        fun installed(): List<InstalledNovelPlugin> =
            catalog.installed.filter { matches(it.descriptor) }

        fun available(): List<NovelPluginDescriptor> =
            catalog.available.filter { it.id !in installedIds && matches(it) }
    }

    init {
        screenModelScope.launchIO {
            pluginManager.catalog.collectLatest { catalog ->
                mutableState.update { it.copy(catalog = catalog, loading = false) }
            }
        }
        // Opening the catalogue is the user's intent to see plugins; fetch once when the manager
        // has no cached list yet (for example right after adding a repo or on first launch).
        screenModelScope.launchIO {
            if (pluginManager.catalog.value.available.isEmpty()) {
                runCatching { pluginManager.refresh() }
                    .onFailure { _events.send(AYMR.strings.novel_js_plugin_error) }
            }
        }
    }

    fun search(query: String) {
        mutableState.update { it.copy(query = query) }
    }

    fun refresh() {
        screenModelScope.launchIO {
            runCatching { pluginManager.refresh() }
                .onFailure { _events.send(AYMR.strings.novel_js_plugin_error) }
        }
    }

    fun install(descriptor: NovelPluginDescriptor) {
        run(descriptor.id) {
            pluginManager.install(descriptor.id)
        }
    }

    fun update(descriptor: NovelPluginDescriptor) {
        run(descriptor.id) {
            pluginManager.install(descriptor.id)
        }
    }

    fun uninstall(plugin: InstalledNovelPlugin) {
        run(plugin.descriptor.id) {
            pluginManager.uninstall(plugin.descriptor.id)
        }
    }

    fun setEnabled(plugin: InstalledNovelPlugin, enabled: Boolean) {
        run(plugin.descriptor.id) {
            pluginManager.setEnabled(plugin.descriptor.id, enabled)
        }
    }

    fun hasUpdate(descriptor: NovelPluginDescriptor): Boolean = pluginManager.hasUpdate(descriptor.id)

    fun isEnabled(pluginId: String): Boolean = pluginManager.isEnabled(pluginId)

    private fun run(pluginId: String, block: suspend () -> Unit) {
        screenModelScope.launchIO {
            mutableState.update { it.copy(working = it.working + pluginId) }
            runCatching { block() }
                .onFailure { _events.send(AYMR.strings.novel_js_plugin_error) }
            mutableState.update { it.copy(working = it.working - pluginId) }
        }
    }
}
