package tachiyomi.presentation.core.components.material

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp

/**
 * Safe pull-to-refresh container.
 *
 * Material3's `Modifier.pullToRefresh` launches an animation coroutine that reads its threshold
 * `CompositionLocal` after the modifier node has been detached (for example while the Home feed
 * swaps between loading and content), which crashes the app. This implementation drives its own
 * offset from nested scroll events and never launches work tied to a detached node.
 *
 * @param refreshing Whether the layout is currently refreshing
 * @param onRefresh Lambda which is invoked when a swipe to refresh gesture is completed.
 * @param enabled Whether the the layout should react to swipe gestures or not.
 * @param indicatorPadding Content padding for the indicator, to inset the indicator in if required.
 * @param content The content containing a vertically scrollable composable.
 */
@Composable
fun PullRefresh(
    refreshing: Boolean,
    enabled: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    indicatorPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val thresholdPx = with(density) { (MaterialTheme.padding.extraLarge * 2).toPx() }
    val pullOffset = remember { mutableFloatStateOf(0f) }
    val dragging = remember { mutableStateOf(false) }
    val currentRefreshing = rememberUpdatedState(refreshing)
    val currentEnabled = rememberUpdatedState(enabled)
    val currentOnRefresh = rememberUpdatedState(onRefresh)

    val connection = remember(thresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!currentEnabled.value || currentRefreshing.value) return Offset.Zero
                if (available.y < 0f && pullOffset.floatValue > 0f) {
                    val consumed = maxOf(available.y, -pullOffset.floatValue)
                    pullOffset.floatValue = (pullOffset.floatValue + consumed).coerceAtLeast(0f)
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!currentEnabled.value || currentRefreshing.value) return Offset.Zero
                if (available.y > 0f) {
                    dragging.value = true
                    pullOffset.floatValue = (pullOffset.floatValue + available.y * 0.5f)
                        .coerceAtMost(thresholdPx * 1.5f)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!currentEnabled.value || currentRefreshing.value) return Velocity.Zero
                if (dragging.value || pullOffset.floatValue > 0f) {
                    dragging.value = false
                    val trigger = pullOffset.floatValue >= thresholdPx
                    pullOffset.floatValue = 0f
                    if (trigger) currentOnRefresh.value()
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!currentRefreshing.value && pullOffset.floatValue > 0f) {
                    dragging.value = false
                    pullOffset.floatValue = 0f
                }
                return Velocity.Zero
            }
        }
    }

    LaunchedEffect(refreshing, enabled) {
        if (refreshing || !enabled) {
            dragging.value = false
            pullOffset.floatValue = 0f
        }
    }

    Box(modifier = modifier.nestedScroll(connection)) {
        content()

        if (enabled && (refreshing || pullOffset.floatValue > 0f)) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(indicatorPadding),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(MaterialTheme.padding.large),
                )
            }
        }
    }
}
