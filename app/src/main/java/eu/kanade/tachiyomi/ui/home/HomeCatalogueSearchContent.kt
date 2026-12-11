package eu.kanade.tachiyomi.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.Normalizer

/**
 * Inline catalogue search for the Home. Typing filters the already loaded feed/catalogue with
 * fuzzy matches (no extra network); pressing the keyboard's Search action queries the active
 * feed sources, which is the normal catalogue search.
 */
@Composable
internal fun HomeCatalogueSearchContent(
    screenModel: StandaloneFeedScreenModel,
    query: String,
    onQueryChange: (String?) -> Unit,
    initialKind: String,
    loadedItems: List<StandaloneFeedScreenModel.FeedItem>,
    libraryKeys: Set<String>,
    onItemClick: (StandaloneFeedScreenModel.FeedItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var kind by remember { mutableStateOf(initialKind) }
    var results by remember { mutableStateOf<List<StandaloneFeedScreenModel.FeedItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searchedNetwork by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        delay(150)
        runCatching { focusRequester.requestFocus() }
    }

    // As-you-type: filter the catalogue already on screen. No network on every keystroke.
    LaunchedEffect(query, kind, loadedItems) {
        searchedNetwork = false
        error = null
        loading = false
        results = filterLoaded(loadedItems, query, kind)
    }

    fun submitSearch() {
        if (query.isBlank()) return
        loading = true
        searchedNetwork = true
        error = null
        scope.launch {
            val list = runCatching { screenModel.searchCatalogue(query, kind) }
                .onFailure { error = it.message ?: "No se pudo buscar" }
                .getOrDefault(emptyList())
            results = list
            loading = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onQueryChange(null) }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { onQueryChange(it) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                placeholder = { Text("Buscar en el catálogo") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = null)
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                StandaloneFeedScreenModel.KIND_ANIME to "Anime",
                StandaloneFeedScreenModel.KIND_MANGA to "Manga",
                StandaloneFeedScreenModel.KIND_NOVEL to "Novela",
            ).forEach { (value, label) ->
                FilterChip(
                    selected = kind == value,
                    onClick = { kind = value },
                    label = { Text(label) },
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator()
                error != null -> Text(
                    text = error.orEmpty(),
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                query.isBlank() -> Text(
                    text = "Escribe para buscar en tus extensiones",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                results.isEmpty() -> Text(
                    text = if (searchedNetwork) {
                        "Sin resultados"
                    } else {
                        "Sin coincidencias en lo cargado. Pulsa Buscar para consultar las extensiones."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(120.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = results,
                        key = { "${it.sourceId ?: 0L}:${it.id}:${it.title}" },
                    ) { item ->
                        FeedCard(
                            item = item,
                            isInLibrary = "anime:${item.id}" in libraryKeys ||
                                "manga:${item.id}" in libraryKeys,
                            onClick = { onItemClick(item) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** Filters the already loaded Home catalogue/card lists with fuzzy title matches. */
private fun filterLoaded(
    items: List<StandaloneFeedScreenModel.FeedItem>,
    query: String,
    kind: String,
): List<StandaloneFeedScreenModel.FeedItem> {
    if (query.isBlank()) return emptyList()
    return items
        .asSequence()
        .filter { it.matchesKind(kind) }
        .filter { fuzzyMatches(it.title, query) }
        .distinctBy { "${it.sourceId ?: 0L}:${it.id}:${it.title}" }
        .take(60)
        .toList()
}

private fun StandaloneFeedScreenModel.FeedItem.matchesKind(kind: String): Boolean = when (kind) {
    StandaloneFeedScreenModel.KIND_ANIME -> isAnime || sourceKind == StandaloneFeedScreenModel.KIND_ANIME
    StandaloneFeedScreenModel.KIND_NOVEL -> sourceKind == StandaloneFeedScreenModel.KIND_NOVEL
    else ->
        !isAnime &&
            sourceKind != StandaloneFeedScreenModel.KIND_ANIME &&
            sourceKind != StandaloneFeedScreenModel.KIND_NOVEL
}

/**
 * Forgiving match: direct substring or an ordered character subsequence, so "golku" finds "Goku"
 * and "goku" finds "Dragon Ball Goku". Diacritics/case are folded first.
 */
private fun fuzzyMatches(title: String, query: String): Boolean {
    val text = fold(title)
    val needle = fold(query)
    if (needle.isEmpty()) return true
    if (text.contains(needle)) return true
    var index = 0
    for (character in text) {
        if (character == needle[index]) {
            index++
            if (index == needle.length) return true
        }
    }
    return false
}

private fun fold(value: String): String =
    Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .trim()
