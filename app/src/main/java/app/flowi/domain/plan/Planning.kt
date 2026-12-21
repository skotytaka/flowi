package app.flowi.domain.plan

import app.flowi.domain.budget.BudgetSummary
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.budget.budgetMonthRange
import app.flowi.domain.budget.parseIsoDate
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.Money
import app.flowi.domain.model.RecurringRule
import app.flowi.domain.model.TxnType
import java.math.BigInteger
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Money for each day until the budget month ends, today included. */
data class SafeToSpend(
    val perDay: Money,
    /** Left in the spending categories and Unallocated this month (may be negative). */
    val remaining: Money,
    val daysLeft: Int,
    /** Recurring expenses still to come this month; they are part of [remaining]. */
    val planned: Money,
)

data class ForecastLine(val categoryId: Long, val spent: Money, val expected: Money, val planned: Money, val budget: Money) {
    val isOver: Boolean get() = budget.isPositive && expected > budget
}

/** Spending expected by the end of the budget month, in total and per budget category. */
data class Forecast(val spent: Money, val expected: Money, val planned: Money, val lines: List<ForecastLine>)

/** Recurring expenses still to come, per budget category. [missingRate]: some could not be converted. */
data class Upcoming(val byCategory: Map<Long, Money>, val missingRate: Boolean) {
    val total: Money get() = Money(byCategory.values.sumOf { it.minor })
}

data class GoalProgress(
    val target: Money,
    val saved: Money,
    val deadline: String?,
    /** Needed in every budget month until the deadline, the current one included; null without a deadline. */
    val perMonth: Money?,
    val isLate: Boolean,
) {
    val left: Money get() = (target - saved).coerceAtLeastZero()
    val isReached: Boolean get() = saved >= target
    val fraction: Float get() = if (target.isPositive) (saved.minor.toDouble() / target.minor).coerceIn(0.0, 1.0).toFloat() else 0f
}

/** Money I owe and money owed to me, open debts only, in the main currency. */
data class DebtTotals(val iOwe: Money, val owedToMe: Money, val missingRate: List<Debt>)

/** Pure calculations for the Plan card. All amounts are in the main currency. */
object Planning {

    fun safeToSpend(month: BudgetSummary, filter: PeriodFilter, today: LocalDate, planned: Money): SafeToSpend {
        val remaining = Money(
            month.lines.filter { it.category.kind == CategoryKind.SPENDING }.sumOf { it.remaining.minor } + (month.unallocated?.remaining?.minor ?: 0L)
        )
        val days = ChronoUnit.DAYS.between(today, LocalDate.parse(filter.monthRange.second)).toInt().coerceAtLeast(1)
        // rounded down, so the days never add up to more than there is
        return SafeToSpend(Money(remaining.coerceAtLeastZero().minor / days), remaining, days, planned)
    }

    /**
     * Expenses of active rules after [today] and before the month ends, plus
     * dates of this month still waiting in the inbox ([pending]).
     */
    fun upcoming(
        rules: List<RecurringRule>, pending: List<Pair<String, RecurringRule>>, data: BudgetData, converter: MoneyConverter,
        filter: PeriodFilter, today: LocalDate,
    ): Upcoming {
        val end = LocalDate.parse(filter.monthRange.second).minusDays(1)
        val out = HashMap<Long, Long>()
        var missing = false
        fun add(r: RecurringRule, times: Int) {
            if (times == 0 || r.type != TxnType.EXPENSE) return
            val category = data.budgetCategory(r.categoryId)?.id ?: return
            val m = converter.toMain(r.amount, data.account(r.accountId)?.currency ?: converter.main, today.toString())
            if (m == null) missing = true else out[category] = Math.addExact(out[category] ?: 0L, Math.multiplyExact(m.minor, times.toLong()))
        }
        rules.filter { !it.paused }.forEach { r -> add(r, r.schedule.between(today.plusDays(1), end).size) }
        pending.filter { it.first in filter }.forEach { add(it.second, 1) }
        return Upcoming(out.mapValues { Money(it.value) }, missing)
    }

    /** The part of [u] that comes out of spending categories and Unallocated. */
    fun ofSpending(u: Upcoming, data: BudgetData): Money =
        Money(u.byCategory.filterKeys { data.category(it)?.kind != CategoryKind.SAVING }.values.sumOf { it.minor })

    /**
     * Spent so far + the daily average so far × the days after today + what
     * recurring rules will still add. Entries made by rules ([recurringIds])
     * are left out of the average: they are counted when they are due. So is
     * what was paid on a single day in a fixed-amount or savings category: a
     * rent paid on the 1st is not a daily habit.
     */
    fun forecast(data: BudgetData, month: BudgetSummary, filter: PeriodFilter, today: LocalDate, upcoming: Upcoming, recurringIds: Set<Long>): Forecast {
        val start = LocalDate.parse(filter.monthRange.first)
        val end = LocalDate.parse(filter.monthRange.second)
        val elapsed = ChronoUnit.DAYS.between(start, today) + 1
        val left = ChronoUnit.DAYS.between(today, end) - 1
        val txns = data.expenses.filter { it.date in filter }
        val all = txns.groupBy { data.budgetCategory(it.categoryId)?.id ?: 0L }
        val lines = (all.keys + upcoming.byCategory.keys).map { id ->
            val list = all[id] ?: emptyList()
            val spent = list.sumOf { it.amount.minor }
            val byHand = list.filter { it.id !in recurringIds }
            val c = data.category(id)
            val oneOff = c != null && (c.mode.isFixed || c.kind == CategoryKind.SAVING) && byHand.distinctBy { it.date }.size <= 1
            val usual = if (oneOff) 0L else byHand.sumOf { it.amount.minor }
            val planned = upcoming.byCategory[id] ?: Money.ZERO
            val more = divideRounded(usual, left, elapsed)
            ForecastLine(id, Money(spent), Money(spent) + Money(more) + planned, planned, month.line(id)?.budget ?: Money.ZERO)
        }.sortedByDescending { it.expected.minor }
        fun sum(f: (ForecastLine) -> Money) = Money(lines.sumOf { f(it).minor })
        return Forecast(sum { it.spent }, sum { it.expected }, sum { it.planned }, lines)
    }

    /** amount × times ÷ by, half up, without overflow. */
    private fun divideRounded(amount: Long, times: Long, by: Long): Long {
        val two = BigInteger.valueOf(2)      // BigInteger.TWO needs Android 13
        val n = BigInteger.valueOf(amount) * BigInteger.valueOf(times) * two + BigInteger.valueOf(by)
        return (n / (BigInteger.valueOf(by) * two)).longValueExact()
    }

    /**
     * Progress of a savings goal: what was put into the category (its entries
     * and those of its subcategories, ever) plus what was saved before.
     */
    fun goal(category: Category, data: BudgetData, resetDay: Int, today: LocalDate): GoalProgress? {
        val target = category.plan.goalTarget?.takeIf { it.isPositive } ?: return null
        val put = data.expenses.filter { data.budgetCategory(it.categoryId)?.id == category.id }.sumOf { it.amount.minor }
        val saved = category.plan.goalBefore + Money(put)
        val deadline = category.plan.goalDeadline?.let(::parseIsoDate)
        val left = (target - saved).coerceAtLeastZero()
        val late = deadline != null && deadline.isBefore(today) && left.isPositive
        val perMonth = if (deadline == null || !left.isPositive) null else {
            val months = generateSequence(budgetMonthRange(resetDay, today).second) { budgetMonthRange(resetDay, it).second }
                .takeWhile { !it.isAfter(deadline) }.take(1200).count() + 1
            Money((left.minor + months - 1) / months)
        }
        return GoalProgress(target, saved, category.plan.goalDeadline, perMonth, late)
    }

    fun debtTotals(debts: List<Debt>, converter: MoneyConverter): DebtTotals {
        var owe = 0L
        var owed = 0L
        val missing = ArrayList<Debt>()
        debts.filter { it.isOpen }.forEach { d ->
            val m = converter.convert(d.left, d.currency)?.amount
            when {
                m == null -> missing += d
                d.iOwe -> owe = Math.addExact(owe, m.minor)
                else -> owed = Math.addExact(owed, m.minor)
            }
        }
        return DebtTotals(Money(owe), Money(owed), missing)
    }
}
