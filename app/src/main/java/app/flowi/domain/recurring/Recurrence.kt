package app.flowi.domain.recurring

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class Frequency(val key: String) {
    DAILY("daily"), WEEKLY("weekly"), MONTHLY("monthly"), YEARLY("yearly");

    companion object {
        fun of(key: String): Frequency = entries.firstOrNull { it.key == key } ?: MONTHLY
    }
}

/**
 * When a recurring entry happens. Pure date arithmetic on [LocalDate] (no
 * times, so no time zone or DST effects).
 *
 * - Daily: [start], then every [interval] days.
 * - Weekly: every [interval] weeks on [weekday] (1 = Monday … 7), from the
 *   first such day on or after [start].
 * - Monthly: day [monthDay] of every [interval]-th month from [start]'s
 *   month; in shorter months the last day (31 → 30 Apr, 28/29 Feb), like
 *   the budget reset day. A day before [start] in the first month is skipped.
 * - Yearly: [start]'s day and month every [interval] years; 29 Feb falls on
 *   28 Feb in other years.
 *
 * At most [maxCount] dates (counted from the first one), none after [end].
 */
data class Schedule(
    val frequency: Frequency,
    val start: LocalDate,
    val interval: Int = 1,
    val weekday: Int = start.dayOfWeek.value,
    val monthDay: Int = start.dayOfMonth,
    val end: LocalDate? = null,
    val maxCount: Int? = null,
) {
    init {
        require(interval in 1..MAX_INTERVAL) { "interval must be 1..$MAX_INTERVAL" }
        require(weekday in 1..7) { "weekday must be 1..7" }
        require(monthDay in 1..31) { "monthDay must be 1..31" }
        require(maxCount == null || maxCount >= 1) { "maxCount must be positive" }
    }

    /** Every date of the schedule, in order (stops at [end] and [maxCount]; may be infinite). */
    fun dates(): Sequence<LocalDate> {
        val raw = when (frequency) {
            Frequency.DAILY -> generateSequence(start) { it.plusDays(interval.toLong()) }
            Frequency.WEEKLY -> {
                val first = start.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(weekday)))
                generateSequence(first) { it.plusWeeks(interval.toLong()) }
            }
            Frequency.MONTHLY -> {
                val m0 = YearMonth.from(start)
                generateSequence(0L) { it + 1 }
                    .map { k -> m0.plusMonths(k * interval).let { ym -> ym.atDay(minOf(monthDay, ym.lengthOfMonth())) } }
                    .filter { !it.isBefore(start) }
            }
            Frequency.YEARLY -> generateSequence(0L) { it + 1 }.map { k ->
                val ym = YearMonth.of(start.year, start.month).plusYears(k * interval)
                ym.atDay(minOf(start.dayOfMonth, ym.lengthOfMonth()))
            }
        }
        // years beyond 9999 cannot be shown or stored as yyyy-MM-dd
        var s = raw.takeWhile { it.year <= 9999 }
        end?.let { e -> s = s.takeWhile { !it.isAfter(e) } }
        maxCount?.let { n -> s = s.take(n) }
        return s
    }

    /** Dates in [from]..[to] (both inclusive). */
    fun between(from: LocalDate, to: LocalDate): List<LocalDate> =
        if (from.isAfter(to)) emptyList() else dates().dropWhile { it.isBefore(from) }.takeWhile { !it.isAfter(to) }.toList()

    /** The first date after [date], or null when the schedule has ended. */
    fun nextAfter(date: LocalDate): LocalDate? = dates().firstOrNull { it.isAfter(date) }

    companion object {
        const val MAX_INTERVAL = 999

        /** Whole days from [from] to [to]. */
        fun daysBetween(from: LocalDate, to: LocalDate): Long = ChronoUnit.DAYS.between(from, to)
    }
}

/**
 * What a catch-up run must create for one rule: the dates after
 * [generatedUntil] (or from the start) up to [today], minus what was already
 * handled ([alreadyHandled] dates count toward [Schedule.maxCount]).
 */
object CatchUp {
    fun due(schedule: Schedule, generatedUntil: LocalDate?, today: LocalDate, alreadyHandled: Int): List<LocalDate> {
        val from = generatedUntil?.plusDays(1)?.let { maxOf(it, schedule.start) } ?: schedule.start
        val open = schedule.copy(maxCount = null)
        var dates = open.between(from, today)
        schedule.maxCount?.let { n ->
            // the count covers every date handled before plus the new ones
            dates = dates.take((n - alreadyHandled).coerceAtLeast(0))
        }
        return dates
    }
}

/** auto: the entry is added on its date; ask: it waits in the inbox on Home. */
enum class RuleMode(val key: String) {
    AUTO("auto"), ASK("ask");

    companion object {
        fun of(key: String): RuleMode = if (key == ASK.key) ASK else AUTO
    }
}

enum class OccurrenceStatus(val key: String) {
    ADDED("added"), PENDING("pending"), SKIPPED("skipped");

    companion object {
        fun of(key: String): OccurrenceStatus = entries.firstOrNull { it.key == key } ?: ADDED
    }
}
