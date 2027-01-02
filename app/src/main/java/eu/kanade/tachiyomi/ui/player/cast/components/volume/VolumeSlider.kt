package eu.kanade.tachiyomi.ui.player.cast.components.volume

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * A thick Material slider for the volume. It ticks every 10 % so the finger feels where it is;
 * while [muted] it keeps showing the level, greyed out.
 */
@Composable
internal fun VolumeSlider(
    level: Float,
    muted: Boolean,
    onLevelChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val currentLevel = rememberUpdatedState(level)
    val interactionSource = remember { MutableInteractionSource() }
    val colors = if (muted) {
        SliderDefaults.colors(
            thumbColor = MaterialTheme.colorScheme.outline,
            activeTrackColor = MaterialTheme.colorScheme.outline,
        )
    } else {
        SliderDefaults.colors()
    }
    val state = rememberSliderState(
        value = level,
        steps = SLIDER_STEPS,
        trackRange = 0f..1f,
    )
    state.value = level
    Slider(
        state = state,
        onValueChange = { target: Float ->
            if ((target * 10).toInt() != (currentLevel.value * 10).toInt()) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onLevelChange(target)
        },
        onValueChangeFinished = onChangeFinished,
        colors = colors,
        interactionSource = interactionSource,
        modifier = modifier,
    )
}

/** The speaker icon for [volume], crossed out when muted or silent. */
internal fun volumeIcon(volume: Float, muted: Boolean): ImageVector = when {
    muted || volume == 0f -> Icons.AutoMirrored.Filled.VolumeOff
    volume < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
    else -> Icons.AutoMirrored.Filled.VolumeUp
}

private const val SLIDER_STEPS = 9
