package eu.kanade.tachiyomi.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.browse.anime.source.browse.BrowseAnimeSourceScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.browse.BrowseMangaSourceScreen
import eu.kanade.tachiyomi.ui.reader.loader.NovelSourceCompat
import eu.kanade.tachiyomi.util.system.LocaleHelper
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.source.manga.service.MangaSourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private data class GenreSourceRow(
    val id: Long,
    val name: String,
    val lang: String,
    val kind: NekoyomiSearchType,
)

/**
 * Entry point for a genre tile. It lists the active sources that advertise the genre; opening a
 * source sends the genre to its own catalogue, which is the existing per-source genre behavior.
 */
class NekoyomiGenreScreen(
    private val genre: String,
    /**
     * Feed model that already discovered which sources advertise each category. When it is not
     * provided the screen keeps its own instance, so the filtered list still works on its own.
     */
    private val sharedFeedModel: StandaloneFeedScreenModel? = null,
) : Screen() {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val sourcePreferences = remember { Injekt.get<SourcePreferences>() }
        val animeSourceManager = remember { Injekt.get<AnimeSourceManager>() }
        val mangaSourceManager = remember { Injekt.get<MangaSourceManager>() }
        val screenModel = sharedFeedModel ?: rememberScreenModel { StandaloneFeedScreenModel() }
        // categorySupport is not part of the UI state, so the latest state is used to re-read it
        // once a refresh has finished instead of filtering with an empty map forever.
        val feedState by screenModel.state.collectAsState()

        val rows = remember(genre, feedState) {
            val supportedIds = screenModel.supportedSourceIds(genre)
            val enabledLanguages = sourcePreferences.enabledLanguages().get()
            val disabledAnime = sourcePreferences.disabledAnimeSources().get()
            val disabledManga = sourcePreferences.disabledMangaSources().get()
            val activeRows = buildList {
                animeSourceManager.getCatalogueSources()
                    .filter { it.lang in enabledLanguages && "${it.id}" !in disabledAnime }
                    .forEach {
                        add(GenreSourceRow(it.id, it.name, it.lang, NekoyomiSearchType.ANIME))
                    }
                mangaSourceManager.getCatalogueSources()
                    .filter { it.lang in enabledLanguages && "${it.id}" !in disabledManga }
                    .forEach {
                        val kind = if (NovelSourceCompat.isNovelSource(it.id)) {
                            NekoyomiSearchType.NOVEL
                        } else {
                            NekoyomiSearchType.MANGA
                        }
                        add(GenreSourceRow(it.id, it.name, it.lang, kind))
                    }
            }
            // Older/no filter data: keep every active source so the screen never becomes unusable.
            val visibleRows = if (supportedIds.isEmpty()) {
                activeRows
            } else {
                activeRows.filter { it.id in supportedIds }
            }
            visibleRows.sortedBy { it.name.lowercase() }
        }

        val sections = listOf(
            NekoyomiSearchType.ANIME to stringResource(AYMR.strings.label_anime),
            NekoyomiSearchType.MANGA to stringResource(AYMR.strings.label_manga),
            NekoyomiSearchType.NOVEL to stringResource(AYMR.strings.label_novel),
        )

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
            if (rows.isEmpty()) {
                Text(
                    text = stringResource(MR.strings.home_feed_no_content),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Scaffold
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                sections.forEach { (kind, label) ->
                    val section = rows.filter { it.kind == kind }
                    if (section.isEmpty()) return@forEach
                    item(key = "header-$kind") {
                        Text(
                            text = label,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(section, key = { "${it.kind}-${it.id}" }) { source ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    when (source.kind) {
                                        NekoyomiSearchType.ANIME -> navigator.push(
                                            BrowseAnimeSourceScreen(
                                                sourceId = source.id,
                                                listingQuery = null,
                                                initialGenre = genre,
                                            ),
                                        )
                                        else -> navigator.push(
                                            BrowseMangaSourceScreen(
                                                sourceId = source.id,
                                                listingQuery = null,
                                                initialGenre = genre,
                                            ),
                                        )
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(source.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = LocaleHelper.getLocalizedDisplayName(source.lang),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    }
                }
            }
        }
    }
}
