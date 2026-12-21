package app.flowi.domain.insight

import app.flowi.domain.budget.budgetMonthRange
import app.flowi.domain.budget.parseIsoDate
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Income and spending of one budget month that begins on [start]. */
data class MonthTotals(val start: LocalDate, val income: Money, val spent: Money)

/** One category (or everything, with id null) in this month and in the same number of days of the month before. */
data class Change(val categoryId: Long?, val now: Money, val before: Money) {
    val difference: Money get() = now - before
    /** Whole percent, or null when there was nothing before. */
    val percent: Long? get() = if (before.isPositive) (difference.minor * 100.0 / before.minor).let { Math.round(it) } else null
}

/**
 * This budget month against the one before it. A running month is compared
 * with the same number of days, otherwise it would always look cheaper.
 */
data class MonthComparison(val days: Int, val total: Change, val categories: List<Change>, val beforeWholeMonth: Money)

/** An expense far above what this category usually costs. */
data class Unusual(val txn: Txn, val usual: Money)

/** Days in a row without an expense. */
data class Streak(val days: Int, val from: LocalDate, val to: LocalDate)

/** A recurring payment whose last amount is higher than the one before; amounts in the account's currency. */
data class PriceRise(val txn: Txn, val before: Money)

data class InsightsData(
    val comparison: MonthComparison?,
    /** Oldest first, the current month last. */
    val trend: List<MonthTotals>,
    val biggest: List<Change>,
    val unusual: List<Unusual>,
    val longestStreak: Streak?,
    val raised: List<PriceRise>,
) {
    val hasNotes: Boolean get() = biggest.isNotEmpty() || unusual.isNotEmpty() || longestStreak != null || raised.isNotEmpty()
}

/** Everything here is calculated on the phone from the user's own entries. */
object Insights {
    const val TREND_MONTHS = 6
    /** Fewer earlier expenses than this say nothing about what is usual. */
    const val MIN_HISTORY = 8
    private const val HISTORY_DAYS = 365L
    private const val STREAK_DAYS = 90L

    /** The budget month of [today] and the [n] - 1 before it as [start, end), oldest first. */
    fun months(resetDay: Int, today: LocalDate, n: Int): List<Pair<LocalDate, LocalDate>> =
        generateSequence(budgetMonthRange(resetDay, today)) { (start, _) -> budgetMonthRange(resetDay, start.minusDays(1)) }.take(n).toList().reversed()

    private fun List<Txn>.between(from: LocalDate, end: LocalDate): List<Txn> {
        val a = from.toString()
        val b = end.toString()
        return filter { it.date >= a && it.date < b }
    }

    private fun List<Txn>.total(): Money = Money.sum(map { it.amount })

    /** The last [TREND_MONTHS] budget months, without the empty ones before the first entry. */
    fun trend(data: BudgetData, resetDay: Int, today: LocalDate): List<MonthTotals> =
        months(resetDay, today, TREND_MONTHS).map { (from, end) ->
            MonthTotals(from, data.incomes.between(from, end).total(), data.expenses.between(from, end).total())
        }.dropWhile { it.income.isZero && it.spent.isZero }

    /** Null without expenses in the month before. Subcategories count for their parent. */
    fun compare(data: BudgetData, resetDay: Int, today: LocalDate): MonthComparison? {
        val (before, current) = months(resetDay, today, 2)
        val whole = data.expenses.between(before.first, before.second)
        if (whole.isEmpty()) return null
        // on the last day of the month, the whole month before
        val days = ChronoUnit.DAYS.between(current.first, today).toInt() + 1
        val lastDay = !today.plusDays(1).isBefore(current.second)
        val sameDays = if (lastDay) whole else whole.between(before.first, minOf(before.first.plusDays(days.toLong()), before.second))
        val now = data.expenses.between(current.first, today.plusDays(1))
        fun byCategory(l: List<Txn>) = l.groupBy { data.budgetCategory(it.categoryId)?.id ?: it.categoryId }.mapValues { it.value.total() }
        val a = byCategory(now)
        val b = byCategory(sameDays)
        val changes = (a.keys + b.keys).map { Change(it, a[it] ?: Money.ZERO, b[it] ?: Money.ZERO) }
            .filter { !it.difference.isZero }.sortedByDescending { it.difference.abs() }
        return MonthComparison(days, Change(null, now.total(), sameDays.total()), changes, whole.total())
    }

    /** The categories that took most this month; [Change.before] is unused (zero). */
    fun biggest(data: BudgetData, resetDay: Int, today: LocalDate, n: Int = 3): List<Change> {
        val (from, end) = budgetMonthRange(resetDay, today)
        return data.expenses.between(from, end).groupBy { data.budgetCategory(it.categoryId)?.id ?: it.categoryId }
            .map { (id, l) -> Change(id, l.total(), Money.ZERO) }.sortedByDescending { it.now }.take(n)
    }

    fun median(values: List<Long>): Long {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else Math.floorDiv(Math.addExact(s[m - 1], s[m]), 2L)
    }

    /**
     * Expenses of this month above median + 3 × MAD of the earlier ones in
     * the same category (a year back). MAD, the median distance from the
     * median, is not thrown off by a few big purchases like an average is.
     * It counts as at least 5 % of the median: where every amount was the
     * same, one cent more is not unusual.
     */
    fun unusual(data: BudgetData, resetDay: Int, today: LocalDate): List<Unusual> {
        val (from, end) = budgetMonthRange(resetDay, today)
        val byCategory = data.expenses.filter { it.categoryId != null }.groupBy { it.categoryId }
        return data.expenses.between(from, minOf(end, today.plusDays(1))).mapNotNull { e ->
            val since = parseIsoDate(e.date)?.minusDays(HISTORY_DAYS)?.toString() ?: return@mapNotNull null
            val earlier = byCategory[e.categoryId].orEmpty().filter { it.date >= since && (it.date < e.date || (it.date == e.date && it.seq < e.seq)) }.map { it.amount.minor }
            if (earlier.size < MIN_HISTORY) return@mapNotNull null
            val med = median(earlier)
            val mad = maxOf(median(earlier.map { Math.abs(it - med) }), med / 20)
            if (e.amount.minor > med + 3 * mad) Unusual(e, Money(med)) else null
        }.sortedByDescending { it.txn.amount - it.usual }
    }

    /**
     * The longest run of days without an expense in the last 90 days, from
     * the first entry on and up to yesterday (today is not over). Null when
     * it is a single day or less.
     */
    fun longestStreak(data: BudgetData, today: LocalDate): Streak? {
        val first = data.txns.mapNotNull { parseIsoDate(it.date) }.minOrNull() ?: return null
        val from = maxOf(first, today.minusDays(STREAK_DAYS))
        val spent = data.expenses.map { it.date }.toSet()
        var best: Streak? = null
        var start: LocalDate? = null
        var d = from
        while (d.isBefore(today)) {
            if (d.toString() in spent) start = null
            else {
                val s = start ?: d.also { start = it }
                val n = ChronoUnit.DAYS.between(s, d).toInt() + 1
                if (n > (best?.days ?: 1)) best = Streak(n, s, d)
            }
            d = d.plusDays(1)
        }
        return best
    }

    /**
     * Expenses made by the same recurring rule ([entriesOfRules]: ids per
     * rule) where the newest one costs more than the one before. Only when
     * the newest is from this budget month or the one before. [raw] has the
     * amounts as entered, so a changed exchange rate is not a higher price.
     */
    fun raised(raw: BudgetData, entriesOfRules: Collection<List<Long>>, resetDay: Int, today: LocalDate): List<PriceRise> {
        val byId = raw.expenses.associateBy { it.id }
        val since = months(resetDay, today, 2).first().first.toString()
        return entriesOfRules.mapNotNull { ids ->
            val l = ids.mapNotNull { byId[it] }.sortedWith(compareBy({ it.date }, { it.seq }))
            val last = l.lastOrNull()?.takeIf { it.date >= since } ?: return@mapNotNull null
            val before = l.getOrNull(l.size - 2)?.takeIf { it.accountId == last.accountId } ?: return@mapNotNull null
            if (last.amount > before.amount) PriceRise(last, before.amount) else null
        }.sortedByDescending { it.txn.date }
    }

    /** [main] has every amount in the main currency, [raw] as entered. */
    fun all(main: BudgetData, raw: BudgetData, entriesOfRules: Collection<List<Long>>, resetDay: Int, today: LocalDate) = InsightsData(
        comparison = compare(main, resetDay, today), trend = trend(main, resetDay, today), biggest = biggest(main, resetDay, today),
        unusual = unusual(main, resetDay, today).take(5), longestStreak = longestStreak(main, today), raised = raised(raw, entriesOfRules, resetDay, today).take(5),
    )
}
