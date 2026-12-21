package app.flowi.domain

import app.flowi.data.backup.DataSnapshot
import app.flowi.data.db.AccountEntity
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.TxnEntity
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.csv.CsvImport
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.ui.accounts.wholeSymbols
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** One entry of 90,000,000,000,000,000 made alpha08 crash at every start. */
class HugeAmountsTest {

    private val max = Money(Money.MAX_MINOR)

    @Test fun `amounts above the limit are not accepted`() {
        assertEquals(max, Money.parse("999999999999.99"))
        assertNull(Money.parse("1000000000000"))
        assertNull(Money.parse("-1000000000000"))
        assertNull(Money.parse("90000000000000000"))
        assertNull(CsvImport.amount("90000000000000000", '.'))
        assertNotNull(CsvImport.amount("-999999999999,99", ','))
    }

    @Test fun `allocation is exact for any stored amount`() {
        val cats = listOf(
            Category(1, "A", CategoryMode.PERCENTAGE, valueBps = 3333), Category(2, "B", CategoryMode.PERCENTAGE, valueBps = 6667, sortOrder = 1),
        )
        for (income in listOf(max, Money(9_000_000_000_000_000_000L))) {
            val r = BudgetCalculator.allocate(cats, income, BudgetPeriod.ALL)
            assertEquals(income, Money.sum(r.byCategory.values))
            assertEquals(Money.ZERO, r.unallocated)
        }
    }

    @Test fun `a backup with an absurd amount is refused`() {
        fun snapshot(amount: Long) = DataSnapshot(
            categories = listOf(CategoryEntity(id = 1, name = "__unallocated__", mode = CategoryMode.UNALLOCATED.key, isUnallocated = true)),
            txns = listOf(TxnEntity(id = 1, type = app.flowi.domain.model.TxnType.INCOME.key, amountMinor = amount, date = "2026-12-01", accountId = 1)),
            settings = emptyMap(), accounts = listOf(AccountEntity(id = 1, name = "Main", currency = "EUR")),
        )
        snapshot(Money.MAX_MINOR).validate()
        assertThrows(IllegalArgumentException::class.java) { snapshot(Money.MAX_MINOR + 1).validate() }
    }

    @Test fun `an own account symbol is never cut in the middle`() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"      // 11 characters, one symbol
        assertEquals(family, wholeSymbols(" $family "))
        assertEquals(family, wholeSymbols(family + family))
        assertEquals("AB", wholeSymbols("AB"))
    }
}
