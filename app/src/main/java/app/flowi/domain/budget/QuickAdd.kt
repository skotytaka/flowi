package app.flowi.domain.budget

import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.QuickTemplate
import app.flowi.domain.model.TxnType

/**
 * True when one tap may add [t] without asking: it has an amount, its account
 * and category are active, and the budget allows it (an overdraft is fine
 * where the category allows it). [amountInMain] is null without an exchange
 * rate; then, as in the dialog, the budget is not checked.
 */
fun canAddAtOnce(t: QuickTemplate, data: BudgetData, summary: BudgetSummary, amountInMain: Money?): Boolean {
    if (t.amount?.isPositive != true) return false
    if (t.accountId != null && data.account(t.accountId)?.isArchived != false) return false
    if (t.type == TxnType.INCOME) return true
    val category = data.category(t.categoryId)?.takeIf { !it.isArchived } ?: return false
    if (amountInMain == null) return true
    val overdraft = data.budgetCategory(category.id)?.let { !it.isUnallocated && it.overdraft } ?: false
    return BudgetCalculator.spendStatus(summary.remaining(category.id), amountInMain, overdraft) != 2
}

/**
 * The account a favourite without one of its own goes to: the last used one
 * if it is active, else the first active one (same rule as when it is saved).
 */
fun quickAddAccount(data: BudgetData, lastUsed: Long?): Long? =
    (data.activeAccounts.firstOrNull { it.id == lastUsed } ?: data.activeAccounts.firstOrNull())?.id
