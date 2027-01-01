package mihon.domain.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

/** How a single day is named in date headers: a nearby day by name, any other by its date. */
sealed interface DayLabel {
    data object Today : DayLabel
    data object Tomorrow : DayLabel
    data object Yesterday : DayLabel
    data class OnDate(val date: LocalDate) : DayLabel
}

/** How a week is named in section headers, relative to the week that contains today. */
sealed interface WeekLabel {
    data object ThisWeek : WeekLabel
    data object NextWeek : WeekLabel
    data object LastWeek : WeekLabel
    data class StartingOn(val weekStart: LocalDate) : WeekLabel
}

fun dayLabel(date: LocalDate, today: LocalDate): DayLabel {
    return when (ChronoUnit.DAYS.between(today, date)) {
        0L -> DayLabel.Today
        1L -> DayLabel.Tomorrow
        -1L -> DayLabel.Yesterday
        else -> DayLabel.OnDate(date)
    }
}

fun weekLabel(date: LocalDate, today: LocalDate, firstDayOfWeek: DayOfWeek): WeekLabel {
    val weekStart = date.startOfWeek(firstDayOfWeek)
    val todayWeekStart = today.startOfWeek(firstDayOfWeek)
    return when (ChronoUnit.DAYS.between(todayWeekStart, weekStart)) {
        0L -> WeekLabel.ThisWeek
        DAYS_PER_WEEK.toLong() -> WeekLabel.NextWeek
        -DAYS_PER_WEEK.toLong() -> WeekLabel.LastWeek
        else -> WeekLabel.StartingOn(weekStart)
    }
}

fun LocalDate.startOfWeek(firstDayOfWeek: DayOfWeek): LocalDate {
    return with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
}

/** The seven days of the week that contains this date. */
fun LocalDate.weekDays(firstDayOfWeek: DayOfWeek): List<LocalDate> {
    val start = startOfWeek(firstDayOfWeek)
    return List(DAYS_PER_WEEK) { start.plusDays(it.toLong()) }
}

/** First day of the week for [locale], as used by the date headers of the calendar views. */
fun firstDayOfWeekOf(locale: Locale = Locale.getDefault()): DayOfWeek {
    return WeekFields.of(locale).firstDayOfWeek
}

const val DAYS_PER_WEEK = 7
