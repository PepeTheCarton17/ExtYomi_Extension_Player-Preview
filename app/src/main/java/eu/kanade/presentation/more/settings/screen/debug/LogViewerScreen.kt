package eu.kanade.presentation.more.settings.screen.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.AppBarTitle
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.util.CrashLogUtil
import eu.kanade.tachiyomi.util.system.AppLogEntry
import eu.kanade.tachiyomi.util.system.AppLogTail
import eu.kanade.tachiyomi.util.system.FileLogcatLogger
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.plus
import kotlin.time.Duration.Companion.seconds

/**
 * Reads the app's own log file, with filters, search, copy/share and clear. The log is written by
 * [FileLogcatLogger] and redacted before it reaches the file when the setting is enabled.
 */
class LogViewerScreen : Screen() {

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()

        var entries by remember { mutableStateOf<List<AppLogEntry>>(emptyList()) }
        var filter by remember { mutableStateOf(LogViewerFilter.ALL) }
        var query by rememberSaveable { mutableStateOf<String?>(null) }
        var showClearDialog by rememberSaveable { mutableStateOf(false) }

        val tail = remember { AppLogTail({ FileLogcatLogger.logFiles(context) }) }
        LaunchedEffect(tail) {
            while (true) {
                withContext(Dispatchers.IO) { tail.poll() }?.let { entries = it }
                delay(POLL_INTERVAL)
            }
        }
        val visible = remember(entries, filter, query) {
            entries.filter { matchesLogFilter(it, filter, query.orEmpty()) }
        }

        val listState = rememberLazyListState()
        // Follow the newest entry until the user scrolls away from the bottom.
        var followTail by remember { mutableStateOf(true) }
        LaunchedEffect(listState) {
            snapshotFlow { listState.isScrollInProgress }
                .collect { scrolling -> if (!scrolling) followTail = !listState.canScrollForward }
        }
        LaunchedEffect(visible) {
            if (followTail && visible.isNotEmpty() && !listState.isScrollInProgress) {
                listState.scrollToItem(visible.lastIndex)
            }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                SearchToolbar(
                    titleContent = { AppBarTitle(stringResource(MR.strings.pref_log_viewer)) },
                    searchQuery = query,
                    onChangeSearchQuery = { query = it },
                    navigateUp = navigator::pop,
                    placeholderText = stringResource(MR.strings.action_search_hint),
                    actions = {
                        AppBarActions(
                            persistentListOf<AppBar.AppBarAction>(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_copy_to_clipboard),
                                    icon = Icons.Outlined.ContentCopy,
                                    onClick = {
                                        context.copyToClipboard(LOG_CLIP_LABEL, visible.toClipText())
                                    },
                                ),
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_share),
                                    icon = Icons.Outlined.Share,
                                    onClick = {
                                        scope.launch { CrashLogUtil(context).dumpLogs() }
                                    },
                                ),
                                AppBar.Action(
                                    title = stringResource(MR.strings.log_viewer_action_clear),
                                    icon = Icons.Outlined.DeleteSweep,
                                    onClick = { showClearDialog = true },
                                ),
                            ),
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
            floatingActionButton = {
                if (!followTail && visible.isNotEmpty()) {
                    SmallFloatingActionButton(
                        onClick = {
                            followTail = true
                            scope.launch { listState.scrollToItem(visible.lastIndex) }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowDownward,
                            contentDescription = stringResource(MR.strings.log_viewer_scroll_to_bottom),
                        )
                    }
                }
            },
        ) { contentPadding ->
            Column(modifier = Modifier.padding(top = contentPadding.calculateTopPadding())) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(LogViewerFilter.values()) { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(stringResource(option.label)) },
                        )
                    }
                }
                if (visible.isEmpty()) {
                    EmptyScreen(stringRes = MR.strings.log_viewer_empty, modifier = Modifier.fillMaxSize())
                } else {
                    LogEntryList(
                        entries = visible,
                        listState = listState,
                        contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                    )
                }
            }
        }

        if (showClearDialog) {
            AlertDialog(
                onDismissRequest = { showClearDialog = false },
                title = { Text(stringResource(MR.strings.log_viewer_action_clear)) },
                text = { Text(stringResource(MR.strings.log_viewer_clear_confirm)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showClearDialog = false
                            followTail = true
                            scope.launch {
                                withContext(Dispatchers.IO) { FileLogcatLogger.clear(context) }
                                tail.invalidate()
                                entries = emptyList()
                            }
                        },
                    ) {
                        Text(stringResource(MR.strings.action_ok))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showClearDialog = false }) {
                        Text(stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun LogEntryList(
    entries: List<AppLogEntry>,
    listState: LazyListState,
    contentPadding: PaddingValues,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val errorColor = MaterialTheme.colorScheme.error
    val warnColor = if (isDark) WARN_COLOR_DARK else WARN_COLOR_LIGHT
    LazyColumn(
        state = listState,
        contentPadding = contentPadding + PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(entries, key = { it.id }) { entry ->
            SelectionContainer {
                Text(
                    text = entry.text,
                    color = when (entry.priority) {
                        'E', 'A' -> errorColor
                        'W' -> warnColor
                        else -> Color.Unspecified
                    },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                )
            }
        }
    }
}

private val LogViewerFilter.label
    get() = when (this) {
        LogViewerFilter.ALL -> MR.strings.all
        LogViewerFilter.ERRORS -> MR.strings.log_viewer_filter_errors
        LogViewerFilter.DOWNLOADS -> MR.strings.log_viewer_filter_downloads
        LogViewerFilter.CAST -> MR.strings.log_viewer_filter_cast
        LogViewerFilter.PLAYER -> MR.strings.log_viewer_filter_player
        LogViewerFilter.NETWORK -> MR.strings.log_viewer_filter_network
    }

private const val LOG_CLIP_LABEL = "ExtYomi log"
private val POLL_INTERVAL = 1.seconds

// Clipboard data goes through a binder transaction (about 1 MB), so copy at most this many
// characters, keeping the newest entries.
private const val MAX_COPY_CHARS = 200_000

private val WARN_COLOR_LIGHT = Color(0xFFB26A00)
private val WARN_COLOR_DARK = Color(0xFFFFB74D)

private fun List<AppLogEntry>.toClipText(): String {
    val kept = ArrayDeque<String>()
    var length = 0
    for (entry in asReversed()) {
        if (length + entry.text.length + 1 > MAX_COPY_CHARS && kept.isNotEmpty()) break
        kept.addFirst(entry.text)
        length += entry.text.length + 1
    }
    return kept.joinToString("\n")
}
