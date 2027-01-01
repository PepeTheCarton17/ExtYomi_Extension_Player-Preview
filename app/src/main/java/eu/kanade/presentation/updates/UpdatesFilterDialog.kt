package eu.kanade.presentation.updates

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.category.manga.interactor.GetMangaCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.category.novel.interactor.GetNovelCategories
import tachiyomi.domain.updates.service.UpdatesPreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import androidx.compose.runtime.collectAsState as collectFlowAsState

@Composable
fun UpdatesFilterDialog(
    onDismissRequest: () -> Unit,
    preferences: UpdatesPreferences,
    novelOnly: Boolean = false,
) {
    TabbedDialog(
        onDismissRequest = onDismissRequest,
        tabTitles = persistentListOf(
            stringResource(TLMR.strings.updates_more_filters),
            stringResource(MR.strings.categories),
        ),
    ) { page ->
        Column(
            modifier = Modifier
                .padding(vertical = TabbedDialogPaddings.Vertical)
                .verticalScroll(rememberScrollState()),
        ) {
            when (page) {
                0 -> FilterSheet(preferences = preferences)
                1 -> CategoryFilterSheet(preferences = preferences, novelOnly = novelOnly)
            }
        }
    }
}

@Composable
private fun ColumnScope.FilterSheet(
    preferences: UpdatesPreferences,
) {
    val filterBookmarked by preferences.filterBookmarked.collectAsState()
    TriStateItem(
        label = stringResource(MR.strings.action_filter_bookmarked),
        state = filterBookmarked,
        onClick = { preferences.filterBookmarked.getAndSet { it.next() } },
    )

    HorizontalDivider(modifier = Modifier.padding(MaterialTheme.padding.small))

    val filterExcludedScanlators by preferences.filterExcludedScanlators.collectAsState()

    fun toggleScanlatorFilter() = preferences.filterExcludedScanlators.getAndSet { !it }

    Row(
        modifier = Modifier
            .clickable { toggleScanlatorFilter() }
            .fillMaxWidth()
            .padding(horizontal = SettingsItemsPaddings.Horizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(TLMR.strings.action_filter_excluded_scanlators),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )

        Switch(
            checked = filterExcludedScanlators,
            onCheckedChange = { toggleScanlatorFilter() },
        )
    }
}

@Composable
private fun ColumnScope.CategoryFilterSheet(
    preferences: UpdatesPreferences,
    novelOnly: Boolean,
) {
    Text(
        stringResource(TLMR.strings.pref_filter_update_categories_details),
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = SettingsItemsPaddings.Vertical,
            ),
    )

    HorizontalDivider(modifier = Modifier.padding(MaterialTheme.padding.extraSmall))

    val categoriesFlow = remember(novelOnly) {
        if (novelOnly) {
            Injekt.get<GetNovelCategories>().subscribe()
        } else {
            Injekt.get<GetMangaCategories>().subscribe()
        }
    }
    val allCategories by categoriesFlow.collectFlowAsState(initial = emptyList())

    if (allCategories.isEmpty()) {
        // since it includes the system category, this should only happen when loading is required
        LoadingScreen(modifier = Modifier.padding(16.dp))
        return
    }

    val excluded by preferences.filterExcludedCategories.collectAsState()
    val included by preferences.filterIncludedCategories.collectAsState()

    Column {
        allCategories.forEach { category ->
            val state = when (category.id) {
                in included -> TriState.ENABLED_IS
                in excluded -> TriState.ENABLED_NOT
                else -> TriState.DISABLED
            }
            TriStateItem(
                label = category.visualName,
                state = state,
                onClick = { cycleCategory(preferences, category) },
            )
        }
    }
}

private fun cycleCategory(preferences: UpdatesPreferences, category: Category) {
    val included = preferences.filterIncludedCategories.get()
    val excluded = preferences.filterExcludedCategories.get()
    when (category.id) {
        in included -> {
            preferences.filterIncludedCategories.set(included - category.id)
            preferences.filterExcludedCategories.set(excluded + category.id)
        }

        in excluded -> preferences.filterExcludedCategories.set(excluded - category.id)

        else -> preferences.filterIncludedCategories.set(included + category.id)
    }
}
