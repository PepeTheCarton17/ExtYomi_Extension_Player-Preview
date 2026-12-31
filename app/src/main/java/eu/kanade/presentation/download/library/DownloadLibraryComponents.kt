package eu.kanade.presentation.download.library

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.ui.download.library.domain.DownloadTitleSort
import eu.kanade.tachiyomi.ui.download.library.model.DownloadMediaKind
import eu.kanade.tachiyomi.ui.download.library.model.DownloadTitle
import eu.kanade.tachiyomi.ui.download.library.model.DownloadVolume
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

internal object DownloadLibraryColors {
    val foreground = Color(0xFFF8F7FC)

    fun ink(kind: DownloadMediaKind): Color = when (kind) {
        DownloadMediaKind.ANIME -> Color(0xFF09131E)
        DownloadMediaKind.MANGA -> Color(0xFF1B1123)
        DownloadMediaKind.NOVEL -> Color(0xFF0E1F16)
    }

    fun accent(kind: DownloadMediaKind): Color = when (kind) {
        DownloadMediaKind.ANIME -> Color(0xFFAFE3FC)
        DownloadMediaKind.MANGA -> Color(0xFFE5CEF9)
        DownloadMediaKind.NOVEL -> Color(0xFFB7E8C5)
    }

    fun panel(kind: DownloadMediaKind): Color = lerp(ink(kind), accent(kind), 0.09f)

    val imagePlaceholder = Color(0xFF101722)
    val titleSizeBadge = Color(0xE9131724)
    val playBadge = Color(0xBD0B1422)
    val durationBadge = Color(0xD90B1422)
    val progressTrack = Color(0x70000000)

    val artworkScrim = Color(0x400B1420)
    val artworkDurationBadge = Color(0xA6080D16)
    val artworkMenuBackground = Color(0x8C080D16)
    val artworkPlayBackground = Color(0x99080D16)

    val storageInk = Color(0xFF111522)
    val storageNeutral = Color(0xFF727D9D)
    val storageFree = Color(0xFF343E55)
    val storageMuted = Color(0xFFC4CDDF)

    fun storageAccent(kind: DownloadMediaKind): Color = when (kind) {
        DownloadMediaKind.ANIME -> Color(0xFF96DFFF)
        DownloadMediaKind.MANGA -> Color(0xFFDCC1FA)
        DownloadMediaKind.NOVEL -> Color(0xFFB8E6C2)
    }

    fun storageGradientStart(kind: DownloadMediaKind): Color = when (kind) {
        DownloadMediaKind.ANIME -> Color(0xFF163448)
        DownloadMediaKind.MANGA -> Color(0xFF352344)
        DownloadMediaKind.NOVEL -> Color(0xFF1B3828)
    }
}

@Composable
internal fun DownloadArtwork(
    cover: Any,
    kind: DownloadMediaKind,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val base = DownloadLibraryColors.ink(kind)
    val shading = remember(base) {
        Brush.verticalGradient(
            0f to base.copy(alpha = 0.12f),
            0.40f to Color.Transparent,
            0.68f to base.copy(alpha = 0.73f),
            1f to base,
        )
    }
    Box(modifier.background(base)) {
        DownloadCover(cover, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(shading))
        content()
    }
}

@Composable
internal fun DownloadCover(cover: Any, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        AsyncImage(
            model = cover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
internal fun downloadSizeText(bytes: Long?): String =
    if (bytes != null) {
        Formatter.formatFileSize(LocalContext.current, bytes)
    } else {
        stringResource(MR.strings.downloads_size_unavailable)
    }

@Composable
internal fun downloadCountText(kind: DownloadMediaKind, count: Int): String =
    pluralStringResource(
        if (kind == DownloadMediaKind.ANIME) {
            MR.plurals.downloads_episode_count
        } else {
            MR.plurals.downloads_chapter_count
        },
        count,
        count,
    )

@Composable
internal fun downloadTitleCountText(count: Int): String =
    pluralStringResource(MR.plurals.downloads_title_count, count, count)

@Composable
internal fun storageCategoryLabel(kind: DownloadMediaKind): String = stringResource(
    when (kind) {
        DownloadMediaKind.ANIME -> MR.strings.downloads_storage_anime
        DownloadMediaKind.MANGA -> MR.strings.downloads_storage_manga
        DownloadMediaKind.NOVEL -> MR.strings.downloads_storage_novel
    },
)

@Composable
internal fun DownloadMediaTabs(
    kind: DownloadMediaKind,
    enabled: Boolean,
    followsCarousel: Boolean,
    onSelect: (DownloadMediaKind) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (followsCarousel) DownloadLibraryColors.accent(kind) else colors.primary
    val background = if (followsCarousel) DownloadLibraryColors.panel(kind) else colors.surfaceContainer
    val inactiveContent = if (followsCarousel) {
        DownloadLibraryColors.foreground.copy(alpha = 0.78f)
    } else {
        colors.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth().background(background)) {
        HorizontalDivider(color = accent.copy(alpha = 0.16f))
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .selectableGroup(),
        ) {
            DownloadMediaKind.entries.forEach { itemKind ->
                val active = kind == itemKind
                val foreground = if (active) accent else inactiveContent
                val icon: ImageVector = when (itemKind) {
                    DownloadMediaKind.ANIME -> Icons.Outlined.VideoLibrary
                    DownloadMediaKind.MANGA -> Icons.Outlined.Book
                    DownloadMediaKind.NOVEL -> Icons.Outlined.AutoStories
                }
                val label = when (itemKind) {
                    DownloadMediaKind.ANIME -> AYMR.strings.label_anime
                    DownloadMediaKind.MANGA -> AYMR.strings.label_manga
                    DownloadMediaKind.NOVEL -> AYMR.strings.label_novel
                }
                Box(
                    Modifier.weight(1f)
                        .background(if (active) lerp(background, accent, 0.07f) else background)
                        .selectable(active, enabled = enabled, role = Role.Tab) { onSelect(itemKind) }
                        .heightIn(min = 52.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            icon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = foreground,
                        )
                        Text(
                            stringResource(label),
                            style = MaterialTheme.typography.labelLarge,
                            color = foreground,
                        )
                    }
                    if (active) {
                        Box(
                            Modifier.align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(accent),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsSectionHeader(
    title: String,
    count: String,
    onReset: (() -> Unit)?,
    modifier: Modifier = Modifier,
    controlsPerRow: Int = 2,
    controls: @Composable FlowRowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(count, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (onReset != null) {
                TextButton(onClick = onReset) { Text(stringResource(MR.strings.downloads_clear_filters)) }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val minimumWidth = if (controlsPerRow >= 3) 102.dp else 140.dp
            val columns = (maxWidth / (minimumWidth * LocalDensity.current.fontScale))
                .toInt().coerceIn(1, controlsPerRow)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainer,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.28f)),
            ) {
                Box(
                    Modifier.background(
                        Brush.horizontalGradient(
                            listOf(colors.primary.copy(alpha = 0.07f), colors.tertiary.copy(alpha = 0.1f)),
                        ),
                    ),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        maxItemsInEachRow = columns,
                        content = controls,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlowRowScope.DownloadsFilterControl(
    label: String,
    active: Boolean,
    icon: ImageVector,
    compact: Boolean = false,
    options: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.weight(1f).fillMaxHeight()) {
        val shape = MaterialTheme.shapes.medium
        Box(
            Modifier.matchParentSize().background(
                brush = if (active) {
                    Brush.horizontalGradient(listOf(colors.primary, colors.tertiary))
                } else {
                    Brush.horizontalGradient(
                        listOf(
                            colors.surfaceContainerHigh.copy(alpha = 0.72f),
                            colors.surfaceContainerHigh.copy(alpha = 0.48f),
                        ),
                    )
                },
                shape = shape,
            ),
        )
        Surface(
            onClick = { expanded = true },
            color = Color.Transparent,
            contentColor = if (active) colors.onPrimary else colors.onSurface,
            shape = shape,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 16.dp else 18.dp))
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    Icons.Outlined.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(if (compact) 14.dp else 18.dp),
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) { options { expanded = false } }
    }
}

@Composable
internal fun DownloadsFilterMenuHeading(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun DownloadsFilterOption(
    label: String,
    close: () -> Unit,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        modifier = if (selected) Modifier.semantics { this.selected = true } else Modifier,
        trailingIcon = if (selected) ({ Icon(Icons.Outlined.Check, contentDescription = null) }) else null,
        onClick = {
            onClick()
            close()
        },
    )
}

@Composable
internal fun DownloadTitleCard(
    title: DownloadTitle,
    kind: DownloadMediaKind,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val selectLabel = stringResource(MR.strings.downloads_select)
    Surface(
        shape = MaterialTheme.shapes.large,
        border = if (selected) {
            BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        DownloadArtwork(
            cover = title.cover,
            kind = kind,
            modifier = Modifier.fillMaxWidth().aspectRatio(0.68f)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = selectLabel)
                .semantics { this.selected = selected },
        ) {
            if (selected) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(4.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(9.dp),
                color = DownloadLibraryColors.titleSizeBadge,
                contentColor = DownloadLibraryColors.foreground,
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    downloadSizeText(title.bytes),
                    Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(11.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    title.title,
                    color = DownloadLibraryColors.foreground,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    downloadCountText(kind, title.count),
                    color = DownloadLibraryColors.foreground,
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    title.sourceName,
                    color = DownloadLibraryColors.foreground.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!title.inLibrary) {
                    Text(
                        stringResource(MR.strings.downloads_outside_library),
                        style = MaterialTheme.typography.labelSmall,
                        color = DownloadLibraryColors.foreground.copy(alpha = 0.82f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadFeatureCarousel(
    titles: List<DownloadTitle>,
    kind: DownloadMediaKind,
    selected: Set<Long>,
    onTitle: (Long) -> Unit,
    onSelect: (Long) -> Unit,
) {
    if (titles.isEmpty()) return
    val pager = rememberPagerState { titles.size }
    LaunchedEffect(titles.size) {
        if (titles.isNotEmpty() && pager.currentPage > titles.lastIndex) {
            pager.scrollToPage(titles.lastIndex)
        }
    }
    val scope = rememberCoroutineScope()
    val ink = DownloadLibraryColors.ink(kind)
    val accent = DownloadLibraryColors.accent(kind)
    val maxHeight = minOf(400.dp, androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.68f)
    BoxWithConstraints(Modifier.fillMaxWidth().background(ink)) {
        val artworkHeight = minOf(maxWidth, maxHeight)
        val inlineCount = maxWidth >= 320.dp * LocalDensity.current.fontScale
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth(),
            key = { index -> titles.getOrNull(index)?.id ?: index },
        ) { index ->
            titles.getOrNull(index)?.let { title ->
                DownloadFeatureCard(
                    title = title,
                    kind = kind,
                    artworkHeight = artworkHeight,
                    inlineCount = inlineCount,
                    hasIndicators = titles.size > 1,
                    selected = title.id in selected,
                    onClick = { onTitle(title.id) },
                    onLongClick = { onSelect(title.id) },
                )
            }
        }
        if (titles.size > 1) {
            Row(
                Modifier.align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .selectableGroup(),
                horizontalArrangement = Arrangement.Center,
            ) {
                val currentPage = pager.currentPage.coerceIn(0, titles.lastIndex)
                titles.indices.forEach { index ->
                    val active = index == currentPage
                    val label = stringResource(MR.strings.downloads_carousel_position, index + 1, titles.size)
                    Box(
                        modifier = Modifier.size(width = 46.dp, height = 40.dp)
                            .selectable(selected = active, role = Role.Tab) {
                                scope.launch { pager.animateScrollToPage(index) }
                            }
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(width = if (active) 18.dp else 5.dp, height = 5.dp)
                                .background(
                                    if (active) accent else DownloadLibraryColors.foreground.copy(alpha = 0.56f),
                                    CircleShape,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadFeatureCard(
    title: DownloadTitle,
    kind: DownloadMediaKind,
    artworkHeight: Dp,
    inlineCount: Boolean,
    hasIndicators: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val ink = DownloadLibraryColors.ink(kind)
    val accent = DownloadLibraryColors.accent(kind)
    val selectLabel = stringResource(MR.strings.downloads_select)
    Box(
        modifier = Modifier.fillMaxWidth().height(artworkHeight).clipToBounds()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = selectLabel,
                role = Role.Button,
            )
            .semantics { this.selected = selected },
    ) {
        AsyncImage(
            model = title.cover,
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.42f to Color.Transparent,
                    0.75f to ink.copy(alpha = 0.80f),
                    1f to ink,
                ),
            )
                .statusBarsPadding()
                .padding(top = 64.dp),
            contentAlignment = Alignment.BottomStart,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = if (hasIndicators) 40.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selected) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = accent)
                    }
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            title.title,
                            color = DownloadLibraryColors.foreground,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOf(title.sourceName, downloadSizeText(title.bytes)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = DownloadLibraryColors.foreground.copy(alpha = 0.84f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (inlineCount) DownloadFeatureCount(kind, title.count, accent, ink)
                }
                if (!inlineCount) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        DownloadFeatureCount(kind, title.count, accent, ink)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadFeatureCount(
    kind: DownloadMediaKind,
    count: Int,
    accent: Color,
    ink: Color,
) {
    Surface(
        color = accent,
        contentColor = ink,
        shape = CircleShape,
    ) {
        Text(
            downloadCountText(kind, count),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun DownloadStorageCard(
    kind: DownloadMediaKind,
    titleCount: Int,
    itemCount: Int,
    occupied: Long,
    volume: DownloadVolume?,
    onDetails: () -> Unit,
) {
    val accent = DownloadLibraryColors.storageAccent(kind)
    val label = stringResource(MR.strings.downloads_storage_details)
    Surface(
        onClick = onDetails,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        shape = MaterialTheme.shapes.extraLarge,
        color = DownloadLibraryColors.storageInk,
        contentColor = DownloadLibraryColors.foreground,
    ) {
        Column(
            Modifier
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            DownloadLibraryColors.storageGradientStart(kind),
                            DownloadLibraryColors.storageInk,
                        ),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Storage, contentDescription = null, modifier = Modifier.size(18.dp), tint = accent)
                Text(
                    stringResource(MR.strings.downloads_storage_heading),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                Surface(color = accent.copy(alpha = 0.16f), contentColor = accent, shape = CircleShape) {
                    Row(
                        Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            stringResource(MR.strings.downloads_view_storage),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BannerValue(
                    label = storageCategoryLabel(kind),
                    value = downloadSizeText(occupied),
                    color = accent,
                    modifier = Modifier.weight(1f),
                )
                BannerValue(
                    label = stringResource(MR.strings.downloads_volume_free),
                    value = downloadSizeText(volume?.availableBytes),
                    color = DownloadLibraryColors.foreground,
                    modifier = Modifier.weight(1f),
                )
            }
            storageUsage(volume, occupied)?.let { StorageBar(it, accent) }
            Text(
                "${downloadTitleCountText(titleCount)} · ${downloadCountText(kind, itemCount)}",
                color = DownloadLibraryColors.storageMuted,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
internal fun BannerValue(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = DownloadLibraryColors.storageMuted, style = MaterialTheme.typography.labelMedium)
        Text(value, color = color, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

internal data class DownloadStorageUsage(val downloads: Long?, val otherUsed: Long, val free: Long) {
    val used: Long get() = otherUsed + (downloads ?: 0L)
}

internal fun storageUsage(volume: DownloadVolume?, occupied: Long?): DownloadStorageUsage? {
    val total = volume?.totalBytes?.takeIf { it > 0L } ?: return null
    val free = volume.availableBytes?.takeIf { it in 0L..total } ?: return null
    val used = total - free
    val downloads = occupied?.takeIf { it in 0L..used }
    return DownloadStorageUsage(downloads, used - (downloads ?: 0L), free)
}

@Composable
internal fun StorageBar(usage: DownloadStorageUsage, accent: Color) {
    Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
        val downloads = usage.downloads ?: 0L
        for ((bytes, color) in listOf(
            downloads to accent,
            usage.otherUsed to DownloadLibraryColors.storageNeutral,
            usage.free to DownloadLibraryColors.storageFree,
        )) {
            if (bytes > 0) Box(Modifier.weight(bytes.toFloat()).fillMaxHeight().background(color))
        }
    }
}

@Composable
internal fun DownloadTitleSort.label(): String = when (this) {
    DownloadTitleSort.TITLE -> stringResource(MR.strings.downloads_sort_title)
    DownloadTitleSort.RECENT -> stringResource(MR.strings.downloads_sort_recent)
    DownloadTitleSort.SIZE -> stringResource(MR.strings.downloads_sort_size)
    DownloadTitleSort.COUNT -> stringResource(MR.strings.downloads_sort_count)
}
