package eu.kanade.presentation.entries.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.LabelOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Input
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NewLabel
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RemoveDone
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.EntryDownloadDropdownMenu
import eu.kanade.presentation.entries.DownloadAction
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

@Composable
fun EntryBottomActionMenu(
    visible: Boolean,
    isManga: Boolean,
    modifier: Modifier = Modifier,
    onBookmarkClicked: (() -> Unit)? = null,
    onRemoveBookmarkClicked: (() -> Unit)? = null,
    onFillermarkClicked: (() -> Unit)? = null,
    onRemoveFillermarkClicked: (() -> Unit)? = null,
    onMarkAsViewedClicked: (() -> Unit)? = null,
    onMarkAsUnviewedClicked: (() -> Unit)? = null,
    onMarkPreviousAsViewedClicked: (() -> Unit)? = null,
    onDownloadClicked: (() -> Unit)? = null,
    onDeleteClicked: (() -> Unit)? = null,
    onExternalClicked: (() -> Unit)? = null,
    onInternalClicked: (() -> Unit)? = null,
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(expandFrom = Alignment.Bottom),
        exit = shrinkVertically(shrinkTowards = Alignment.Bottom),
    ) {
        val scope = rememberCoroutineScope()
        val playerPreferences: PlayerPreferences = Injekt.get()
        Surface(
            modifier = modifier,
            shape = MaterialTheme.shapes.large.copy(
                bottomEnd = ZeroCornerSize,
                bottomStart = ZeroCornerSize,
            ),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            val haptic = LocalHapticFeedback.current
            val confirm =
                remember {
                    mutableStateListOf(false, false, false, false, false, false, false, false, false, false, false)
                }
            val confirmRange = 0..<11
            var resetJob: Job? = remember { null }
            val onLongClickItem: (Int) -> Unit = { toConfirmIndex ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                (confirmRange).forEach { i -> confirm[i] = i == toConfirmIndex }
                resetJob?.cancel()
                resetJob = scope.launch {
                    delay(1.seconds)
                    if (isActive) confirm[toConfirmIndex] = false
                }
            }
            Row(
                modifier = Modifier
                    .padding(
                        WindowInsets.navigationBars
                            .only(WindowInsetsSides.Bottom)
                            .asPaddingValues(),
                    )
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            ) {
                if (onBookmarkClicked != null) {
                    val bookmark = if (isManga) MR.strings.action_bookmark else AYMR.strings.action_bookmark_episode
                    Button(
                        title = stringResource(bookmark),
                        icon = Icons.Outlined.BookmarkAdd,
                        toConfirm = confirm[0],
                        onLongClick = { onLongClickItem(0) },
                        onClick = onBookmarkClicked,
                    )
                }
                if (onRemoveBookmarkClicked != null) {
                    val removeBookmark = if (isManga) {
                        MR.strings.action_remove_bookmark
                    } else {
                        AYMR.strings.action_remove_bookmark_episode
                    }
                    Button(
                        title = stringResource(removeBookmark),
                        icon = Icons.Outlined.BookmarkRemove,
                        toConfirm = confirm[1],
                        onLongClick = { onLongClickItem(1) },
                        onClick = onRemoveBookmarkClicked,
                    )
                }
                if (onFillermarkClicked != null) {
                    Button(
                        title = stringResource(AYMR.strings.action_fillermark_episode),
                        icon = Icons.Outlined.NewLabel,
                        toConfirm = confirm[2],
                        onLongClick = { onLongClickItem(2) },
                        onClick = onFillermarkClicked,
                    )
                }
                if (onRemoveFillermarkClicked != null) {
                    Button(
                        title = stringResource(AYMR.strings.action_remove_fillermark_episode),
                        icon = Icons.AutoMirrored.Outlined.LabelOff,
                        toConfirm = confirm[3],
                        onLongClick = { onLongClickItem(3) },
                        onClick = onRemoveFillermarkClicked,
                    )
                }
                if (onMarkAsViewedClicked != null) {
                    val viewed = if (isManga) MR.strings.action_mark_as_read else AYMR.strings.action_mark_as_seen
                    Button(
                        title = stringResource(viewed),
                        icon = Icons.Outlined.DoneAll,
                        toConfirm = confirm[4],
                        onLongClick = { onLongClickItem(4) },
                        onClick = onMarkAsViewedClicked,
                    )
                }
                if (onMarkAsUnviewedClicked != null) {
                    val unviewed = if (isManga) MR.strings.action_mark_as_unread else AYMR.strings.action_mark_as_unseen
                    Button(
                        title = stringResource(unviewed),
                        icon = Icons.Outlined.RemoveDone,
                        toConfirm = confirm[5],
                        onLongClick = { onLongClickItem(5) },
                        onClick = onMarkAsUnviewedClicked,
                    )
                }
                if (onMarkPreviousAsViewedClicked != null) {
                    val previousUnviewed = if (isManga) {
                        MR.strings.action_mark_previous_as_read
                    } else {
                        AYMR.strings.action_mark_previous_as_seen
                    }
                    Button(
                        title = stringResource(previousUnviewed),
                        icon = ImageVector.vectorResource(R.drawable.ic_done_prev_24dp),
                        toConfirm = confirm[6],
                        onLongClick = { onLongClickItem(6) },
                        onClick = onMarkPreviousAsViewedClicked,
                    )
                }
                if (onDownloadClicked != null) {
                    Button(
                        title = stringResource(MR.strings.action_download),
                        icon = Icons.Outlined.Download,
                        toConfirm = confirm[7],
                        onLongClick = { onLongClickItem(7) },
                        onClick = onDownloadClicked,
                    )
                }
                if (onDeleteClicked != null) {
                    Button(
                        title = stringResource(MR.strings.action_delete),
                        icon = Icons.Outlined.Delete,
                        toConfirm = confirm[8],
                        onLongClick = { onLongClickItem(8) },
                        onClick = onDeleteClicked,
                    )
                }
                if (!isManga && onExternalClicked != null && !playerPreferences.alwaysUseExternalPlayer().get()) {
                    Button(
                        title = stringResource(AYMR.strings.action_play_externally),
                        icon = Icons.Outlined.OpenInNew,
                        toConfirm = confirm[9],
                        onLongClick = { onLongClickItem(9) },
                        onClick = onExternalClicked,
                    )
                }
                if (!isManga && onInternalClicked != null && playerPreferences.alwaysUseExternalPlayer().get()) {
                    Button(
                        title = stringResource(AYMR.strings.action_play_internally),
                        icon = Icons.Outlined.Input,
                        toConfirm = confirm[10],
                        onLongClick = { onLongClickItem(10) },
                        onClick = onInternalClicked,
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.Button(
    title: String,
    icon: ImageVector,
    toConfirm: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
    content: (@Composable () -> Unit)? = null,
) {
    val animatedWeight by animateFloatAsState(
        targetValue = if (toConfirm) 2f else 1f,
        label = "weight",
    )
    Column(
        modifier = Modifier
            .size(48.dp)
            .weight(animatedWeight)
            .combinedClickable(
                interactionSource = null,
                indication = ripple(bounded = false),
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
        )
        AnimatedVisibility(
            visible = toConfirm,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            Text(
                text = title,
                overflow = TextOverflow.Visible,
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        content?.invoke()
    }
}

@Composable
fun LibraryBottomActionMenu(
    visible: Boolean,
    onChangeCategoryClicked: () -> Unit,
    onMarkAsViewedClicked: () -> Unit,
    onMarkAsUnviewedClicked: () -> Unit,
    onDownloadClicked: ((DownloadAction) -> Unit)?,
    onDeleteClicked: () -> Unit,
    onPinClicked: () -> Unit,
    onGroupIntoSeriesClicked: () -> Unit,
    onUngroupClicked: () -> Unit,
    onSetGroupCoverClicked: (() -> Unit)?,
    onRemoveGroupCoverClicked: () -> Unit,
    pinned: Boolean,
    grouped: Boolean,
    hasGroupCover: Boolean,
    isManga: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(animationSpec = tween(delayMillis = 300)),
        exit = shrinkVertically(animationSpec = tween()),
    ) {
        val scope = rememberCoroutineScope()
        Surface(
            modifier = modifier,
            shape = MaterialTheme.shapes.large.copy(
                bottomEnd = ZeroCornerSize,
                bottomStart = ZeroCornerSize,
            ),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            val haptic = LocalHapticFeedback.current
            val confirm = remember { mutableStateListOf(false, false, false, false, false) }
            var resetJob: Job? = remember { null }
            val onLongClickItem: (Int) -> Unit = { toConfirmIndex ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                (0..<5).forEach { i -> confirm[i] = i == toConfirmIndex }
                resetJob?.cancel()
                resetJob = scope.launch {
                    delay(1.seconds)
                    if (isActive) confirm[toConfirmIndex] = false
                }
            }
            val uiPreferences = remember { Injekt.get<UiPreferences>() }
            val listMode by uiPreferences.libraryActionsAsList().collectAsState()
            Row(
                modifier = Modifier
                    .windowInsetsPadding(
                        WindowInsets.navigationBars
                            .only(WindowInsetsSides.Bottom),
                    )
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            ) {
                if (listMode) {
                    LibraryExtraActionsButton(
                        pinned = pinned,
                        grouped = grouped,
                        hasGroupCover = hasGroupCover,
                        onPinClicked = onPinClicked,
                        onUngroupClicked = onUngroupClicked,
                        onGroupIntoSeriesClicked = onGroupIntoSeriesClicked,
                        onSetGroupCoverClicked = onSetGroupCoverClicked,
                        onRemoveGroupCoverClicked = onRemoveGroupCoverClicked,
                        onChangeCategoryClicked = onChangeCategoryClicked,
                    )
                } else {
                    Button(
                        title = stringResource(if (pinned) MR.strings.action_unpin else MR.strings.action_pin),
                        icon = if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        toConfirm = false,
                        onLongClick = onPinClicked,
                        onClick = onPinClicked,
                    )
                    Button(
                        title = stringResource(
                            if (grouped) MR.strings.action_ungroup else MR.strings.action_group_into_series,
                        ),
                        icon = if (grouped) Icons.Outlined.LayersClear else Icons.Outlined.Layers,
                        toConfirm = false,
                        onLongClick = if (grouped) onUngroupClicked else onGroupIntoSeriesClicked,
                        onClick = if (grouped) onUngroupClicked else onGroupIntoSeriesClicked,
                    )
                    if (onSetGroupCoverClicked != null) {
                        Button(
                            title = stringResource(MR.strings.action_group_cover),
                            icon = Icons.Outlined.Image,
                            toConfirm = false,
                            onLongClick = if (hasGroupCover) onRemoveGroupCoverClicked else onSetGroupCoverClicked,
                            onClick = onSetGroupCoverClicked,
                        )
                    }
                    Button(
                        title = stringResource(MR.strings.action_move_category),
                        icon = Icons.AutoMirrored.Outlined.Label,
                        toConfirm = confirm[0],
                        onLongClick = { onLongClickItem(0) },
                        onClick = onChangeCategoryClicked,
                    )
                }
                val viewed = if (isManga) MR.strings.action_mark_as_read else AYMR.strings.action_mark_as_seen
                Button(
                    title = stringResource(viewed),
                    icon = Icons.Outlined.DoneAll,
                    toConfirm = confirm[1],
                    onLongClick = { onLongClickItem(1) },
                    onClick = onMarkAsViewedClicked,
                )
                val unviewed = if (isManga) MR.strings.action_mark_as_unread else AYMR.strings.action_mark_as_unseen
                Button(
                    title = stringResource(unviewed),
                    icon = Icons.Outlined.RemoveDone,
                    toConfirm = confirm[2],
                    onLongClick = { onLongClickItem(2) },
                    onClick = onMarkAsUnviewedClicked,
                )
                if (onDownloadClicked != null) {
                    var downloadExpanded by remember { mutableStateOf(false) }
                    Button(
                        title = stringResource(MR.strings.action_download),
                        icon = Icons.Outlined.Download,
                        toConfirm = confirm[3],
                        onLongClick = { onLongClickItem(3) },
                        onClick = { downloadExpanded = !downloadExpanded },
                    ) {
                        val onDismissRequest = { downloadExpanded = false }
                        EntryDownloadDropdownMenu(
                            expanded = downloadExpanded,
                            onDismissRequest = onDismissRequest,
                            onDownloadClicked = onDownloadClicked,
                            isManga = isManga,
                        )
                    }
                }
                Button(
                    title = stringResource(MR.strings.action_delete),
                    icon = Icons.Outlined.Delete,
                    toConfirm = confirm[4],
                    onLongClick = { onLongClickItem(4) },
                    onClick = onDeleteClicked,
                )
            }
        }
    }
}

/** Vertical list variant of the library actions, chosen in Appearance. */
@Composable
private fun LibraryActionList(
    pinned: Boolean,
    grouped: Boolean,
    hasGroupCover: Boolean,
    isManga: Boolean,
    onPinClicked: () -> Unit,
    onUngroupClicked: () -> Unit,
    onGroupIntoSeriesClicked: () -> Unit,
    onSetGroupCoverClicked: (() -> Unit)?,
    onRemoveGroupCoverClicked: () -> Unit,
    onChangeCategoryClicked: () -> Unit,
    onMarkAsViewedClicked: () -> Unit,
    onMarkAsUnviewedClicked: () -> Unit,
    onDownloadClicked: ((DownloadAction) -> Unit)?,
    onDeleteClicked: () -> Unit,
) {
    Column(
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        LibraryActionRow(
            title = stringResource(if (pinned) MR.strings.action_unpin else MR.strings.action_pin),
            icon = if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
            onClick = onPinClicked,
        )
        LibraryActionRow(
            title = stringResource(
                if (grouped) MR.strings.action_ungroup else MR.strings.action_group_into_series,
            ),
            icon = if (grouped) Icons.Outlined.LayersClear else Icons.Outlined.Layers,
            onClick = if (grouped) onUngroupClicked else onGroupIntoSeriesClicked,
        )
        if (onSetGroupCoverClicked != null) {
            LibraryActionRow(
                title = stringResource(MR.strings.action_group_cover),
                icon = Icons.Outlined.Image,
                onClick = onSetGroupCoverClicked,
            )
        }
        if (hasGroupCover) {
            LibraryActionRow(
                title = stringResource(MR.strings.action_remove_group_cover),
                icon = Icons.Outlined.HideImage,
                onClick = onRemoveGroupCoverClicked,
            )
        }
        LibraryActionRow(
            title = stringResource(MR.strings.action_move_category),
            icon = Icons.AutoMirrored.Outlined.Label,
            onClick = onChangeCategoryClicked,
        )
        LibraryActionRow(
            title = stringResource(if (isManga) MR.strings.action_mark_as_read else AYMR.strings.action_mark_as_seen),
            icon = Icons.Outlined.DoneAll,
            onClick = onMarkAsViewedClicked,
        )
        LibraryActionRow(
            title = stringResource(
                if (isManga) MR.strings.action_mark_as_unread else AYMR.strings.action_mark_as_unseen,
            ),
            icon = Icons.Outlined.RemoveDone,
            onClick = onMarkAsUnviewedClicked,
        )
        if (onDownloadClicked != null) {
            var downloadExpanded by remember { mutableStateOf(false) }
            Box {
                LibraryActionRow(
                    title = stringResource(MR.strings.action_download),
                    icon = Icons.Outlined.Download,
                    onClick = { downloadExpanded = true },
                )
                EntryDownloadDropdownMenu(
                    expanded = downloadExpanded,
                    onDismissRequest = { downloadExpanded = false },
                    onDownloadClicked = onDownloadClicked,
                    isManga = isManga,
                )
            }
        }
        LibraryActionRow(
            title = stringResource(MR.strings.action_delete),
            icon = Icons.Outlined.Delete,
            onClick = onDeleteClicked,
        )
    }
}

@Composable
private fun LibraryActionRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null)
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Small "More" box that hosts pin, grouping and category when the list mode is on. */
@Composable
private fun RowScope.LibraryExtraActionsButton(
    pinned: Boolean,
    grouped: Boolean,
    hasGroupCover: Boolean,
    onPinClicked: () -> Unit,
    onUngroupClicked: () -> Unit,
    onGroupIntoSeriesClicked: () -> Unit,
    onSetGroupCoverClicked: (() -> Unit)?,
    onRemoveGroupCoverClicked: () -> Unit,
    onChangeCategoryClicked: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        this@LibraryExtraActionsButton.Button(
            title = stringResource(MR.strings.label_more),
            icon = Icons.Outlined.MoreVert,
            toConfirm = false,
            onLongClick = {},
            onClick = { expanded = true },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = {
                    Text(stringResource(if (pinned) MR.strings.action_unpin else MR.strings.action_pin))
                },
                onClick = {
                    expanded = false
                    onPinClicked()
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (grouped) MR.strings.action_ungroup else MR.strings.action_group_into_series,
                        ),
                    )
                },
                onClick = {
                    expanded = false
                    if (grouped) onUngroupClicked() else onGroupIntoSeriesClicked()
                },
            )
            if (onSetGroupCoverClicked != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_group_cover)) },
                    onClick = {
                        expanded = false
                        onSetGroupCoverClicked()
                    },
                )
            }
            if (hasGroupCover) {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_remove_group_cover)) },
                    onClick = {
                        expanded = false
                        onRemoveGroupCoverClicked()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_move_category)) },
                onClick = {
                    expanded = false
                    onChangeCategoryClicked()
                },
            )
        }
    }
}
