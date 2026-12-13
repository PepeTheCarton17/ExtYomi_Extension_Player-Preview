package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.viewer.text.novelThemeColors
import eu.kanade.tachiyomi.util.system.isNightMode
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import android.graphics.Color as AndroidColor

/** The novel-viewer color the picker edits. */
internal enum class NovelColorTarget(val titleRes: StringResource) {
    Background(AYMR.strings.novel_color_background),
    Text(AYMR.strings.novel_color_text),
}

/**
 * The recent/pinned color lists the color picker shows. They are stored as comma-separated unsigned
 * ARGB values so the preference stays a plain string.
 */
internal object NovelColorPalette {

    const val MAX_HISTORY = 5
    const val MAX_PINNED = 3

    fun parse(value: String): List<Int> = value
        .split(',')
        .mapNotNull { entry -> entry.trim().toLongOrNull()?.toInt() }
        .distinct()

    fun encode(colors: List<Int>): String = colors.joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() }

    /** Adds [color] to the recent list, dropping the oldest entry and keeping pinned colors out of it. */
    fun withHistory(history: List<Int>, pinned: List<Int>, color: Int): List<Int> =
        (listOf(color) + history)
            .filter { it !in pinned }
            .distinct()
            .take(MAX_HISTORY)

    fun togglePin(pinned: List<Int>, color: Int): List<Int> = when {
        color in pinned -> pinned - color
        pinned.size < MAX_PINNED -> pinned + color
        else -> pinned
    }

    /** ARGB int as the unsigned decimal written to `novelBackgroundColor`/`novelTextColor`. */
    fun toPreference(color: Int): Long = color.toLong() and 0xFFFFFFFFL

    fun toHex(color: Int): String = "#" + (color and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

    fun parseHex(value: String): Int? {
        val digits = value.removePrefix("#")
        if (digits.length != 6) return null
        if (digits.any { it.digitToIntOrNull(16) == null }) return null
        return (0xFF000000L or digits.toLong(16)).toInt()
    }
}

/**
 * A hue wheel with a saturation/value square inside it, drawn with [Canvas] so no extra dependency is
 * needed. Touches on the ring set the hue, touches inside the square set saturation (x) and value (y).
 */
@Composable
internal fun NovelColorWheel(
    color: Int,
    onColorChange: (Int) -> Unit,
    holeColor: Color,
    modifier: Modifier = Modifier,
) {
    // Hue is kept apart from the color because it can't be recovered from a grey or black value, and
    // losing it would make the ring marker jump while dragging the square.
    var hue by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(0f) }
    var value by remember { mutableFloatStateOf(0f) }
    val currentOnColorChange by rememberUpdatedState(onColorChange)

    // The color this wheel last emitted; used to ignore the recomposition it causes, so the drag
    // isn't fought by the round trip through 8-bit RGB.
    var lastEmitted by remember { mutableIntStateOf(color) }

    LaunchedEffect(color) {
        if (color == lastEmitted) return@LaunchedEffect
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(color, hsv)
        if (hsv[1] > 0f) hue = hsv[0]
        saturation = hsv[1]
        value = hsv[2]
        lastEmitted = color
    }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val geometry = wheelGeometry(size.width.toFloat(), size.height.toFloat())
                val target = geometry.hitTarget(down.position) ?: return@awaitEachGesture
                fun update(position: Offset) {
                    when (target) {
                        WheelTarget.HUE -> hue = geometry.hueAt(position)
                        WheelTarget.SATURATION_VALUE -> {
                            saturation = geometry.saturationAt(position)
                            value = geometry.valueAt(position)
                        }
                    }
                    val newColor = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
                    lastEmitted = newColor
                    currentOnColorChange(newColor)
                }
                update(down.position)
                down.consume()
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    update(change.position)
                    change.consume()
                }
            }
        },
    ) {
        val geometry = wheelGeometry(size.width, size.height)
        val center = geometry.center
        val ringRadius = geometry.radius

        drawCircle(
            brush = Brush.sweepGradient(hueWheelColors()),
            radius = ringRadius,
            center = center,
        )
        // Punch the middle out so only the ring stays visible over the dialog surface.
        drawCircle(
            color = holeColor,
            radius = ringRadius - geometry.ringWidth,
            center = center,
        )

        val angle = Math.toRadians(hue.toDouble())
        val markerRadius = ringRadius - geometry.ringWidth / 2f
        drawCircle(
            color = Color.White,
            radius = geometry.ringWidth * MARKER_RADIUS_FRACTION,
            center = Offset(
                center.x + (cos(angle) * markerRadius).toFloat(),
                center.y + (sin(angle) * markerRadius).toFloat(),
            ),
            style = Stroke(width = geometry.ringWidth * MARKER_STROKE_FRACTION),
        )

        val squareSize = Size(geometry.squareSide, geometry.squareSide)
        drawRect(
            brush = Brush.horizontalGradient(
                listOf(Color.White, Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))),
            ),
            topLeft = geometry.squareTopLeft,
            size = squareSize,
        )
        drawRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)),
            topLeft = geometry.squareTopLeft,
            size = squareSize,
        )

        val markerCenter = Offset(
            geometry.squareTopLeft.x + saturation * geometry.squareSide,
            geometry.squareTopLeft.y + (1f - value) * geometry.squareSide,
        )
        drawCircle(
            color = Color.White,
            radius = geometry.squareSide * SQUARE_MARKER_RADIUS_FRACTION,
            center = markerCenter,
            style = Stroke(width = geometry.squareSide * SQUARE_MARKER_STROKE_FRACTION),
        )
        drawCircle(
            color = Color.Black,
            radius = geometry.squareSide * SQUARE_MARKER_RADIUS_FRACTION * 2f,
            center = markerCenter,
            style = Stroke(width = geometry.squareSide * SQUARE_MARKER_STROKE_FRACTION),
        )
    }
}

/** A color picker with the wheel, a hex field, a text preview and the recent/pinned colors. */
@Composable
internal fun NovelColorPickerDialog(
    target: NovelColorTarget,
    currentBackground: Int,
    currentText: Int,
    historyColors: List<Int>,
    pinnedColors: List<Int>,
    themeColors: List<Int>,
    onTogglePin: (Int) -> Unit,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialColor = if (target == NovelColorTarget.Background) currentBackground else currentText
    var selected by remember { mutableIntStateOf(initialColor) }
    val isBackground = target == NovelColorTarget.Background
    val isPinned = selected in pinnedColors

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxHeight(0.85f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(MaterialTheme.padding.large),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                Text(text = stringResource(target.titleRes), style = MaterialTheme.typography.titleMedium)

                NovelColorWheel(
                    color = selected,
                    onColorChange = { selected = it },
                    holeColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .sizeIn(maxWidth = 260.dp, maxHeight = 260.dp)
                        .fillMaxWidth()
                        .padding(horizontal = MaterialTheme.padding.large)
                        .aspectRatio(1f),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    HexColorField(
                        color = selected,
                        onColorChange = { selected = it },
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { onTogglePin(selected) },
                        enabled = isPinned || pinnedColors.size < NovelColorPalette.MAX_PINNED,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PushPin,
                            contentDescription = stringResource(
                                if (isPinned) AYMR.strings.novel_color_pinned else AYMR.strings.novel_color_pin,
                            ),
                            tint = if (isPinned) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                // What the reader will see: the edited color against the other one.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(Color(if (isBackground) selected else currentBackground))
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = MaterialTheme.shapes.medium,
                        )
                        .padding(MaterialTheme.padding.medium),
                ) {
                    Text(
                        text = PREVIEW_TEXT,
                        color = Color(if (isBackground) currentText else selected),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }

                if (themeColors.isNotEmpty()) {
                    Text(
                        text = stringResource(AYMR.strings.novel_color_theme),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ColorSwatches(
                        colors = themeColors,
                        pinnedColors = emptyList(),
                        selected = selected,
                        onSelect = { selected = it },
                    )
                }

                if (pinnedColors.isNotEmpty()) {
                    Text(
                        text = stringResource(AYMR.strings.novel_color_pinned),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ColorSwatches(
                        colors = pinnedColors,
                        pinnedColors = pinnedColors,
                        selected = selected,
                        onSelect = { selected = it },
                    )
                }

                if (historyColors.isNotEmpty()) {
                    Text(
                        text = stringResource(AYMR.strings.novel_color_recent),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ColorSwatches(
                        colors = historyColors,
                        pinnedColors = pinnedColors,
                        selected = selected,
                        onSelect = { selected = it },
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(MR.strings.action_cancel))
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = { onConfirm(selected) }) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorSwatches(
    colors: List<Int>,
    pinnedColors: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        colors.forEach { color ->
            ColorSwatch(
                color = color,
                selected = color == selected,
                pinned = color in pinnedColors,
                onClick = { onSelect(color) },
            )
        }
    }
}

@Composable
private fun ColorSwatch(
    color: Int,
    selected: Boolean,
    pinned: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            // 48 dp is the minimum touch target, not a visual size.
            .size(48.dp)
            .clip(CircleShape)
            .background(Color(color))
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = NovelColorPalette.toHex(color) },
        contentAlignment = Alignment.Center,
    ) {
        if (pinned) {
            Box(
                modifier = Modifier
                    .size(MaterialTheme.padding.large)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.PushPin,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(MaterialTheme.padding.medium),
                )
            }
        }
    }
}

@Composable
internal fun HexColorField(
    color: Int,
    onColorChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(color) { mutableStateOf(NovelColorPalette.toHex(color)) }
    var isError by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            val sanitized = input
                .uppercase()
                .filter { it.isDigit() || it in 'A'..'F' || it == '#' }
                .take(7)
            text = sanitized
            val parsed = NovelColorPalette.parseHex(sanitized)
            isError = parsed == null && sanitized.length > 1
            if (parsed != null) onColorChange(parsed)
        },
        singleLine = true,
        isError = isError,
        label = { Text(text = stringResource(AYMR.strings.novel_color_hex)) },
        modifier = modifier,
    )
}

// Geometry of the wheel, as fractions of its radius. Not visual tokens: they define the control.
private const val RING_FRACTION = 0.16f
private const val SQUARE_SCALE = 1.3f
private const val MARKER_RADIUS_FRACTION = 0.34f
private const val MARKER_STROKE_FRACTION = 0.12f
private const val SQUARE_MARKER_RADIUS_FRACTION = 0.05f
private const val SQUARE_MARKER_STROKE_FRACTION = 0.02f

// A short sample is enough to judge contrast and needs no translation.
private const val PREVIEW_TEXT = "AaBbCc 123"

private enum class WheelTarget { HUE, SATURATION_VALUE }

private class WheelGeometry(
    val center: Offset,
    val radius: Float,
    val ringWidth: Float,
    val squareTopLeft: Offset,
    val squareSide: Float,
) {
    fun hitTarget(position: Offset): WheelTarget? {
        val distance = hypot(position.x - center.x, position.y - center.y)
        if (distance in (radius - ringWidth)..radius) return WheelTarget.HUE
        val squareRight = squareTopLeft.x + squareSide
        val squareBottom = squareTopLeft.y + squareSide
        if (position.x in squareTopLeft.x..squareRight && position.y in squareTopLeft.y..squareBottom) {
            return WheelTarget.SATURATION_VALUE
        }
        return null
    }

    /** Hue in degrees, measured clockwise from 3 o'clock like the sweep gradient. */
    fun hueAt(position: Offset): Float {
        val degrees = Math.toDegrees(
            atan2((position.y - center.y).toDouble(), (position.x - center.x).toDouble()),
        ).toFloat()
        return (degrees + 360f) % 360f
    }

    fun saturationAt(position: Offset): Float =
        ((position.x - squareTopLeft.x) / squareSide).coerceIn(0f, 1f)

    fun valueAt(position: Offset): Float =
        1f - ((position.y - squareTopLeft.y) / squareSide).coerceIn(0f, 1f)
}

private fun wheelGeometry(width: Float, height: Float): WheelGeometry {
    val radius = min(width, height) / 2f
    val ringWidth = radius * RING_FRACTION
    val center = Offset(width / 2f, height / 2f)
    val squareSide = (radius - ringWidth) * SQUARE_SCALE
    return WheelGeometry(
        center = center,
        radius = radius,
        ringWidth = ringWidth,
        squareTopLeft = Offset(center.x - squareSide / 2f, center.y - squareSide / 2f),
        squareSide = squareSide,
    )
}

private fun hueWheelColors(): List<Color> = List(25) { index ->
    Color(AndroidColor.HSVToColor(floatArrayOf(index * 15f, 1f, 1f)))
}

/** Novel background/text colors, shown in the reader's General page next to the reader theme. */
@Composable
internal fun NovelColorsSection(screenModel: ReaderSettingsScreenModel) {
    val context = LocalContext.current
    val backgroundPreference by screenModel.preferences.novelBackgroundColor().collectAsState()
    val textPreference by screenModel.preferences.novelTextColor().collectAsState()
    val historyPreference by screenModel.preferences.novelColorHistory().collectAsState()
    val pinnedPreference by screenModel.preferences.novelPinnedColors().collectAsState()
    val readerTheme by screenModel.preferences.readerTheme().collectAsState()
    var colorTarget by remember { mutableStateOf<NovelColorTarget?>(null) }

    val isNightMode = context.isNightMode()
    val (themeBackground, themeText) = novelThemeColors(readerTheme, isNightMode)
    val resolvedBackground = if (backgroundPreference != 0L) backgroundPreference.toInt() else themeBackground
    val resolvedText = if (textPreference != 0L) textPreference.toInt() else themeText
    val history = remember(historyPreference) { NovelColorPalette.parse(historyPreference) }
    val pinned = remember(pinnedPreference) { NovelColorPalette.parse(pinnedPreference) }

    HeadingItem(AYMR.strings.novel_colors)
    ColorSettingRow(
        label = stringResource(AYMR.strings.novel_color_background),
        color = resolvedBackground,
        onClick = { colorTarget = NovelColorTarget.Background },
    )
    ColorSettingRow(
        label = stringResource(AYMR.strings.novel_color_text),
        color = resolvedText,
        onClick = { colorTarget = NovelColorTarget.Text },
    )
    Column(modifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal)) {
        Text(
            text = stringResource(AYMR.strings.novel_color_saved_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = {
                screenModel.preferences.novelBackgroundColor().set(0L)
                screenModel.preferences.novelTextColor().set(0L)
            },
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(text = stringResource(AYMR.strings.novel_color_reset))
        }
    }

    colorTarget?.let { target ->
        val themeColors = listOf(0, 1, 2, 4)
            .map { theme ->
                val (themeBackgroundColor, themeTextColor) = novelThemeColors(theme, isNightMode)
                if (target == NovelColorTarget.Background) themeBackgroundColor else themeTextColor
            }
            .distinct()
        NovelColorPickerDialog(
            target = target,
            currentBackground = resolvedBackground,
            currentText = resolvedText,
            historyColors = history,
            pinnedColors = pinned,
            themeColors = themeColors,
            onTogglePin = { color ->
                val updated = NovelColorPalette.togglePin(pinned, color)
                screenModel.preferences.novelPinnedColors().set(NovelColorPalette.encode(updated))
            },
            onConfirm = { color ->
                val targetPreference = when (target) {
                    NovelColorTarget.Background -> screenModel.preferences.novelBackgroundColor()
                    NovelColorTarget.Text -> screenModel.preferences.novelTextColor()
                }
                targetPreference.set(NovelColorPalette.toPreference(color))
                screenModel.preferences.novelColorHistory().set(
                    NovelColorPalette.encode(NovelColorPalette.withHistory(history, pinned, color)),
                )
                colorTarget = null
            },
            onDismiss = { colorTarget = null },
        )
    }
}

@Composable
internal fun ColorSettingRow(
    label: String,
    color: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = SettingsItemsPaddings.Vertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Box(
            modifier = Modifier
                .size(MaterialTheme.padding.large)
                .clip(CircleShape)
                .background(Color(color))
                .border(width = 1.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = CircleShape),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
