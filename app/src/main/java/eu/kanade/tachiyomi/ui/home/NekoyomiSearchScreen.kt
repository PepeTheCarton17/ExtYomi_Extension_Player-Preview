package eu.kanade.tachiyomi.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.browse.anime.source.browse.BrowseAnimeSourceScreen
import eu.kanade.tachiyomi.ui.browse.anime.source.globalsearch.AnimeSourceFilter
import eu.kanade.tachiyomi.ui.browse.anime.source.globalsearch.GlobalAnimeSearchScreenModel
import eu.kanade.tachiyomi.ui.browse.manga.source.browse.BrowseMangaSourceScreen
import eu.kanade.tachiyomi.ui.browse.manga.source.globalsearch.GlobalMangaSearchScreenModel
import eu.kanade.tachiyomi.ui.browse.manga.source.globalsearch.MangaSourceFilter
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.entries.manga.MangaScreen
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import eu.kanade.presentation.browse.anime.GlobalSearchContent as AnimeGlobalSearchContent
import eu.kanade.presentation.browse.manga.GlobalSearchContent as MangaGlobalSearchContent

enum class NekoyomiSearchType {
    ANIME,
    MANGA,
    NOVEL,
}

/**
 * Feed-owned search surface: one catalogue, three content kinds and the same source filters as
 * the global search. Results stay grouped by source, which is the existing social contract.
 */
class NekoyomiSearchScreen(
    private val initialType: NekoyomiSearchType = NekoyomiSearchType.ANIME,
    private val initialQuery: String = "",
) : Screen() {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val animeModel = this.rememberScreenModel("nekoyomi-search-anime") {
            GlobalAnimeSearchScreenModel()
        }
        val mangaModel = this.rememberScreenModel("nekoyomi-search-manga") {
            GlobalMangaSearchScreenModel()
        }
        val novelModel = this.rememberScreenModel("nekoyomi-search-novel") {
            GlobalMangaSearchScreenModel(novelOnly = true)
        }

        val animeState by animeModel.state.collectAsState()
        val mangaState by mangaModel.state.collectAsState()
        val novelState by novelModel.state.collectAsState()

        var type by remember { mutableStateOf(initialType) }
        var query by remember { mutableStateOf(initialQuery) }

        val activeState = when (type) {
            NekoyomiSearchType.ANIME -> animeState
            NekoyomiSearchType.MANGA -> mangaState
            NekoyomiSearchType.NOVEL -> novelState
        }

        fun runSearch() {
            when (type) {
                NekoyomiSearchType.ANIME -> {
                    animeModel.updateSearchQuery(query)
                    animeModel.search()
                }
                NekoyomiSearchType.MANGA -> {
                    mangaModel.updateSearchQuery(query)
                    mangaModel.search()
                }
                NekoyomiSearchType.NOVEL -> {
                    novelModel.updateSearchQuery(query)
                    novelModel.search()
                }
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(MR.strings.home_feed_search_title)) },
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    singleLine = true,
                    placeholder = { Text(stringResource(MR.strings.action_search_hint)) },
                    trailingIcon = {
                        IconButton(onClick = { runSearch() }) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = stringResource(MR.strings.action_search),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                )

                NekoyomiSearchTypeTabs(
                    selected = type,
                    onSelect = {
                        type = it
                        query = when (it) {
                            NekoyomiSearchType.ANIME -> animeState.searchQuery.orEmpty()
                            NekoyomiSearchType.MANGA -> mangaState.searchQuery.orEmpty()
                            NekoyomiSearchType.NOVEL -> novelState.searchQuery.orEmpty()
                        }
                    },
                )

                NekoyomiSearchFilters(
                    type = type,
                    animeSelected = animeState.sourceFilter == AnimeSourceFilter.PinnedOnly,
                    mangaSelected = mangaState.sourceFilter == MangaSourceFilter.PinnedOnly,
                    novelSelected = novelState.sourceFilter == MangaSourceFilter.PinnedOnly,
                    animeResultsOnly = animeState.onlyShowHasResults,
                    mangaResultsOnly = mangaState.onlyShowHasResults,
                    novelResultsOnly = novelState.onlyShowHasResults,
                    onAnimeFilter = animeModel::setSourceFilter,
                    onMangaFilter = mangaModel::setSourceFilter,
                    onNovelFilter = novelModel::setSourceFilter,
                    onAnimeResultsOnly = animeModel::toggleFilterResults,
                    onMangaResultsOnly = mangaModel::toggleFilterResults,
                    onNovelResultsOnly = novelModel::toggleFilterResults,
                )

                Box(Modifier.weight(1f)) {
                    when (type) {
                        NekoyomiSearchType.ANIME -> {
                            val allowed = uiPreferences.homeFeedDisabledSources(
                                StandaloneFeedScreenModel.KIND_ANIME,
                            ).get()
                            AnimeGlobalSearchContent(
                                items = animeState.filteredItems.filterKeys { "${it.id}" !in allowed },
                                contentPadding = PaddingValues(bottom = 24.dp),
                                getAnime = { animeModel.getAnime(it) },
                                onClickSource = { source ->
                                    navigator.push(BrowseAnimeSourceScreen(source.id, animeState.searchQuery))
                                },
                                onClickItem = { navigator.push(AnimeScreen(it.id, true)) },
                                onLongClickItem = { navigator.push(AnimeScreen(it.id, true)) },
                            )
                        }
                        NekoyomiSearchType.MANGA -> {
                            val allowed = uiPreferences.homeFeedDisabledSources(
                                StandaloneFeedScreenModel.KIND_MANGA,
                            ).get()
                            MangaGlobalSearchContent(
                                items = mangaState.filteredItems.filterKeys { "${it.id}" !in allowed },
                                contentPadding = PaddingValues(bottom = 24.dp),
                                getManga = { mangaModel.getManga(it) },
                                onClickSource = { source ->
                                    navigator.push(BrowseMangaSourceScreen(source.id, mangaState.searchQuery))
                                },
                                onClickItem = { navigator.push(MangaScreen(it.id, true)) },
                                onLongClickItem = { navigator.push(MangaScreen(it.id, true)) },
                            )
                        }
                        NekoyomiSearchType.NOVEL -> {
                            val allowed = uiPreferences.homeFeedDisabledSources(
                                StandaloneFeedScreenModel.KIND_NOVEL,
                            ).get()
                            MangaGlobalSearchContent(
                                items = novelState.filteredItems.filterKeys { "${it.id}" !in allowed },
                                contentPadding = PaddingValues(bottom = 24.dp),
                                getManga = { novelModel.getManga(it) },
                                onClickSource = { source ->
                                    navigator.push(BrowseMangaSourceScreen(source.id, novelState.searchQuery))
                                },
                                onClickItem = { navigator.push(MangaScreen(it.id, true)) },
                                onLongClickItem = { navigator.push(MangaScreen(it.id, true)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NekoyomiSearchTypeTabs(
    selected: NekoyomiSearchType,
    onSelect: (NekoyomiSearchType) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NekoyomiSearchType.entries.forEach { type ->
            val active = type == selected
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(type) },
            ) {
                Text(
                    text = stringResource(
                        when (type) {
                            NekoyomiSearchType.ANIME -> AYMR.strings.label_anime
                            NekoyomiSearchType.MANGA -> AYMR.strings.label_manga
                            NekoyomiSearchType.NOVEL -> AYMR.strings.label_novel
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(if (active) 0.42f else 0f)
                        .height(2.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun NekoyomiSearchFilters(
    type: NekoyomiSearchType,
    animeSelected: Boolean,
    mangaSelected: Boolean,
    novelSelected: Boolean,
    animeResultsOnly: Boolean,
    mangaResultsOnly: Boolean,
    novelResultsOnly: Boolean,
    onAnimeFilter: (AnimeSourceFilter) -> Unit,
    onMangaFilter: (MangaSourceFilter) -> Unit,
    onNovelFilter: (MangaSourceFilter) -> Unit,
    onAnimeResultsOnly: () -> Unit,
    onMangaResultsOnly: () -> Unit,
    onNovelResultsOnly: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (type) {
            NekoyomiSearchType.ANIME -> {
                FilterChip(
                    selected = animeSelected,
                    onClick = { onAnimeFilter(AnimeSourceFilter.PinnedOnly) },
                    label = { Text(stringResource(MR.strings.home_feed_search_anchored)) },
                )
                FilterChip(
                    selected = !animeSelected,
                    onClick = { onAnimeFilter(AnimeSourceFilter.All) },
                    label = { Text(stringResource(MR.strings.home_feed_search_all)) },
                )
                FilterChip(
                    selected = animeResultsOnly,
                    onClick = onAnimeResultsOnly,
                    label = { Text(stringResource(MR.strings.home_feed_search_with_results)) },
                )
            }
            NekoyomiSearchType.MANGA -> {
                FilterChip(
                    selected = mangaSelected,
                    onClick = { onMangaFilter(MangaSourceFilter.PinnedOnly) },
                    label = { Text(stringResource(MR.strings.home_feed_search_anchored)) },
                )
                FilterChip(
                    selected = !mangaSelected,
                    onClick = { onMangaFilter(MangaSourceFilter.All) },
                    label = { Text(stringResource(MR.strings.home_feed_search_all)) },
                )
                FilterChip(
                    selected = mangaResultsOnly,
                    onClick = onMangaResultsOnly,
                    label = { Text(stringResource(MR.strings.home_feed_search_with_results)) },
                )
            }
            NekoyomiSearchType.NOVEL -> {
                FilterChip(
                    selected = novelSelected,
                    onClick = { onNovelFilter(MangaSourceFilter.PinnedOnly) },
                    label = { Text(stringResource(MR.strings.home_feed_search_anchored)) },
                )
                FilterChip(
                    selected = !novelSelected,
                    onClick = { onNovelFilter(MangaSourceFilter.All) },
                    label = { Text(stringResource(MR.strings.home_feed_search_all)) },
                )
                FilterChip(
                    selected = novelResultsOnly,
                    onClick = onNovelResultsOnly,
                    label = { Text(stringResource(MR.strings.home_feed_search_with_results)) },
                )
            }
        }
    }
}
