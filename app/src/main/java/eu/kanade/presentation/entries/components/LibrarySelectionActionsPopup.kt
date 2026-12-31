package eu.kanade.presentation.entries.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.library.components.LibrarySelectionAnchorState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.roundToInt

/**
 * Floating box with the extra library actions, anchored next to or below the last selected
 * entry. It is a separate popup, not part of the bottom horizontal action bar.
 */
@Composable
fun LibrarySelectionActionsPopup(
    visible: Boolean,
    anchorState: LibrarySelectionAnchorState,
    bottomBarTop: Int?,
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
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val compactActions by uiPreferences.libraryActionsAsList().collectAsState()
    val bounds = anchorState.bounds
    if (!visible || !compactActions || bounds == null) return

    val density = LocalDensity.current
    val gapPx = with(density) { MaterialTheme.padding.extraSmall.roundToPx() }
    val marginPx = with(density) { MaterialTheme.padding.small.roundToPx() }
    val bottomLimit = bottomBarTop?.takeIf { it > 0 } ?: Int.MAX_VALUE
    val positionProvider = remember(bounds, bottomLimit, gapPx, marginPx) {
        LibraryActionsPopupPositionProvider(bounds, bottomLimit, gapPx, marginPx)
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = {},
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        LibraryExtraActionsBox(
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
    }
}

private class LibraryActionsPopupPositionProvider(
    private val anchor: Rect,
    private val bottomLimit: Int,
    private val gapPx: Int,
    private val marginPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val offset = calculateLibraryActionsPopupPosition(
            anchorLeft = anchor.left.roundToInt(),
            anchorTop = anchor.top.roundToInt(),
            anchorRight = anchor.right.roundToInt(),
            anchorBottom = anchor.bottom.roundToInt(),
            windowWidth = windowSize.width,
            windowHeight = windowSize.height,
            popupWidth = popupContentSize.width,
            popupHeight = popupContentSize.height,
            bottomLimit = bottomLimit,
            gapPx = gapPx,
            marginPx = marginPx,
        )
        return IntOffset(offset.x, offset.y)
    }
}

internal data class LibraryActionsPopupOffset(val x: Int, val y: Int)

/**
 * Places the compact actions box around the selected entry: below when it fits above the bottom
 * bar, otherwise to its right or left, aligned with the entry's top edge. It never chooses a spot
 * above the entry (which used to send the box back to the category strip); when there is no room
 * below or beside, it stays attached to the entry just above the bottom bar.
 */
internal fun calculateLibraryActionsPopupPosition(
    anchorLeft: Int,
    anchorTop: Int,
    anchorRight: Int,
    anchorBottom: Int,
    windowWidth: Int,
    windowHeight: Int,
    popupWidth: Int,
    popupHeight: Int,
    bottomLimit: Int,
    gapPx: Int,
    marginPx: Int,
): LibraryActionsPopupOffset {
    val maxX = (windowWidth - popupWidth - marginPx).coerceAtLeast(marginPx)
    val limit = if (bottomLimit > 0) minOf(windowHeight, bottomLimit) else windowHeight
    val maxY = (limit - popupHeight - marginPx).coerceAtLeast(marginPx)
    val centeredX = (anchorLeft + (anchorRight - anchorLeft - popupWidth) / 2)
        .coerceIn(marginPx, maxX)

    val belowY = anchorBottom + gapPx
    if (belowY <= maxY) {
        return LibraryActionsPopupOffset(centeredX, belowY)
    }

    val sideY = anchorTop.coerceIn(marginPx, maxY)
    val rightX = anchorRight + gapPx
    if (rightX <= maxX) {
        return LibraryActionsPopupOffset(rightX, sideY)
    }

    val leftX = anchorLeft - popupWidth - gapPx
    if (leftX >= marginPx) {
        return LibraryActionsPopupOffset(leftX, sideY)
    }

    return LibraryActionsPopupOffset(centeredX, maxY)
}

@Composable
private fun LibraryExtraActionsBox(
    pinned: Boolean,
    grouped: Boolean,
    hasGroupCover: Boolean,
    onPinClicked: () -> Unit,
    onUngroupClicked: () -> Unit,
    onGroupIntoSeriesClicked: () -> Unit,
    onSetGroupCoverClicked: (() -> Unit)?,
    onRemoveGroupCoverClicked: () -> Unit,
    onChangeCategoryClicked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        FlowRow(
            modifier = Modifier.padding(MaterialTheme.padding.small),
            maxItemsInEachRow = 2,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
        ) {
            LibraryCompactAction(
                title = stringResource(if (pinned) MR.strings.action_unpin else MR.strings.action_pin),
                icon = if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                onClick = onPinClicked,
                onLongClick = onPinClicked,
            )
            LibraryCompactAction(
                title = stringResource(
                    if (grouped) MR.strings.action_ungroup else MR.strings.action_group_into_series,
                ),
                icon = if (grouped) Icons.Outlined.LayersClear else Icons.Outlined.Layers,
                onClick = if (grouped) onUngroupClicked else onGroupIntoSeriesClicked,
                onLongClick = if (grouped) onUngroupClicked else onGroupIntoSeriesClicked,
            )
            if (onSetGroupCoverClicked != null) {
                LibraryCompactAction(
                    title = stringResource(MR.strings.action_group_cover),
                    icon = Icons.Outlined.Image,
                    onClick = onSetGroupCoverClicked,
                    onLongClick = if (hasGroupCover) onRemoveGroupCoverClicked else onSetGroupCoverClicked,
                )
            }
            LibraryCompactAction(
                title = stringResource(MR.strings.action_move_category),
                icon = Icons.AutoMirrored.Outlined.Label,
                onClick = onChangeCategoryClicked,
            )
        }
    }
}

@Composable
private fun LibraryCompactAction(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(MaterialTheme.shapes.small)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(
                horizontal = MaterialTheme.padding.small,
                vertical = MaterialTheme.padding.extraSmall,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Icon(imageVector = icon, contentDescription = null)
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
