package eu.kanade.presentation.updates.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

// Tinted with the surface instead of black, so the texts and icons keep the colors of the theme.
private const val BLUR_SCRIM_ALPHA = 0.7f
private val CoverBlur = 32.dp

/** What a compact row is drawn on: a plain surface or the blurred [cover], shaped for its [position] in the day. */
@Composable
internal fun CompactRowSurface(
    cover: Any?,
    design: CompactRowDesign,
    position: DayPosition,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    Box(modifier = modifier.fillMaxWidth().clip(design.rowShape(position)).background(surface)) {
        if (design.blurredBackground) {
            BlurredCompactCover(
                cover = cover,
                scrim = surface.copy(alpha = BLUR_SCRIM_ALPHA),
                modifier = Modifier.matchParentSize(),
            )
        }
        content()
        if (design.hasDivider(position)) {
            HorizontalDivider(modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** The cover blurred over the whole area, under a [scrim] that keeps what is drawn on top readable. */
@Composable
private fun BlurredCompactCover(cover: Any?, scrim: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        // Below API 31 there is no blur; the scrim alone keeps the text readable.
        val blur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(CoverBlur) else Modifier
        AsyncImage(
            model = cover,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().then(blur),
            contentScale = ContentScale.Crop,
        )
        Box(modifier = Modifier.fillMaxSize().background(scrim))
    }
}
