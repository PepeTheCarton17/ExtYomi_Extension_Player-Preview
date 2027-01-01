package eu.kanade.presentation.download.library

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind

@Composable
internal fun DownloadedThumbnailImage(
    fallback: Any,
    thumbnail: Any?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var thumbnailFailed by remember(thumbnail) { mutableStateOf(false) }
    Box(
        modifier
            .clip(RectangleShape)
            .background(
                if (thumbnail == null || thumbnailFailed) {
                    Color.Transparent
                } else {
                    DownloadLibraryColors.imagePlaceholder
                },
            ),
    ) {
        if (thumbnail == null || thumbnailFailed) {
            AsyncImage(
                model = fallback,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = contentScale,
            )
        }
        if (thumbnail != null && !thumbnailFailed) {
            AsyncImage(
                model = thumbnail,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = contentScale,
                onError = { thumbnailFailed = true },
            )
        }
    }
}

@Composable
internal fun DownloadedEpisodeThumbnail(
    cover: Any,
    preview: Any?,
    duration: Long?,
    showPlay: Boolean,
    progress: Float?,
) {
    val colors = MaterialTheme.colorScheme
    val width = if (LocalDensity.current.fontScale > 1.25f) 96.dp else 124.dp
    Box(Modifier.width(width).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small)) {
        DownloadedThumbnailImage(
            fallback = cover,
            thumbnail = preview,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
        )
        if (showPlay) {
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                shape = CircleShape,
                color = DownloadLibraryColors.playBadge,
                contentColor = DownloadLibraryColors.foreground,
            ) {
                Icon(Icons.Outlined.PlayArrow, null, modifier = Modifier.padding(4.dp).size(14.dp))
            }
        }
        duration?.let {
            Surface(
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                shape = MaterialTheme.shapes.extraSmall,
                color = DownloadLibraryColors.durationBadge,
                contentColor = DownloadLibraryColors.foreground,
            ) {
                Text(
                    DateUtils.formatElapsedTime(it / 1000),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        progress?.let { bar ->
            LinearProgressIndicator(
                progress = { bar },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                drawStopIndicator = {},
                gapSize = 0.dp,
                color = colors.primary,
                trackColor = DownloadLibraryColors.progressTrack,
            )
        }
    }
}

@Composable
internal fun DownloadedEntryArtwork(
    cover: Any,
    preview: Any?,
    title: String?,
    duration: String?,
    showPlay: Boolean,
    compact: Boolean,
    kind: DownloadMediaKind,
    actions: (@Composable () -> Unit)?,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minimum = if (compact) 130.dp else 160.dp
        val minHeight = (94.dp * LocalDensity.current.fontScale).coerceAtLeast(minimum)
        val height = (maxWidth / 1.82f).coerceIn(minHeight, maxOf(minHeight, 240.dp))
        Box(Modifier.fillMaxWidth().height(height).background(DownloadLibraryColors.imagePlaceholder)) {
            AsyncImage(
                model = preview ?: cover,
                contentDescription = null,
                modifier = Modifier.matchParentSize().blur(20.dp),
                contentScale = ContentScale.Crop,
            )
            Box(Modifier.matchParentSize().background(DownloadLibraryColors.artworkScrim))
            DownloadedThumbnailImage(
                fallback = cover,
                thumbnail = preview,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
            val ink = DownloadLibraryColors.ink(kind)
            // Same fade as the title hero above the list, which the card's panel copies.
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0.42f to Color.Transparent,
                        0.75f to ink.copy(alpha = 0.80f),
                        1f to ink,
                    ),
                ),
            )
            if (title != null) {
                if (duration != null) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                        shape = MaterialTheme.shapes.small,
                        color = DownloadLibraryColors.artworkDurationBadge,
                        contentColor = DownloadLibraryColors.foreground,
                    ) {
                        Text(
                            duration,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                if (actions != null) {
                    Box(Modifier.align(Alignment.TopEnd).padding(2.dp), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = CircleShape,
                            color = DownloadLibraryColors.artworkMenuBackground,
                            contentColor = DownloadLibraryColors.foreground,
                        ) {
                            actions()
                        }
                    }
                }
                if (showPlay) {
                    Surface(
                        modifier = Modifier.align(Alignment.Center),
                        shape = CircleShape,
                        color = DownloadLibraryColors.artworkPlayBackground,
                        contentColor = DownloadLibraryColors.foreground,
                        border = BorderStroke(1.dp, DownloadLibraryColors.foreground.copy(alpha = 0.38f)),
                    ) {
                        Icon(
                            Icons.Outlined.PlayArrow,
                            null,
                            modifier = Modifier.padding(10.dp).size(20.dp),
                        )
                    }
                }
                Text(
                    title,
                    modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 9.dp),
                    style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = DownloadLibraryColors.foreground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
