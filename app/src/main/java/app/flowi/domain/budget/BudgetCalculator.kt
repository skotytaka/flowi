package app.flowi.domain.budget

import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Percent
import app.flowi.domain.model.Txn
import app.flowi.domain.model.sumMoney
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/**
 * The budget math, in exact cents and basis points.
 *
 * I = income of the period, R = fixed categories for the period,
 * base = max(0, I - R). Every percentage category gets its share of the base,
 * rounded down to the cent; the cents left over by rounding are handed out
 * one by one to the largest remainders (ties: the user's category order), so
 * the percentage allocations always add up to exactly floor(base * sum% ).
 * Unallocated is whatever is left: I - R - percentage allocations, never < 0.
 *
 * Example: I = 1000, rent 600 fixed, 20/30/50 % → 80 / 120 / 200.
 */
object BudgetCalculator {

    /** What a fixed category costs in [period]. "All time" uses the monthly amount, like 0.9.7. */
    fun fixedFor(category: Category, period: BudgetPeriod): Money = when (category.mode) {
        CategoryMode.MONTHLY -> if (period == BudgetPeriod.YEAR) category.fixedAmount * 12 else category.fixedAmount
        CategoryMode.ANNUAL  -> if (period == BudgetPeriod.YEAR) category.fixedAmount else divide12(category.fixedAmount)
        else                 -> Money.ZERO
    }

    /** Annual amount → one month, rounded half up to the cent. */
    fun divide12(amount: Money): Money =
        Money(BigDecimal.valueOf(amount.minor).divide(BigDecimal.valueOf(12), 0, RoundingMode.HALF_UP).longValueExact())

    /** [bps] of [amount], cut to whole cents, and what was cut off. Exact for any amount. */
    private fun percentOf(amount: Money, bps: Long): Pair<Long, Long> {
        val parts = BigInteger.valueOf(amount.minor).multiply(BigInteger.valueOf(bps)).divideAndRemainder(BigInteger.valueOf(Percent.FULL_BPS.toLong()))
        return parts[0].toLong() to parts[1].toLong()
    }

    /**
     * Allocate [income] over the active categories for [period].
     * [categories] may contain archived and Unallocated rows; they are skipped.
     */
    fun allocate(categories: List<Category>, income: Money, period: BudgetPeriod): Allocation {
        val active = categories.filter { it.isActive }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val fixedTotal = active.filter { it.mode.isFixed }.sumMoney { fixedFor(it, period) }
        val base = (income - fixedTotal).coerceAtLeastZero()

        val result = LinkedHashMap<Long, Money>()
        active.filter { it.mode.isFixed }.forEach { result[it.id] = fixedFor(it, period) }

        val pct = active.filter { it.mode == CategoryMode.PERCENTAGE }
        val floors = LongArray(pct.size)
        val remainders = LongArray(pct.size)
        pct.forEachIndexed { i, c ->
            val (share, rest) = percentOf(base, c.valueBps.toLong())
            floors[i] = share
            remainders[i] = rest
        }
        val sumBps = pct.sumOf { it.valueBps.toLong() }
        val pctTotal = percentOf(base, sumBps).first
        var leftover = pctTotal - floors.sum()
        // Largest remainder first; ties keep the user's order (stable sort)
        val order = pct.indices.sortedByDescending { remainders[it] }
        for (i in order) {
            if (leftover <= 0) break
            floors[i] += 1
            leftover -= 1
        }
        pct.forEachIndexed { i, c -> result[c.id] = Money(floors[i]) }

        val percentTotal = Money(floors.sum())
        val unallocated = (income - fixedTotal - percentTotal).coerceAtLeastZero()
        return Allocation(income, fixedTotal, base, result, unallocated)
    }

    /**
     * Per-category allocation, spending and remaining money for [period].
     * Spending is always the sum of the entries; nothing is cached.
     */
    fun summarize(data: BudgetData, filter: PeriodFilter): BudgetSummary {
        val periodTxns = data.txns.filter { it.date in filter }
        val periodIncome = periodTxns.filter { it.isIncome }.sumMoney { it.amount }
        val periodExpenses = periodTxns.filter { it.isExpense }
        // a subcategory has no budget of its own: its spending counts toward the parent
        val parentOf = data.categories.mapNotNull { c -> c.parentId?.let { c.id to it } }.toMap()
        val spentById = periodExpenses.groupBy { parentOf[it.categoryId] ?: it.categoryId }.mapValues { (_, l) -> l.sumMoney { it.amount } }
        val alloc = allocate(data.categories, periodIncome, filter.period)

        val carried = app.flowi.domain.plan.Rollovers.carried(data, filter)
        val lines = data.active.map { c ->
            CategoryLine(c, alloc.byCategory[c.id] ?: Money.ZERO, spentById[c.id] ?: Money.ZERO, Money(carried[c.id] ?: 0L))
        }
        val unallocLine = data.unallocated?.let { u ->
            CategoryLine(u, alloc.unallocated, spentById[u.id] ?: Money.ZERO)
        }
        return BudgetSummary(
            income = periodIncome,
            expenses = periodExpenses.sumMoney { it.amount },
            allocation = alloc,
            lines = lines,
            unallocated = unallocLine,
            parentOf = parentOf,
            spentByCategory = periodExpenses.filter { it.categoryId != null }.groupBy { it.categoryId!! }.mapValues { (_, l) -> l.sumMoney { it.amount } },
        )
    }

    /**
     * How an entered amount relates to what is left:
     * 0 = fits; 1 = too much but overdraft is allowed (warning); 2 = too much, blocked.
     */
    fun spendStatus(remaining: Money, amount: Money, overdraft: Boolean): Int = when {
        amount <= remaining -> 0
        overdraft           -> 1
        else                -> 2
    }

    /** Sum of the active percentage categories, without [excludeId] (the one being edited). */
    fun percentSumExcluding(categories: List<Category>, excludeId: Long?): Int =
        categories.filter { it.isActive && it.mode == CategoryMode.PERCENTAGE && it.id != excludeId }
            .sumOf { it.valueBps }

    /** True when [bps] still fits under the 100 % ceiling. */
    fun fitsPercentCap(categories: List<Category>, excludeId: Long?, bps: Int): Boolean =
        percentSumExcluding(categories, excludeId).toLong() + bps <= Percent.FULL_BPS
}

data class Allocation(
    val income: Money,
    val fixedTotal: Money,
    /** income - fixed, never negative: what the percentages are taken from. */
    val percentBase: Money,
    /** Allocation per active category id. */
    val byCategory: Map<Long, Money>,
    val unallocated: Money,
)

data class CategoryLine(
    val category: Category, val allocated: Money, val spent: Money,
    /** Money carried over from the last budget month or moved from another category (negative: overspent or moved away). */
    val carried: Money = Money.ZERO,
) {
    /** Everything the category has for the period. */
    val budget: Money get() = allocated + carried
    val remaining: Money get() = budget - spent
}

data class BudgetSummary(
    val income: Money,
    /** All expenses of the period, archived categories included. */
    val expenses: Money,
    val allocation: Allocation,
    val lines: List<CategoryLine>,
    val unallocated: CategoryLine?,
    /** Subcategory id → parent id. */
    val parentOf: Map<Long, Long> = emptyMap(),
    /** What each category was charged itself, subcategories separately. */
    val spentByCategory: Map<Long, Money> = emptyMap(),
) {
    /** The budget line [categoryId] spends from (the parent's for a subcategory). */
    fun line(categoryId: Long): CategoryLine? {
        val id = parentOf[categoryId] ?: categoryId
        return lines.firstOrNull { it.category.id == id } ?: unallocated?.takeIf { it.category.id == id }
    }

    /** Money left in a category (for a subcategory: in its parent); zero allocation for archived or unknown ones. */
    fun remaining(categoryId: Long): Money = line(categoryId)?.remaining ?: Money.ZERO
}

/** Expenses of [txns] in one category. */
fun List<Txn>.spentIn(categoryId: Long): Money =
    filter { it.isExpense && it.categoryId == categoryId }.sumMoney { it.amount }
