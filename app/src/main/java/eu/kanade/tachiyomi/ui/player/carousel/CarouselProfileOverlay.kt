package eu.kanade.tachiyomi.ui.player.carousel

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.entries.components.ItemCover
import eu.kanade.tachiyomi.animesource.CarouselFollowedProfile
import kotlinx.collections.immutable.toImmutableList
import mihon.core.designsystem.utils.isExpandedWidthWindow
import tachiyomi.core.common.preference.mapAsCheckboxState
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.icons.MaterialSymbols

/**
 * Source profile opened from the bottom navigation bar: real library/downloads/bookmarks,
 * playback history and the extension's followed profiles. Large screens use a navigation rail,
 * a side panel with the source summary and an adaptive grid instead of a stretched phone layout.
 */
@Composable
internal fun CarouselProfileOverlay(
    state: CarouselUiState,
    callbacks: CarouselUiCallbacks,
    modifier: Modifier = Modifier,
) {
    val profile = state.profile
    val expanded = isExpandedWidthWindow()
    val rootModifier = modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
        .statusBarsPadding()

    if (expanded) {
        val sidePanelWidth = MaterialTheme.padding.extraLarge * 10f
        Row(modifier = rootModifier) {
            CarouselBottomNav(
                destination = CarouselDestination.Profile,
                onSelect = callbacks::onDestinationSelected,
                modifier = Modifier.fillMaxHeight(),
                rail = true,
            )
            ProfileSidePanel(
                state = state,
                profile = profile,
                callbacks = callbacks,
                modifier = Modifier
                    .width(sidePanelWidth)
                    .fillMaxHeight(),
            )
            ProfileTabContent(
                profile = profile,
                callbacks = callbacks,
                expanded = true,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
    } else {
        val contentMaxWidth = MaterialTheme.padding.extraLarge * 24f
        Column(modifier = rootModifier) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = contentMaxWidth)
                        .fillMaxWidth()
                        .fillMaxHeight(),
                ) {
                    ProfileHeader(
                        state = state,
                        profile = profile,
                        callbacks = callbacks,
                    )
                    ProfileStats(
                        profile = profile,
                        modifier = Modifier.padding(
                            horizontal = MaterialTheme.padding.medium,
                            vertical = MaterialTheme.padding.small,
                        ),
                    )
                    if (profile.mutedRecommendationCount > 0) {
                        ProfileRecommendationReset(
                            count = profile.mutedRecommendationCount,
                            onReset = callbacks::onResetProfileRecommendations,
                            modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
                        )
                    }
                    ProfileTabRow(
                        profile = profile,
                        callbacks = callbacks,
                    )
                    ProfileTabContent(
                        profile = profile,
                        callbacks = callbacks,
                        expanded = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            }
            CarouselBottomNav(
                destination = CarouselDestination.Profile,
                onSelect = callbacks::onDestinationSelected,
            )
        }
    }

    profile.categoryDialog?.let { dialog ->
        ChangeCategoryDialog(
            initialSelection = dialog.categories
                .mapAsCheckboxState { it.id in dialog.selectedIds }
                .toImmutableList(),
            onDismissRequest = callbacks::onDismissProfileCategoryDialog,
            onEditCategories = {},
            onConfirm = { include, _ -> callbacks.onConfirmProfileCategories(include) },
        )
    }
}

@Composable
private fun ProfileSidePanel(
    state: CarouselUiState,
    profile: CarouselSourceProfile,
    callbacks: CarouselUiCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .verticalScroll(rememberScrollState())
            .padding(vertical = MaterialTheme.padding.small),
    ) {
        ProfileHeader(
            state = state,
            profile = profile,
            callbacks = callbacks,
        )
        ProfileStatsGrid(
            profile = profile,
            modifier = Modifier.padding(
                horizontal = MaterialTheme.padding.medium,
                vertical = MaterialTheme.padding.small,
            ),
        )
        if (profile.mutedRecommendationCount > 0) {
            ProfileRecommendationReset(
                count = profile.mutedRecommendationCount,
                onReset = callbacks::onResetProfileRecommendations,
                modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
            )
        }
        ProfileVerticalTabs(
            profile = profile,
            callbacks = callbacks,
            modifier = Modifier.padding(
                horizontal = MaterialTheme.padding.mediumSmall,
                vertical = MaterialTheme.padding.small,
            ),
        )
    }
}

@Composable
private fun ProfileHeader(
    state: CarouselUiState,
    profile: CarouselSourceProfile,
    callbacks: CarouselUiCallbacks,
    modifier: Modifier = Modifier,
) {
    val version = profile.packageVersion.removePrefix("v").ifBlank { "?" }
    val sourceMeta = buildString {
        append(stringResource(AYMR.strings.carousel_source_profile, version))
        profile.language.takeIf { it.isNotBlank() }?.let { language ->
            append(" · ")
            append(language)
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = MaterialTheme.padding.medium,
                end = MaterialTheme.padding.small,
                top = MaterialTheme.padding.medium,
                bottom = MaterialTheme.padding.small,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .padding(MaterialTheme.padding.small),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = profile.sourceName.trim().firstOrNull()?.uppercase() ?: "?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.sourceName.ifBlank { state.sourceName },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sourceMeta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = callbacks::onRefreshProfile) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = stringResource(AYMR.strings.carousel_profile_refresh),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProfileRecommendationReset(
    count: Int,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onReset,
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Text(text = stringResource(AYMR.strings.carousel_profile_reset_recommendations, count))
    }
}

@Composable
private fun ProfileStats(
    profile: CarouselSourceProfile,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        ProfileStat(
            value = profile.myList.size,
            label = stringResource(AYMR.strings.carousel_tab_my_list),
            modifier = Modifier.weight(1f),
        )
        ProfileStat(
            value = profile.downloads.size,
            label = stringResource(AYMR.strings.carousel_tab_downloads),
            modifier = Modifier.weight(1f),
        )
        ProfileStat(
            value = profile.bookmarked.size,
            label = stringResource(AYMR.strings.carousel_tab_bookmarked),
            modifier = Modifier.weight(1f),
        )
        ProfileStat(
            value = profile.history.size,
            label = stringResource(AYMR.strings.carousel_tab_history),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ProfileStatsGrid(
    profile: CarouselSourceProfile,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
            ProfileStat(
                value = profile.myList.size,
                label = stringResource(AYMR.strings.carousel_tab_my_list),
                modifier = Modifier.weight(1f),
            )
            ProfileStat(
                value = profile.downloads.size,
                label = stringResource(AYMR.strings.carousel_tab_downloads),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
            ProfileStat(
                value = profile.bookmarked.size,
                label = stringResource(AYMR.strings.carousel_tab_bookmarked),
                modifier = Modifier.weight(1f),
            )
            ProfileStat(
                value = profile.history.size,
                label = stringResource(AYMR.strings.carousel_tab_history),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ProfileTabRow(
    profile: CarouselSourceProfile,
    callbacks: CarouselUiCallbacks,
    modifier: Modifier = Modifier,
) {
    val tabs = CarouselProfileTab.entries
    PrimaryScrollableTabRow(
        selectedTabIndex = tabs.indexOf(profile.selectedTab).coerceAtLeast(0),
        modifier = modifier,
        edgePadding = MaterialTheme.padding.mediumSmall,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.primary,
    ) {
        tabs.forEach { tab ->
            Tab(
                selected = tab == profile.selectedTab,
                onClick = { callbacks.onSelectProfileTab(tab) },
                text = {
                    Text(
                        text = profileTabLabel(tab),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun ProfileVerticalTabs(
    profile: CarouselSourceProfile,
    callbacks: CarouselUiCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        CarouselProfileTab.entries.forEach { tab ->
            val selected = tab == profile.selectedTab
            val background = if (selected) {
                Modifier.background(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.medium,
                )
            } else {
                Modifier
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .then(background)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { callbacks.onSelectProfileTab(tab) },
                    )
                    .padding(
                        horizontal = MaterialTheme.padding.mediumSmall,
                        vertical = MaterialTheme.padding.mediumSmall,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                Text(
                    text = profileTabLabel(tab),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = profileTabCount(profile, tab).toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProfileTabContent(
    profile: CarouselSourceProfile,
    callbacks: CarouselUiCallbacks,
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    if (profile.selectedTab == CarouselProfileTab.Following) {
        FollowingTabContent(
            profile = profile,
            callbacks = callbacks,
            expanded = expanded,
            modifier = modifier,
        )
        return
    }
    val entries = profile.entriesFor(profile.selectedTab)
    Box(modifier = modifier.fillMaxSize()) {
        when {
            profile.isLoading && entries.isEmpty() -> ProfileLoadingState(
                modifier = Modifier.align(Alignment.Center),
            )
            profile.error != null && entries.isEmpty() -> ProfileErrorState(
                message = profile.error,
                onRetry = callbacks::onRefreshProfile,
                modifier = Modifier.align(Alignment.Center),
            )
            entries.isEmpty() -> ProfileEmptyState(
                message = profileEmptyText(profile.selectedTab),
                modifier = Modifier.align(Alignment.TopCenter),
            )
            else -> Column(modifier = Modifier.fillMaxSize()) {
                if (profile.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val minCellWidth = if (expanded) {
                    MaterialTheme.padding.extraLarge * 4f
                } else {
                    MaterialTheme.padding.extraLarge * 3f
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = minCellWidth),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = MaterialTheme.padding.medium),
                    contentPadding = PaddingValues(vertical = MaterialTheme.padding.small),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
                ) {
                    items(
                        items = entries,
                        key = { it.animeId },
                    ) { entry ->
                        CarouselProfileEntryCard(
                            entry = entry,
                            onClick = { callbacks.onOpenProfileEntry(entry.animeId) },
                            onLongClick = { callbacks.onLongPressProfileEntry(entry.animeId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowingTabContent(
    profile: CarouselSourceProfile,
    callbacks: CarouselUiCallbacks,
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val following = profile.following
    Box(modifier = modifier.fillMaxSize()) {
        when {
            profile.isLoading && following.isEmpty() -> ProfileLoadingState(
                modifier = Modifier.align(Alignment.Center),
            )
            profile.error != null && following.isEmpty() -> ProfileErrorState(
                message = profile.error,
                onRetry = callbacks::onRefreshProfile,
                modifier = Modifier.align(Alignment.Center),
            )
            following.isEmpty() -> ProfileEmptyState(
                message = stringResource(AYMR.strings.carousel_profile_empty_following),
                modifier = Modifier.align(Alignment.TopCenter),
            )
            else -> Column(modifier = Modifier.fillMaxSize()) {
                if (profile.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val minCardWidth = if (expanded) {
                    MaterialTheme.padding.extraLarge * 9f
                } else {
                    MaterialTheme.padding.extraLarge * 8f
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = minCardWidth),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = MaterialTheme.padding.medium),
                    contentPadding = PaddingValues(vertical = MaterialTheme.padding.small),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
                ) {
                    items(
                        items = following,
                        key = { it.entryUrl },
                    ) { followed ->
                        CarouselFollowedProfileCard(
                            profile = followed,
                            onUnfollow = { callbacks.onUnfollowProfile(followed.entryUrl) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileLoadingState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        CircularProgressIndicator()
        Text(
            text = stringResource(AYMR.strings.carousel_profile_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProfileErrorState(
    message: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Text(
            text = stringResource(AYMR.strings.carousel_profile_error),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        message?.takeIf { it.isNotBlank() }?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Button(onClick = onRetry) {
            Text(text = stringResource(AYMR.strings.carousel_retry))
        }
    }
}

@Composable
private fun ProfileEmptyState(
    message: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = MaterialTheme.padding.large,
                vertical = MaterialTheme.padding.extraLarge,
            ),
    )
}

@Composable
private fun profileTabLabel(tab: CarouselProfileTab): String = when (tab) {
    CarouselProfileTab.MyList -> stringResource(AYMR.strings.carousel_tab_my_list)
    CarouselProfileTab.Downloads -> stringResource(AYMR.strings.carousel_tab_downloads)
    CarouselProfileTab.Bookmarked -> stringResource(AYMR.strings.carousel_tab_bookmarked)
    CarouselProfileTab.History -> stringResource(AYMR.strings.carousel_tab_history)
    CarouselProfileTab.Following -> stringResource(AYMR.strings.carousel_tab_following)
}

private fun profileTabCount(profile: CarouselSourceProfile, tab: CarouselProfileTab): Int = when (tab) {
    CarouselProfileTab.MyList -> profile.myList.size
    CarouselProfileTab.Downloads -> profile.downloads.size
    CarouselProfileTab.Bookmarked -> profile.bookmarked.size
    CarouselProfileTab.History -> profile.history.size
    CarouselProfileTab.Following -> profile.following.size
}

@Composable
private fun profileEmptyText(tab: CarouselProfileTab): String = when (tab) {
    CarouselProfileTab.MyList -> stringResource(AYMR.strings.carousel_profile_empty_my_list)
    CarouselProfileTab.Downloads -> stringResource(AYMR.strings.carousel_profile_empty_downloads)
    CarouselProfileTab.Bookmarked -> stringResource(AYMR.strings.carousel_profile_empty_bookmarked)
    CarouselProfileTab.History -> stringResource(AYMR.strings.carousel_profile_empty_history)
    CarouselProfileTab.Following -> stringResource(AYMR.strings.carousel_profile_empty_following)
}

@Composable
private fun ProfileStat(
    value: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CarouselFollowedProfileCard(
    profile: CarouselFollowedProfile,
    onUnfollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(MaterialTheme.padding.mediumSmall),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
            ) {
                if (!profile.avatarUrl.isNullOrBlank()) {
                    ItemCover.Square(
                        data = profile.avatarUrl,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape),
                        contentDescription = "",
                        shape = CircleShape,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = profile.description
                        ?.lineSequence()
                        ?.firstOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: profile.entryUrl.substringAfterLast('/').substringBefore('?')
                            .takeIf { it.isNotBlank() }
                    subtitle?.let { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onUnfollow) {
                    Text(text = stringResource(AYMR.strings.carousel_unfollow))
                }
            }
        }
    }
}

@Composable
private fun CarouselProfileEntryCard(
    entry: CarouselProfileEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val downloadedLabel = stringResource(AYMR.strings.carousel_downloaded)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            ItemCover.Book(
                data = entry.coverUrl,
                modifier = Modifier.fillMaxSize(),
                contentDescription = entry.title,
                shape = MaterialTheme.shapes.small,
            )
            entry.progress?.coerceIn(0f, 1f)?.let { progress ->
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                )
            }
            if (entry.downloaded) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.62f),
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(MaterialTheme.padding.extraSmall)
                        .size(24.dp)
                        .semantics {
                            contentDescription = downloadedLabel
                        },
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.padding(MaterialTheme.padding.extraSmall),
                    )
                }
            }
        }
        Text(
            text = entry.title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        entry.totalEpisodes?.let { total ->
            Text(
                text = stringResource(AYMR.strings.carousel_episode_count, total),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
