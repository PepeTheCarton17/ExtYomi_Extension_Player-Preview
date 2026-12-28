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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.ExploreSection
import eu.kanade.domain.ui.model.exploreSectionEnabled
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Lets the user choose which sections show in Explore. The last effectively visible section cannot
 * be unchecked, and unchecking the default section clears it so Explore falls back to the first one.
 */
class ExploreSectionsScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val showHomePref = uiPreferences.exploreShowNewHome()
        val showAppsPref = uiPreferences.exploreShowStandaloneApps()
        val hiddenPref = uiPreferences.exploreHiddenSections()
        val defaultPref = uiPreferences.exploreDefaultSection()
        val showNewHome by showHomePref.collectAsState()
        val showStandaloneApps by showAppsPref.collectAsState()
        val hiddenSections by hiddenPref.collectAsState()
        val standalone = StandaloneScope.isActive
        val sections = remember(standalone) {
            ExploreSection.entries.filterNot { standalone && it == ExploreSection.StandaloneApps }
        }
        val enabledCount = sections.count { section ->
            exploreSectionEnabled(section, showNewHome, showStandaloneApps, hiddenSections)
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(AYMR.strings.pref_explore_sections),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { paddingValues ->
            val listPadding = PaddingValues(MaterialTheme.padding.medium)
            Column(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize(),
            ) {
                Text(
                    text = stringResource(AYMR.strings.pref_explore_sections_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = MaterialTheme.padding.medium,
                        vertical = MaterialTheme.padding.small,
                    ),
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = listPadding,
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    items(
                        items = sections,
                        key = { "section-${it.prefKey}" },
                    ) { section ->
                        val checked = exploreSectionEnabled(section, showNewHome, showStandaloneApps, hiddenSections)
                        // Never let the user uncheck the last section, which would leave Explore empty.
                        val enabled = !(checked && enabledCount <= 1)
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .toggleable(
                                        value = checked,
                                        enabled = enabled,
                                        role = Role.Checkbox,
                                    ) { newValue ->
                                        if (!newValue) {
                                            val enabledNow = sections.count { current ->
                                                exploreSectionEnabled(
                                                    current,
                                                    showHomePref.get(),
                                                    showAppsPref.get(),
                                                    hiddenPref.get(),
                                                )
                                            }
                                            if (enabledNow <= 1) return@toggleable
                                        }
                                        when (section) {
                                            ExploreSection.Home -> showHomePref.set(newValue)
                                            ExploreSection.StandaloneApps -> showAppsPref.set(newValue)
                                            else -> {
                                                val current = hiddenPref.get()
                                                hiddenPref.set(
                                                    if (newValue) {
                                                        current - section.prefKey
                                                    } else {
                                                        current + section.prefKey
                                                    },
                                                )
                                            }
                                        }
                                        if (!newValue && defaultPref.get() == section.prefKey) {
                                            defaultPref.set("")
                                        }
                                    }
                                    .padding(vertical = MaterialTheme.padding.small)
                                    .padding(
                                        start = MaterialTheme.padding.medium,
                                        end = MaterialTheme.padding.small,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val contentAlpha = if (enabled) 1f else 0.4f
                                Icon(
                                    imageVector = section.icon,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(end = MaterialTheme.padding.medium)
                                        .alpha(contentAlpha),
                                )
                                Text(
                                    text = stringResource(section.titleRes),
                                    modifier = Modifier
                                        .weight(1f)
                                        .alpha(contentAlpha),
                                )
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null,
                                    enabled = enabled,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
