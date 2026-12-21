package app.flowi.domain.budget

import java.text.SimpleDateFormat
import java.time.Clock
import java.time.LocalDate
import java.util.Locale

/** The period a screen is looking at. [key] is what the UI and settings store. */
enum class BudgetPeriod(val key: String) {
    ALL("all"),
    MONTH("month"),
    YEAR("year");

    companion object {
        fun of(key: String): BudgetPeriod = entries.firstOrNull { it.key == key } ?: ALL
    }
}

/**
 * The current budget month [start, end) as ISO dates. The budget month begins
 * on [resetDay] of each calendar month; a reset day past the end of a short
 * month is clamped (day 31 in February becomes the 28th or 29th).
 */
fun budgetMonthRange(resetDay: Int, today: LocalDate): Pair<LocalDate, LocalDate> {
    val day = resetDay.coerceIn(1, 31)
    val clampedNow = day.coerceAtMost(today.lengthOfMonth())
    val start = if (today.dayOfMonth >= clampedNow) {
        today.withDayOfMonth(clampedNow)
    } else {
        val prev = today.minusMonths(1)
        prev.withDayOfMonth(day.coerceAtMost(prev.lengthOfMonth()))
    }
    val nextMonth = start.withDayOfMonth(1).plusMonths(1)
    val end = nextMonth.withDayOfMonth(day.coerceAtMost(nextMonth.lengthOfMonth()))
    return start to end
}

/**
 * Decides whether a stored date falls in a period. Dates are compared as ISO
 * text (yyyy-MM-dd sorts correctly as a string), exactly like 0.9.7 did, so a
 * date that could not be read from an old backup is only ever in "all time".
 */
class PeriodFilter(
    val period: BudgetPeriod,
    resetDay: Int,
    today: LocalDate,
) {
    constructor(period: BudgetPeriod, resetDay: Int, clock: Clock = Clock.systemDefaultZone()) : this(period, resetDay, LocalDate.now(clock))

    private val monthStart: String
    private val monthEnd: String
    private val yearPrefix: String = today.year.toString()

    init {
        val (s, e) = budgetMonthRange(resetDay, today)
        monthStart = s.toString()
        monthEnd = e.toString()
    }

    /** Start (inclusive) and end (exclusive) of the current budget month. */
    val monthRange: Pair<String, String> get() = monthStart to monthEnd

    operator fun contains(date: String): Boolean = when (period) {
        BudgetPeriod.MONTH -> date >= monthStart && date < monthEnd
        BudgetPeriod.YEAR  -> date.startsWith(yearPrefix)
        BudgetPeriod.ALL   -> true
    }
}

// ── Dates ─────────────────────────────────────────────────────────────────────
// Locale.US everywhere: dates are stored and compared as plain "yyyy-MM-dd"
// strings, so they must always use ASCII digits whatever the phone's locale.

private val kDateInputPatterns = listOf("yyyy-MM-dd", "dd.MM.yyyy", "dd/MM/yyyy", "dd-MM-yyyy")

/** Today as yyyy-MM-dd. */
fun todayIso(clock: Clock = Clock.systemDefaultZone()): String = LocalDate.now(clock).toString()

/** yyyy-MM-dd → LocalDate, or null if it is not a valid ISO date. */
fun parseIsoDate(s: String): LocalDate? =
    if (s.length == 10) runCatching { LocalDate.parse(s) }.getOrNull() else null

/**
 * Turns hand-typed or legacy dates ("2026-7-3", "03.07.2026", "03/07/2026")
 * into strict zero-padded yyyy-MM-dd. Returns null when it cannot be read.
 * Same rules as 0.9.x, so old backups normalise exactly as before.
 */
fun normalizeDate(raw: String): String? {
    val s = raw.trim()
    if (s.isEmpty()) return null
    val out = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    for (p in kDateInputPatterns) {
        val f = SimpleDateFormat(p, Locale.US).apply { isLenient = false }
        val d = runCatching { f.parse(s) }.getOrNull()
        if (d != null) return out.format(d)
    }
    return null
}
