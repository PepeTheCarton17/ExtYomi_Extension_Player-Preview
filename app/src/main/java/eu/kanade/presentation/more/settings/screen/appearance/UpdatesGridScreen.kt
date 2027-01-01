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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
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
 * Dedicated page for the detailed Updates design: how many small covers each row shows in portrait
 * and landscape, with a preview of the chosen row.
 */
class UpdatesGridScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val preferences = remember { Injekt.get<UpdatesPreferences>() }
        val portraitColumns by preferences.gridPortraitColumns.collectAsState()
        val landscapeColumns by preferences.gridLandscapeColumns.collectAsState()
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(TLMR.strings.updates_grid_title),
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
        }
    }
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
