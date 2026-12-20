package app.flowi.fx

import app.flowi.domain.currency.AccountTotals
import app.flowi.domain.currency.FxRate
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.Transfer
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** The home total and group subtotals: balances converted at the latest rate. */
class AccountTotalsTest {

    private val eur = Account(1, "Main", currency = "EUR", startingBalance = Money(1000_00))
    private val usd = Account(2, "Wise", currency = "USD", startingBalance = Money(107_09), groupId = 7)
    private val uah = Account(3, "Mono", currency = "UAH", startingBalance = Money(4847_60), groupId = 7)
    private val gbp = Account(4, "Monzo", currency = "GBP", startingBalance = Money(50_00))
    private val off = Account(5, "Loan", currency = "EUR", startingBalance = Money(-500_00), includeInTotal = false)

    private val table = FxTable(listOf(
        FxRate("EUR", "USD", BigDecimal("1.0709"), "2026-12-21"),
        FxRate("EUR", "UAH", BigDecimal("48.476"), "2026-12-20"),
    ))
    private val conv = MoneyConverter("EUR", table)

    private fun data(vararg a: Account, txns: List<Txn> = emptyList(), transfers: List<Transfer> = emptyList()) =
        BudgetData(accounts = a.toList(), txns = txns, transfers = transfers)

    @Test fun `home total converts each balance and skips accounts not in the total`() {
        val t = AccountTotals.home(data(eur, usd, uah, off), conv)
        assertEquals(Money(1000_00 + 100_00 + 100_00), t.amount)
        assertTrue(t.isComplete)
        assertTrue(t.isApproximate)
        assertEquals("2026-12-20", t.oldestRateDate)
    }

    @Test fun `an account without a rate is listed and the total is incomplete, never 1 to 1`() {
        val t = AccountTotals.home(data(eur, gbp), conv)
        assertEquals(Money(1000_00), t.amount)
        assertFalse(t.isComplete)
        assertEquals(listOf(gbp), t.missing)
    }

    @Test fun `only main-currency accounts - exact, no rate date`() {
        val t = AccountTotals.home(data(eur, off), conv)
        assertEquals(Money(1000_00), t.amount)
        assertFalse(t.isApproximate)
        assertNull(t.oldestRateDate)
    }

    @Test fun `group subtotal covers its accounts only`() {
        val d = data(eur, usd, uah)
        val t = AccountTotals.total(d, d.activeAccounts.filter { it.groupId == 7L }, conv)
        assertEquals(Money(200_00), t.amount)
    }

    @Test fun `balances follow entries and transfers, and archived accounts are left out`() {
        val txns = listOf(
            Txn(1, TxnType.INCOME, null, "Job", Money(50_00), "", "2026-12-01", accountId = 1),
            Txn(2, TxnType.EXPENSE, 9, "", Money(20_00), "", "2026-12-02", accountId = 1),
        )
        val tr = listOf(Transfer(1, 1, 2, Money(100_00), Money(107_09), BigDecimal("1.0709"), "2026-12-03"))
        val d = data(eur, usd.copy(startingBalance = Money.ZERO), txns = txns, transfers = tr)
        assertEquals(Money(1000_00 + 50_00 - 20_00 - 100_00), d.balance(eur))
        assertEquals(Money(107_09), d.balance(d.account(2)!!))
        // a transfer moves money: the total is unchanged by it
        assertEquals(Money(1000_00 + 50_00 - 20_00), AccountTotals.home(d, conv).amount)
        val archived = data(eur, usd.copy(archivedAt = 5))
        assertEquals(Money(1000_00), AccountTotals.home(archived, conv).amount)
    }
}
