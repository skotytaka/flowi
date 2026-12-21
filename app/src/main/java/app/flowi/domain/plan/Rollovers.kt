package app.flowi.domain.plan

import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.budget.budgetMonthRange
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.Money
import java.time.LocalDate

/** Works out the money carried into each new budget month. Pure. */
object Rollovers {
    /** Years of missed months at most (a wrong phone clock must not create thousands of rows). */
    private const val MAX_MONTHS = 60

    /** Category id → what was carried in (or moved out, negative) for the period of [filter]. */
    fun carried(data: BudgetData, filter: PeriodFilter): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        fun add(id: Long, minor: Long) { out[id] = Math.addExact(out[id] ?: 0L, minor) }
        val active = data.active.map { it.id }.toSet()
        data.rollovers.forEach { r ->
            val target = r.targetId?.takeIf { it in active }
            if (filter.period == BudgetPeriod.MONTH) {
                if (r.monthStart == filter.monthRange.first) add(target ?: r.categoryId, r.amount.minor)
            } else if (target != null && r.monthStart in filter) {
                // over a longer time carrying to the next month changes nothing, moving to savings does
                add(r.categoryId, -r.amount.minor)
                add(target, r.amount.minor)
            }
        }
        return out
    }

    private fun wanted(c: Category, boundary: String) =
        c.plan.rollover != RolloverMode.RESET && c.plan.rolloverFrom.let { it != null && boundary > it }

    /**
     * Rows to write so that every budget month up to today's has its carry.
     * [data] has every amount in the main currency [currency]. Rows of past
     * months never change; the amount of the current month's follows entries
     * added to or changed in the last month, where it goes does not. [stored]
     * names rows that exist but could not be converted: they stay as they are.
     */
    fun plan(data: BudgetData, resetDay: Int, today: LocalDate, currency: String, stored: Set<Pair<Long, String>> = emptySet()): List<Rollover> {
        val from = data.active.filter { it.plan.rollover != RolloverMode.RESET }.mapNotNull { it.plan.rolloverFrom }.minOrNull() ?: return emptyList()
        val current = budgetMonthRange(resetDay, today).first
        // month starts after [from], oldest first
        val boundaries = generateSequence(current) { budgetMonthRange(resetDay, it.minusDays(1)).first }
            .takeWhile { it.toString() > from }.take(MAX_MONTHS).toList().reversed()
        val rows = data.rollovers.associateBy { it.categoryId to it.monthStart }.toMutableMap()
        val changed = LinkedHashMap<Pair<Long, String>, Rollover>()
        val savings = data.active.filter { it.kind == CategoryKind.SAVING }.map { it.id }.toSet()
        for (b in boundaries) {
            val start = b.toString()
            val month = PeriodFilter(BudgetPeriod.MONTH, resetDay, b.minusDays(1))
            val summary = BudgetCalculator.summarize(data.copy(rollovers = rows.values.toList()), month)
            for (line in summary.lines) {
                val c = line.category
                if (!wanted(c, start)) continue
                val key = c.id to start
                val old = rows[key]
                if (old != null && (old.fixed || b != current)) continue
                if (old == null && key in stored) continue
                val left = line.remaining
                val amount = if (left.isNegative && !c.plan.rolloverNegative) Money.ZERO else left
                val target = when {
                    left.isNegative -> null                                             // a minus stays where it was made
                    old != null && !old.amount.isNegative -> old.targetId
                    c.plan.rollover == RolloverMode.SAVE -> c.plan.rolloverTarget?.takeIf { it in savings && it != c.id }
                    else -> null
                }
                val row = Rollover(c.id, start, amount, target, currency)
                if (row != old) { rows[key] = row; changed[key] = row }
            }
        }
        return changed.values.toList()
    }

    /**
     * After the reset day changed: this month's rows move to the month start of
     * the new day, unchanged from then on, so no carried money is lost or
     * counted twice. Returns old row → new row.
     */
    fun moveToNewResetDay(rows: List<Rollover>, oldDay: Int, newDay: Int, today: LocalDate): List<Pair<Rollover, Rollover>> {
        val old = budgetMonthRange(oldDay, today).first.toString()
        val new = budgetMonthRange(newDay, today).first.toString()
        return if (old == new) emptyList() else rows.filter { it.monthStart == old }.map { it to it.copy(monthStart = new, fixed = true) }
    }
}
