package app.flowi.fx

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.ai.Ai
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.AccountInput
import app.flowi.data.repository.AccountRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.TransferInput
import app.flowi.data.repository.TransferRepository
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.currency.FxRate
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Budgets, stats, previews and the AI summary in the main currency, with rates of each entry's date. */
@RunWith(RobolectricTestRunner::class)
class ConversionEverywhereTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)
    private var eur = 0L
    private var usd = 0L
    private var gbp = 0L
    private var food = 0L

    // 1 EUR = 1.0781 USD on the 14th, 1.0709 on the 21st; no GBP rate at all
    private val conv = MoneyConverter("EUR", FxTable(listOf(
        FxRate("EUR", "USD", BigDecimal("1.0781"), "2026-12-14"),
        FxRate("EUR", "USD", BigDecimal("1.0709"), "2026-12-21"),
    )))

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        db.settingDao().put(SettingEntity(SettingKeys.CURRENCY, "EUR"))
        budget = BudgetRepository(db, clock)
        val accounts = AccountRepository(db, clock)
        budget.ensureUnallocated()
        eur = budget.ensureDefaultAccount()
        usd = accounts.save(null, AccountInput("Wise", currency = "USD")).second!!
        gbp = accounts.save(null, AccountInput("Monzo", currency = "GBP")).second!!
        budget.saveCategory(null, "Food", CategoryMode.PERCENTAGE, 5000, Money.ZERO, false, CategoryKind.SPENDING)
        food = db.categoryDao().all().first { it.name == "Food" }.id
        budget.addIncome("Job", Money(1000_00), "2026-12-01", accountId = eur)
        budget.addIncome("Gig", Money(107_81), "2026-12-14", accountId = usd)        // = 100.00 EUR that day
        budget.addExpense(food, Money(21_56), "Lunch", "2026-12-15", accountId = usd)  // rate of the 14th: 20.00 EUR
        budget.addExpense(food, Money(10_00), "Tea", "2026-12-16", accountId = gbp)    // no rate: left out
        TransferRepository(db, clock).add(TransferInput(eur, usd, Money(200_00), Money(214_18), "2026-12-17"))
        Unit
    }

    @After fun tearDown() = db.close()

    @Test fun `budgets use each entry at its own date's rate and leave out entries without a rate`() = runBlocking {
        val m = MainCurrency.of(budget.snapshot(), conv)
        assertEquals(1, m.unconverted.size)
        assertFalse(m.isComplete)
        val s = BudgetCalculator.summarize(m.data, PeriodFilter(BudgetPeriod.ALL, 1, clock))
        assertEquals(Money(1100_00), s.income)          // the transfer is not income
        assertEquals(Money(20_00), s.expenses)          // GBP tea left out, the transfer is not spending
        val line = s.line(food)!!
        assertEquals(Money(550_00), line.allocated)
        assertEquals(Money(530_00), line.remaining)
    }

    @Test fun `stats by category are in the main currency`() = runBlocking {
        val m = MainCurrency.of(budget.snapshot(), conv)
        assertEquals(listOf(Money(20_00)), m.data.expenses.map { it.amount })
    }

    @Test fun `delete preview totals are converted and entries without a rate are counted apart`() = runBlocking {
        val p = budget.previewRange("2026-12-01", "2026-12-31", conv)!!
        assertEquals(2 to Money(1100_00), p.incomes)
        assertEquals(2, p.expenses.first)
        assertEquals(Money(20_00), p.expenses.second)
        assertEquals(1, p.unconverted)
        assertEquals(1, p.transfers)
    }

    @Test fun `the AI summary says amounts are in the main currency and lists account balances`() = runBlocking {
        val text = Ai.buildDataSummary(budget.snapshot(), AppSettings(currency = "EUR"), "€", clock, conv)
        assertTrue(text.contains("MAIN CURRENCY: EUR"))
        assertTrue(text.contains("ALL AMOUNTS BELOW ARE IN THE MAIN CURRENCY"))
        assertTrue(text.contains("== ACCOUNTS"))
        assertTrue(text.contains("- Wise | USD | 300.43 |"))     // 107.81 - 21.56 + 214.18
        assertTrue(text.contains("- Monzo | GBP | -10.00 | no rate | yes"))
        assertTrue(text.contains("Total income: 1100.00"))
        assertTrue(text.contains("Total real spending: 20.00"))
        assertTrue(text.contains("have no exchange rate yet"))
    }
}
