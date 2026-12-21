package app.flowi.domain.budget

import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.Tag
import app.flowi.domain.model.sumMoney

/** What one tag adds up to in a period, in the main currency. */
data class TagTotal(val tag: Tag, val expenses: Money, val incomes: Money, val count: Int)

/**
 * Per-tag totals of [data] (already in the main currency). An entry with
 * several tags counts in full for each of them, so the tags do not add up to
 * the total spending. Tags without entries in the period are listed last.
 */
fun tagTotals(data: BudgetData, filter: PeriodFilter): List<TagTotal> {
    val inPeriod = data.txns.filter { it.date in filter }
    return data.tags.map { tag ->
        val own = inPeriod.filter { tag.id in it.tags }
        TagTotal(tag, own.filter { it.isExpense }.sumMoney { it.amount }, own.filter { it.isIncome }.sumMoney { it.amount }, own.size)
    }.sortedWith(compareByDescending<TagTotal> { it.count > 0 }.thenByDescending { it.expenses }.thenByDescending { it.incomes }.thenBy { it.tag.name.lowercase() })
}
