package eu.kanade.presentation.updates.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import mihon.domain.calendar.DayLabel
import mihon.domain.calendar.WeekLabel
import tachiyomi.i18n.MR
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Today's date, captured when the screen is shown. */
@Composable
fun rememberToday(): LocalDate = remember { LocalDate.now() }

/** How much of a date [dayLabelText] writes when the day has no name of its own. */
enum class DayLabelStyle {
    /** "Saturday, Dec 20" */
    FULL,

    /** "Sat, Dec 20" */
    SHORT,
}

@Composable
fun dayLabelText(label: DayLabel, style: DayLabelStyle): String {
    return when (label) {
        DayLabel.Today -> stringResource(MR.strings.relative_time_today)
        DayLabel.Tomorrow -> stringResource(TLMR.strings.upcoming_tomorrow)
        DayLabel.Yesterday -> stringResource(TLMR.strings.upcoming_yesterday)
        is DayLabel.OnDate -> {
            val pattern = when (style) {
                DayLabelStyle.FULL -> "EEEE d MMM"
                DayLabelStyle.SHORT -> "EEE d MMM"
            }
            formatDate(label.date, pattern)
        }
    }
}

@Composable
fun weekLabelText(label: WeekLabel): String {
    return when (label) {
        WeekLabel.ThisWeek -> stringResource(TLMR.strings.upcoming_this_week)

        WeekLabel.NextWeek -> stringResource(TLMR.strings.upcoming_next_week)

        WeekLabel.LastWeek -> stringResource(TLMR.strings.upcoming_last_week)

        is WeekLabel.StartingOn -> {
            val weekStart = formatDate(label.weekStart, "d MMM")
            stringResource(TLMR.strings.upcoming_week_of, weekStart)
        }
    }
}

/** The days a week covers, e.g. "14 - 20 Dec", collapsing the month when both ends share it. */
@Composable
fun weekRangeText(start: LocalDate, end: LocalDate): String {
    val locale = Locale.getDefault()
    return if (start.month == end.month && start.year == end.year) {
        val day = DateTimeFormatter.ofPattern("d", locale).format(start)
        "$day - ${formatDate(end, "d MMM", locale)}"
    } else {
        "${formatDate(start, "d MMM", locale)} - ${formatDate(end, "d MMM", locale)}"
    }
}

private fun formatDate(date: LocalDate, pattern: String, locale: Locale = Locale.getDefault()): String {
    return DateTimeFormatter.ofPattern(pattern, locale)
        .format(date)
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

/** Section title for a week, e.g. "This week" next to its date range. */
@Composable
fun UpdatesWeekHeader(
    title: String,
    range: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(top = 20.dp, bottom = 4.dp),
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = range,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val HIGHLIGHT_ANIMATION_MILLIS = 300
private val HighlightOutset = 8.dp

/**
 * Title for a day inside a week, with the number of titles released that day in a small pill.
 *
 * @param highlighted flashes the header with the primary container color to draw the eye after a jump.
 */
@Composable
fun UpdatesDayHeader(
    title: String,
    count: Int,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(top = 12.dp, bottom = 4.dp),
) {
    val scheme = MaterialTheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (highlighted) scheme.primaryContainer else scheme.primaryContainer.copy(alpha = 0f),
        animationSpec = tween(HIGHLIGHT_ANIMATION_MILLIS),
        label = "dayHeaderBackground",
    )
    val textColor by animateColorAsState(
        targetValue = if (highlighted) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        animationSpec = tween(HIGHLIGHT_ANIMATION_MILLIS),
        label = "dayHeaderText",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding)
            // Drawn past the bounds so the flash never shifts the header against the cards around it.
            .drawBehind {
                val inset = HighlightOutset.toPx()
                drawRoundRect(
                    color = background,
                    topLeft = Offset(-inset, -inset / 2),
                    size = Size(size.width + inset * 2, size.height + inset),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                )
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = textColor,
        )
        Text(
            text = count.toString(),
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(horizontal = 8.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
        )
    }
}
