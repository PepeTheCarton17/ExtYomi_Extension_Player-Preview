package mihon.domain.calendar

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** How long ago an update was fetched, at the precision that is useful for its age. */
sealed interface FetchTimeLabel {
    data object JustNow : FetchTimeLabel
    data class MinutesAgo(val minutes: Int) : FetchTimeLabel
    data class HoursAgo(val hours: Int) : FetchTimeLabel

    /** Fetched on an earlier day, whose day header already names the day. */
    data class TimeOfDay(val time: LocalTime) : FetchTimeLabel
}

/**
 * Labels an update fetched at [fetchedAtMillis]: relative while it happened today, the time of day
 * otherwise.
 */
fun fetchTimeLabel(fetchedAtMillis: Long, now: Instant, zone: ZoneId): FetchTimeLabel {
    val fetchedAt = Instant.ofEpochMilli(fetchedAtMillis)
    val elapsedMinutes = Duration.between(fetchedAt, now).toMinutes()
    if (elapsedMinutes < 1) return FetchTimeLabel.JustNow
    if (elapsedMinutes < MINUTES_PER_HOUR) return FetchTimeLabel.MinutesAgo(elapsedMinutes.toInt())

    val fetchedLocal = fetchedAt.atZone(zone)
    if (fetchedLocal.toLocalDate() == now.atZone(zone).toLocalDate()) {
        return FetchTimeLabel.HoursAgo((elapsedMinutes / MINUTES_PER_HOUR).toInt())
    }
    return FetchTimeLabel.TimeOfDay(fetchedLocal.toLocalTime())
}

private const val MINUTES_PER_HOUR = 60
