package app.flowi.domain.currency

import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn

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

/**
 * The budget data with every entry in the main currency, each converted at
 * the rate of its own date (or the last one before it; with none, the
 * latest cached). Entries whose currency has no rate at all are left out of
 * [data] and listed in [unconverted]: budgets, stats and the AI summary are
 * then incomplete, never silently 1:1. Transfers are not entries and never
 * count as income or spending.
 */
data class InMain(val data: BudgetData, val unconverted: List<Txn>, val main: String) {
    val isComplete: Boolean get() = unconverted.isEmpty()
}

object MainCurrency {

    fun of(data: BudgetData, converter: MoneyConverter): InMain {
        val currencyOf = data.accounts.associate { it.id to it.currency }
        val out = ArrayList<Txn>(data.txns.size)
        val missing = ArrayList<Txn>()
        data.txns.forEach { t ->
            // entries of an unknown account predate accounts: main currency
            val cur = currencyOf[t.accountId] ?: converter.main
            if (cur == converter.main) out += t
            else {
                val m = converter.toMain(t.amount, cur, t.date)
                if (m == null) missing += t else out += t.copy(amount = m)
            }
        }
        // carried money of a former main currency; without a rate it counts as nothing carried
        val rollovers = data.rollovers.mapNotNull { r ->
            if (r.currency == converter.main) r
            else converter.toMain(r.amount, r.currency, r.monthStart)?.let { r.copy(amount = it, currency = converter.main) }
        }
        return InMain(data.copy(txns = out, rollovers = rollovers), missing, converter.main)
    }

    /** One entry's amount in the main currency, or null without a rate. */
    fun amountOf(t: Txn, data: BudgetData, converter: MoneyConverter): Money? =
        converter.toMain(t.amount, data.account(t.accountId)?.currency ?: converter.main, t.date)
}
