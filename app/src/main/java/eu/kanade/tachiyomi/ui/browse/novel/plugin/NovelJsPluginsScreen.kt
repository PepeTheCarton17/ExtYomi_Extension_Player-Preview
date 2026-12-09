package eu.kanade.tachiyomi.ui.browse.novel.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.browse.BaseBrowseItem
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.util.rememberResourceBitmapPainter
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginDescriptor
import eu.kanade.tachiyomi.util.system.LocaleHelper
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.collectLatest
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen

/**
 * Lists LNReader-compatible JavaScript novel plugins: installed ones (enable/disable/uninstall) and
 * the ones available in the configured repositories (install/update).
 */
class NovelJsPluginsScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val screenModel = rememberScreenModel { NovelJsPluginsScreenModel() }
        val state by screenModel.state.collectAsState()

        LaunchedEffect(Unit) {
            screenModel.events.collectLatest { message ->
                context.toast(message)
            }
        }

        NovelJsPluginsContent(
            state = state,
            onSearch = screenModel::search,
            onRefresh = screenModel::refresh,
            onInstall = screenModel::install,
            onUpdate = screenModel::update,
            onUninstall = screenModel::uninstall,
            onToggleEnabled = screenModel::setEnabled,
            hasUpdate = screenModel::hasUpdate,
            isEnabled = screenModel::isEnabled,
            navigateUp = navigator::pop,
        )
    }
}

@Composable
private fun NovelJsPluginsContent(
    state: NovelJsPluginsScreenModel.State,
    onSearch: (String) -> Unit,
    onRefresh: () -> Unit,
    onInstall: (NovelPluginDescriptor) -> Unit,
    onUpdate: (NovelPluginDescriptor) -> Unit,
    onUninstall: (InstalledNovelPlugin) -> Unit,
    onToggleEnabled: (InstalledNovelPlugin, Boolean) -> Unit,
    hasUpdate: (NovelPluginDescriptor) -> Boolean,
    isEnabled: (String) -> Boolean,
    navigateUp: () -> Unit,
) {
    var searchActive by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            Column {
                SearchToolbar(
                    searchQuery = if (searchActive) state.query else null,
                    onChangeSearchQuery = { query ->
                        if (query == null) {
                            searchActive = false
                            onSearch("")
                        } else {
                            searchActive = true
                            onSearch(query)
                        }
                    },
                    titleContent = { Text(text = stringResource(AYMR.strings.novel_js_plugins)) },
                    navigateUp = navigateUp,
                    actions = {
                        IconButton(onClick = onRefresh) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(AYMR.strings.novel_js_plugin_refresh),
                            )
                        }
                    },
                )
                if (state.catalog.refreshing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
    ) { contentPadding ->
        val installed = state.installed()
        val available = state.available()
        when {
            state.loading && state.catalog.repositories.isEmpty() -> {
                LoadingScreen(Modifier.padding(contentPadding))
            }
            state.catalog.repositories.isEmpty() && installed.isEmpty() -> {
                EmptyScreen(
                    stringRes = AYMR.strings.novel_js_plugin_no_repos,
                    modifier = Modifier.padding(contentPadding),
                )
            }
            state.catalog.refreshing && installed.isEmpty() && available.isEmpty() -> {
                LoadingScreen(Modifier.padding(contentPadding))
            }
            installed.isEmpty() && available.isEmpty() -> {
                EmptyScreen(
                    stringRes = if (state.query.isBlank()) MR.strings.empty_screen else MR.strings.no_results_found,
                    modifier = Modifier.padding(contentPadding),
                )
            }
            else -> {
                PluginList(
                    installed = installed,
                    available = available,
                    state = state,
                    contentPadding = contentPadding,
                    origins = state.catalog.availableOrigins,
                    errors = state.catalog.errors,
                    onInstall = onInstall,
                    onUpdate = onUpdate,
                    onUninstall = onUninstall,
                    onToggleEnabled = onToggleEnabled,
                    hasUpdate = hasUpdate,
                    isEnabled = isEnabled,
                )
            }
        }
    }
}

@Composable
private fun PluginList(
    installed: List<InstalledNovelPlugin>,
    available: List<NovelPluginDescriptor>,
    state: NovelJsPluginsScreenModel.State,
    contentPadding: PaddingValues,
    origins: Map<String, String>,
    errors: Map<String, Throwable>,
    onInstall: (NovelPluginDescriptor) -> Unit,
    onUpdate: (NovelPluginDescriptor) -> Unit,
    onUninstall: (InstalledNovelPlugin) -> Unit,
    onToggleEnabled: (InstalledNovelPlugin, Boolean) -> Unit,
    hasUpdate: (NovelPluginDescriptor) -> Boolean,
    isEnabled: (String) -> Boolean,
) {
    val context = LocalContext.current
    LazyColumn(
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (errors.isNotEmpty()) {
            item(key = "load-errors") {
                LoadErrors(errors)
            }
        }
        if (installed.isNotEmpty()) {
            item(key = "installed-header") {
                SectionHeader(stringResource(AYMR.strings.novel_js_plugins_installed))
            }
            items(installed, key = { "installed-${it.descriptor.id}" }) { plugin ->
                InstalledPluginRow(
                    plugin = plugin,
                    working = plugin.descriptor.id in state.working,
                    enabled = isEnabled(plugin.descriptor.id),
                    update = hasUpdate(plugin.descriptor),
                    error = state.catalog.sourceErrors[plugin.descriptor.id],
                    onUpdate = { onUpdate(plugin.descriptor) },
                    onUninstall = { onUninstall(plugin) },
                    onToggleEnabled = { onToggleEnabled(plugin, it) },
                )
            }
        }

        if (available.isNotEmpty()) {
            item(key = "available-header") {
                SectionHeader(stringResource(AYMR.strings.novel_js_plugins_available))
            }
            val groups = available.groupBy { it.normalizedLanguage() }.toSortedMap()
            groups.forEach { (language, plugins) ->
                item(key = "language-$language") {
                    LanguageHeader(
                        text = if (language == "all") {
                            stringResource(MR.strings.all)
                        } else {
                            LocaleHelper.getSourceDisplayName(language, context)
                        },
                    )
                }
                items(plugins, key = { "available-${it.id}" }) { descriptor ->
                    AvailablePluginRow(
                        descriptor = descriptor,
                        repositoryUrl = origins[descriptor.id],
                        working = descriptor.id in state.working,
                        onInstall = { onInstall(descriptor) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadErrors(errors: Map<String, Throwable>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(AYMR.strings.novel_js_plugin_error),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.error,
        )
        errors.entries.take(3).forEach { (url, error) ->
            val message = error.message
                ?.lineSequence()
                ?.firstOrNull()
                ?.take(160)
                ?.takeIf(String::isNotBlank)
                ?: error.javaClass.simpleName.orEmpty()
            Text(
                text = stringResource(
                    AYMR.strings.novel_js_plugin_repo_error_detail,
                    repoLabel(url),
                    message,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun repoLabel(url: String): String = repositoryLabel(url)

private fun repositoryLabel(url: String): String {
    val withoutScheme = url.substringAfter("://").trimEnd('/')
    val host = withoutScheme.substringBefore('/')
    val segments = withoutScheme.substringAfter('/', "").split('/').filter { it.isNotBlank() }
    return when {
        host.contains("githubusercontent.com") || host.contains("github.com") ->
            segments.take(2).joinToString("/").ifBlank { host }
        host.contains("jsdelivr") ->
            segments.drop(1).take(2).joinToString("/").ifBlank { segments.firstOrNull() ?: host }
        else -> host
    }
}

@Composable
internal fun NovelPluginsExtensionsSection(
    state: NovelJsPluginsScreenModel.State,
    searchQuery: String,
    enabledLanguages: Set<String>,
    onInstall: (NovelPluginDescriptor) -> Unit,
    onUpdate: (NovelPluginDescriptor) -> Unit,
    onUninstall: (InstalledNovelPlugin) -> Unit,
    onToggleEnabled: (InstalledNovelPlugin, Boolean) -> Unit,
    hasUpdate: (NovelPluginDescriptor) -> Boolean,
    isEnabled: (String) -> Boolean,
) {
    val filtered = state.copy(query = searchQuery)
    val installed = filtered.installed()
    val available = filtered.available().filter { descriptor ->
        val language = descriptor.normalizedLanguage()
        language == "all" || language in enabledLanguages
    }
    if (installed.isEmpty() && available.isEmpty()) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        SectionHeader(stringResource(AYMR.strings.novel_js_plugins))
        installed.forEach { plugin ->
            InstalledPluginRow(
                plugin = plugin,
                working = plugin.descriptor.id in state.working,
                enabled = isEnabled(plugin.descriptor.id),
                update = hasUpdate(plugin.descriptor),
                error = state.catalog.sourceErrors[plugin.descriptor.id],
                onUpdate = { onUpdate(plugin.descriptor) },
                onUninstall = { onUninstall(plugin) },
                onToggleEnabled = { onToggleEnabled(plugin, it) },
            )
        }
        if (available.isNotEmpty()) {
            Text(
                text = stringResource(AYMR.strings.novel_js_plugins_available),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = MaterialTheme.padding.medium,
                    vertical = MaterialTheme.padding.small,
                ),
            )
            available.forEach { descriptor ->
                AvailablePluginRow(
                    descriptor = descriptor,
                    repositoryUrl = state.catalog.availableOrigins[descriptor.id],
                    working = descriptor.id in state.working,
                    onInstall = { onInstall(descriptor) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(
            horizontal = MaterialTheme.padding.medium,
            vertical = MaterialTheme.padding.small,
        ),
    )
}

@Composable
private fun LanguageHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
    )
}

@Composable
private fun InstalledPluginRow(
    plugin: InstalledNovelPlugin,
    working: Boolean,
    enabled: Boolean,
    update: Boolean,
    error: Throwable?,
    onUpdate: () -> Unit,
    onUninstall: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val descriptor = plugin.descriptor
    BaseBrowseItem(
        icon = { PluginIcon(descriptor, plugin.repositoryUrl) },
        content = {
            Column(modifier = Modifier.weight(1f)) {
                PluginContent(
                    descriptor = descriptor,
                    repositoryUrl = plugin.repositoryUrl,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        text = stringResource(
                            AYMR.strings.novel_js_plugin_load_failed,
                            error.message?.lineSequence()?.firstOrNull()?.take(160)
                                ?: error.javaClass.simpleName.orEmpty(),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        action = {
            if (working) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = enabled, onCheckedChange = onToggleEnabled)
                    if (update) {
                        TextButton(onClick = onUpdate) {
                            Text(text = stringResource(AYMR.strings.novel_js_plugin_update))
                        }
                    }
                    TextButton(onClick = onUninstall) {
                        Text(text = stringResource(AYMR.strings.novel_js_plugin_uninstall))
                    }
                }
            }
        },
    )
}

@Composable
private fun AvailablePluginRow(
    descriptor: NovelPluginDescriptor,
    repositoryUrl: String?,
    working: Boolean,
    onInstall: () -> Unit,
) {
    BaseBrowseItem(
        icon = { PluginIcon(descriptor, repositoryUrl) },
        content = {
            PluginContent(
                descriptor = descriptor,
                repositoryUrl = repositoryUrl,
                modifier = Modifier.weight(1f),
            )
        },
        action = {
            if (working) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                TextButton(onClick = onInstall) {
                    Text(text = stringResource(AYMR.strings.novel_js_plugin_install))
                }
            }
        },
    )
}

@Composable
private fun PluginIcon(descriptor: NovelPluginDescriptor, repositoryUrl: String?) {
    val iconUrl = (
        repositoryUrl?.let { descriptor.resolvedIconUrl(it) }
            ?: descriptor.iconUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        ).orEmpty()
    Box(
        modifier = Modifier.size(40.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (iconUrl.isNotBlank()) {
            AsyncImage(
                model = iconUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                placeholder = ColorPainter(Color(0x1F888888)),
                error = rememberResourceBitmapPainter(id = R.drawable.cover_error),
                modifier = Modifier
                    .size(40.dp)
                    .clip(MaterialTheme.shapes.extraSmall),
            )
        } else {
            Icon(imageVector = Icons.Outlined.Code, contentDescription = null)
        }
    }
}

@Composable
private fun PluginContent(
    descriptor: NovelPluginDescriptor,
    repositoryUrl: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(start = MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Text(
            text = descriptor.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = descriptor.lang.uppercase(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = descriptor.version,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            repositoryUrl?.let { url ->
                Text(
                    text = repositoryLabel(url),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
