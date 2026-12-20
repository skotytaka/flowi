package app.flowi.domain.currency

import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money

/**
 * A sum of account balances in the main currency. Accounts whose currency
 * has no rate are not added; they are listed in [missing] and the total is
 * incomplete. [oldestRateDate] is the oldest rate used (null: no conversion).
 */
data class MoneyTotal(
    val amount: Money,
    val missing: List<Account>,
    val oldestRateDate: String?,
) {
    val isComplete: Boolean get() = missing.isEmpty()
    /** True when some amount was converted (shown with "≈"). */
    val isApproximate: Boolean get() = oldestRateDate != null
}

object AccountTotals {

    /**
     * Current balances of [accounts] that count in the total, each converted
     * at the latest cached (or manual) rate.
     */
    fun total(data: BudgetData, accounts: List<Account>, converter: MoneyConverter): MoneyTotal {
        var sum = 0L
        val missing = ArrayList<Account>()
        var oldest: String? = null
        accounts.filter { it.includeInTotal && !it.isArchived }.forEach { a ->
            val c = converter.convert(data.balance(a), a.currency)
            if (c == null) missing += a
            else {
                sum = Math.addExact(sum, c.amount.minor)
                c.rate?.let { q -> if (oldest == null || q.date < oldest!!) oldest = q.date }
            }
        }
        return MoneyTotal(Money(sum), missing, oldest)
    }

    /** The home total: every active account that counts in the total. */
    fun home(data: BudgetData, converter: MoneyConverter): MoneyTotal = total(data, data.activeAccounts, converter)
}
