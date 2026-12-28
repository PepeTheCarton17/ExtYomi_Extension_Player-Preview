package eu.kanade.presentation.more.settings.screen.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.NavTab
import eu.kanade.domain.ui.model.resolveDefaultExploreSection
import eu.kanade.domain.ui.model.visibleExploreSections
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Lets the user reorder the visible Explore sections (drag) and choose which one opens by default.
 * Hidden sections are managed from [ExploreSectionsScreen] and do not show up here.
 */
class ExploreNavigationScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val showHomePref = uiPreferences.exploreShowNewHome()
        val showAppsPref = uiPreferences.exploreShowStandaloneApps()
        val hiddenPref = uiPreferences.exploreHiddenSections()
        val orderPref = uiPreferences.exploreOrder()
        val defaultPref = uiPreferences.exploreDefaultSection()
        val showNewHome by showHomePref.collectAsState()
        val showStandaloneApps by showAppsPref.collectAsState()
        val hiddenSections by hiddenPref.collectAsState()
        val savedOrder by orderPref.collectAsState()
        val savedDefault by defaultPref.collectAsState()
        val bottomNavTabs by uiPreferences.bottomNavTabs().collectAsState()
        val available = visibleExploreSections(
            order = savedOrder,
            showNewHome = showNewHome,
            showStandaloneApps = showStandaloneApps,
            hiddenSections = hiddenSections,
            homeInBottomNav = NavTab.Home.prefKey in bottomNavTabs,
            standalone = StandaloneScope.isActive,
        )
        val effectiveDefaultKey = resolveDefaultExploreSection(savedDefault, available)?.prefKey

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(AYMR.strings.pref_explore_navigation_style),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { paddingValues ->
            val lazyListState = rememberLazyListState()
            val listPadding = PaddingValues(MaterialTheme.padding.medium)
            // Working copy of the visible section order; only visible sections can be reordered.
            val localSections = remember(available) { available.toMutableStateList() }
            var dirty by remember { mutableStateOf(false) }
            val reorderableState = rememberReorderableLazyListState(lazyListState, listPadding) { from, to ->
                localSections.add(to.index, localSections.removeAt(from.index))
                dirty = true
            }

            // Persist only when the drag gesture ends, not on every reorder tick.
            LaunchedEffect(reorderableState.isAnyItemDragging) {
                if (!reorderableState.isAnyItemDragging && dirty) {
                    orderPref.set(localSections.joinToString(",") { it.prefKey })
                    dirty = false
                }
            }

            Column(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize(),
            ) {
                Text(
                    text = stringResource(AYMR.strings.pref_explore_navigation_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = MaterialTheme.padding.medium,
                        vertical = MaterialTheme.padding.small,
                    ),
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = lazyListState,
                    contentPadding = listPadding,
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    items(
                        items = localSections,
                        key = { "explore-${it.prefKey}" },
                    ) { section ->
                        val isDefault = section.prefKey == effectiveDefaultKey
                        val sectionTitle = stringResource(section.titleRes)
                        val moveUpLabel = stringResource(AYMR.strings.pref_explore_move_up)
                        val moveDownLabel = stringResource(AYMR.strings.pref_explore_move_down)
                        val moveSection = { delta: Int ->
                            val from = localSections.indexOf(section)
                            val to = from + delta
                            if (from >= 0 && to in localSections.indices) {
                                localSections.add(to, localSections.removeAt(from))
                                orderPref.set(localSections.joinToString(",") { it.prefKey })
                            }
                        }
                        ReorderableItem(reorderableState, key = "explore-${section.prefKey}") {
                            ElevatedCard(modifier = Modifier.animateItem()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = MaterialTheme.padding.small),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DragHandle,
                                        contentDescription = stringResource(
                                            AYMR.strings.pref_explore_reorder,
                                            sectionTitle,
                                        ),
                                        modifier = Modifier
                                            .padding(MaterialTheme.padding.medium)
                                            .draggableHandle()
                                            .semantics {
                                                customActions = buildList {
                                                    if (localSections.indexOf(section) > 0) {
                                                        add(
                                                            CustomAccessibilityAction(moveUpLabel) {
                                                                moveSection(-1)
                                                                true
                                                            },
                                                        )
                                                    }
                                                    if (localSections.indexOf(section) < localSections.lastIndex) {
                                                        add(
                                                            CustomAccessibilityAction(moveDownLabel) {
                                                                moveSection(1)
                                                                true
                                                            },
                                                        )
                                                    }
                                                }
                                            },
                                    )
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .selectable(
                                                selected = isDefault,
                                                role = Role.RadioButton,
                                                onClick = { defaultPref.set(section.prefKey) },
                                            )
                                            .padding(end = MaterialTheme.padding.medium),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = section.icon,
                                            contentDescription = null,
                                            modifier = Modifier
                                                .padding(end = MaterialTheme.padding.medium),
                                        )
                                        Text(
                                            text = sectionTitle,
                                            modifier = Modifier.weight(1f),
                                        )
                                        RadioButton(
                                            selected = isDefault,
                                            onClick = null,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
