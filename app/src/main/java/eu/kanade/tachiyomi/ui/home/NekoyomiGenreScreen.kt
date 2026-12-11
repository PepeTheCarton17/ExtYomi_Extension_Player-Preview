package eu.kanade.tachiyomi.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Genre tile destination: searches the active feed sources with the same extension filters as the
 * feed category rows and shows the matching catalogue as a vertical grid. There is deliberately no
 * list/full-screen toggle here; on large screens the adaptive grid is the vertical system.
 */
class NekoyomiGenreScreen(
    private val genre: String,
    private val sharedFeedModel: StandaloneFeedScreenModel? = null,
) : Screen() {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val screenModel = sharedFeedModel ?: rememberScreenModel { StandaloneFeedScreenModel() }
        val state by screenModel.state.collectAsState()
        val scope = rememberCoroutineScope()
        var items by remember(genre) {
            mutableStateOf<List<StandaloneFeedScreenModel.FeedItem>>(emptyList())
        }
        var loading by remember(genre) { mutableStateOf(true) }

        LaunchedEffect(genre) {
            loading = true
            items = runCatching { screenModel.loadGenreFeed(genre) }.getOrDefault(emptyList())
            loading = false
        }

        fun open(item: StandaloneFeedScreenModel.FeedItem) {
            val localId = item.localId
            val isAnime = item.isAnime || item.sourceKind == StandaloneFeedScreenModel.KIND_ANIME
            if (localId != null) {
                navigator.push(if (isAnime) AnimeScreen(localId) else MangaScreen(localId))
                return
            }
            scope.launch {
                val resolved = runCatching { screenModel.resolveFeedEntry(item) }.getOrNull() ?: return@launch
                navigator.push(if (resolved.isAnime) AnimeScreen(resolved.id) else MangaScreen(resolved.id))
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(genre) },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(MR.strings.action_back),
                            )
                        }
                    },
                )
            },
        ) { padding ->
            when {
                loading -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                items.isEmpty() -> Text(
                    text = stringResource(MR.strings.home_feed_no_content),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(120.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = items,
                        key = { "${it.sourceId ?: 0L}:${it.id}:${it.title}" },
                    ) { item ->
                        FeedCard(
                            item = item,
                            isInLibrary = "anime:${item.id}" in state.libraryKeys ||
                                "manga:${item.id}" in state.libraryKeys,
                            onClick = { open(item) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
