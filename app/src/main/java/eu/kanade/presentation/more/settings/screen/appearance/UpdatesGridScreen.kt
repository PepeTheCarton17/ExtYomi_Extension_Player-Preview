package eu.kanade.presentation.more.settings.screen.appearance

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StayCurrentLandscape
import androidx.compose.material.icons.outlined.StayCurrentPortrait
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.UpdatesDesign
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.updates.components.CompactDesignSection
import eu.kanade.presentation.updates.components.QuickFilterPill
import eu.kanade.presentation.util.Screen
import mihon.domain.calendar.AUTOMATIC_COLUMNS
import mihon.domain.calendar.updatesColumnOptions
import mihon.domain.calendar.updatesPreviewColumns
import tachiyomi.domain.updates.service.UpdatesPreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private val PreviewHeight = 40.dp

/**
 * Appearance settings for Updates: design, how many small covers each row shows in portrait and
 * landscape, the compact row look and a reset to the default values.
 */
class UpdatesGridScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val preferences = remember { Injekt.get<UpdatesPreferences>() }
        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val portraitColumns by preferences.gridPortraitColumns.collectAsState()
        val landscapeColumns by preferences.gridLandscapeColumns.collectAsState()
        val designPreference = remember { uiPreferences.updatesDesign() }
        val design by designPreference.collectAsState()
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        var showResetDialog by remember { mutableStateOf(false) }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(TLMR.strings.updates_appearance_settings_title),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .padding(contentPadding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = MaterialTheme.padding.medium,
                        vertical = MaterialTheme.padding.medium,
                    ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.large),
            ) {
                Text(
                    text = stringResource(TLMR.strings.updates_appearance_settings_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DesignSection(design = design, onChange = designPreference::set)
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
                    Text(
                        text = stringResource(TLMR.strings.updates_grid_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(TLMR.strings.updates_grid_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ColumnsSection(
                        icon = Icons.Outlined.StayCurrentPortrait,
                        label = stringResource(TLMR.strings.updates_grid_portrait),
                        caption = stringResource(TLMR.strings.updates_grid_portrait_caption),
                        landscape = false,
                        columns = portraitColumns,
                        active = !isLandscape,
                        onChange = { value -> preferences.gridPortraitColumns.set(value) },
                    )
                    ColumnsSection(
                        icon = Icons.Outlined.StayCurrentLandscape,
                        label = stringResource(TLMR.strings.updates_grid_landscape),
                        caption = stringResource(TLMR.strings.updates_grid_landscape_caption),
                        landscape = true,
                        columns = landscapeColumns,
                        active = isLandscape,
                        onChange = { value -> preferences.gridLandscapeColumns.set(value) },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
                    Text(
                        text = stringResource(TLMR.strings.updates_compact_section_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    CompactDesignSection(preferences = preferences, hasGenres = false)
                }
                OutlinedButton(
                    onClick = { showResetDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = stringResource(TLMR.strings.updates_reset_defaults))
                }
            }
        }

        if (showResetDialog) {
            AlertDialog(
                onDismissRequest = { showResetDialog = false },
                title = { Text(text = stringResource(TLMR.strings.updates_reset_defaults_title)) },
                text = { Text(text = stringResource(TLMR.strings.updates_reset_defaults_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            resetUpdatesAppearance(uiPreferences, preferences)
                            showResetDialog = false
                        },
                    ) {
                        Text(text = stringResource(MR.strings.action_reset))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showResetDialog = false }) {
                        Text(text = stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }
    }
}

private fun resetUpdatesAppearance(uiPreferences: UiPreferences, preferences: UpdatesPreferences) {
    val design = uiPreferences.updatesDesign()
    design.set(design.defaultValue())
    preferences.gridPortraitColumns.set(AUTOMATIC_COLUMNS)
    preferences.gridLandscapeColumns.set(AUTOMATIC_COLUMNS)
    preferences.compactRowSize.set(preferences.compactRowSize.defaultValue())
    preferences.compactRowStyle.set(preferences.compactRowStyle.defaultValue())
    preferences.compactBlurredBackground.set(preferences.compactBlurredBackground.defaultValue())
    preferences.compactShowCovers.set(preferences.compactShowCovers.defaultValue())
    preferences.compactShowGenres.set(preferences.compactShowGenres.defaultValue())
}

@Composable
private fun DesignSection(design: UpdatesDesign, onChange: (UpdatesDesign) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        Text(
            text = stringResource(TLMR.strings.pref_updates_design),
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            UpdatesDesign.entries.forEach { option ->
                QuickFilterPill(
                    label = stringResource(option.label),
                    selected = option == design,
                    onClick = { onChange(option) },
                )
            }
        }
    }
}

private val UpdatesDesign.label: StringResource
    get() = when (this) {
        UpdatesDesign.COMPACT -> TLMR.strings.updates_design_compact
        UpdatesDesign.DETAILED -> TLMR.strings.updates_design_detailed
        UpdatesDesign.SYSTEM_DEFAULT -> TLMR.strings.updates_design_system_default
    }

@Composable
private fun ColumnsSection(
    icon: ImageVector,
    label: String,
    caption: String,
    landscape: Boolean,
    columns: Int,
    active: Boolean,
    onChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = label, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (active) ActiveChip()
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            updatesColumnOptions(landscape, columns).forEach { option ->
                QuickFilterPill(
                    label = if (option == AUTOMATIC_COLUMNS) {
                        stringResource(MR.strings.label_auto)
                    } else {
                        option.toString()
                    },
                    selected = option == columns,
                    onClick = { onChange(option) },
                )
            }
        }
        Text(
            text = stringResource(TLMR.strings.updates_grid_preview),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ColumnsPreview(columns = updatesPreviewColumns(landscape, columns))
        if (columns == AUTOMATIC_COLUMNS) {
            Text(
                text = stringResource(TLMR.strings.updates_grid_auto_caption),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActiveChip() {
    Text(
        text = stringResource(TLMR.strings.updates_grid_active),
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 10.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
}

@Composable
private fun ColumnsPreview(columns: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(columns) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(PreviewHeight)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
    }
}
