package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
import app.flowi.domain.model.Money
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class TransferRepositoryTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var transfers: TransferRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)
    private var eur = 0L
    private var cash = 0L
    private var usd = 0L

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        db.settingDao().put(SettingEntity(SettingKeys.CURRENCY, "EUR"))
        budget = BudgetRepository(db, clock)
        transfers = TransferRepository(db, clock)
        val accounts = AccountRepository(db, clock)
        budget.ensureUnallocated()
        eur = budget.ensureDefaultAccount()
        cash = accounts.save(null, AccountInput("Cash", currency = "EUR")).second!!
        usd = accounts.save(null, AccountInput("Wise", currency = "USD")).second!!
    }

    @After fun tearDown() = db.close()

    @Test fun `same currency - one amount, rate 1`() = runBlocking {
        val id = transfers.add(TransferInput(eur, cash, Money(50_00), Money(999_99), "2026-12-10"))!!
        val row = db.transferDao().byId(id)!!
        assertEquals(50_00L, row.toAmountMinor)
        assertEquals("1", row.rate)
        val d = budget.snapshot()
        assertEquals(Money(-50_00), d.balance(d.account(eur)!!))
        assertEquals(Money(50_00), d.balance(d.account(cash)!!))
    }

    @Test fun `different currencies keep both amounts and the rate they imply`() = runBlocking {
        val id = transfers.add(TransferInput(eur, usd, Money(100_00), Money(107_09), "2026-12-10", " fees incl. "))!!
        val row = db.transferDao().byId(id)!!
        assertEquals(100_00L, row.fromAmountMinor)
        assertEquals(107_09L, row.toAmountMinor)
        assertEquals("1.0709", row.rate)
        assertEquals("fees incl.", row.note)
        val d = budget.snapshot()
        assertEquals(Money(107_09), d.balance(d.account(usd)!!))
    }

    @Test fun `invalid transfers are refused`() = runBlocking {
        assertNull(transfers.add(TransferInput(eur, eur, Money(1_00), Money(1_00), "")))
        assertNull(transfers.add(TransferInput(eur, cash, Money.ZERO, Money.ZERO, "")))
        assertNull(transfers.add(TransferInput(eur, usd, Money(1_00), Money.ZERO, "")))
        assertNull(transfers.add(TransferInput(eur, 999, Money(1_00), Money(1_00), "")))
        assertEquals(0, db.transferDao().count())
    }

    @Test fun `transfers never change budgets, income or spending`() = runBlocking {
        budget.addIncome("Job", Money(1000_00), "2026-12-01", accountId = eur)
        val before = BudgetCalculator.summarize(budget.snapshot(), PeriodFilter(BudgetPeriod.ALL, 1, clock))
        transfers.add(TransferInput(eur, usd, Money(300_00), Money(321_27), "2026-12-05"))
        transfers.add(TransferInput(usd, cash, Money(10_00), Money(9_34), "2026-12-06"))
        val after = BudgetCalculator.summarize(budget.snapshot(), PeriodFilter(BudgetPeriod.ALL, 1, clock))
        assertEquals(before, after)
        assertEquals(1, budget.snapshot().txns.size)
    }

    @Test fun `edit keeps id and order, delete and undo restore it exactly`() = runBlocking {
        val a = transfers.add(TransferInput(eur, cash, Money(1_00), Money(1_00), "2026-12-10"))!!
        val b = transfers.add(TransferInput(eur, cash, Money(2_00), Money(2_00), "2026-12-10"))!!
        val seq = db.transferDao().byId(a)!!.seq
        assertTrue(transfers.update(a, TransferInput(cash, eur, Money(5_00), Money(5_00), "", "back")))
        val edited = db.transferDao().byId(a)!!
        assertEquals(seq, edited.seq); assertEquals("2026-12-10", edited.date); assertEquals(cash, edited.fromAccount)
        assertFalse(transfers.update(a, TransferInput(cash, cash, Money(5_00), Money(5_00), "")))
        val deleted = transfers.delete(b)!!
        assertNull(db.transferDao().byId(b))
        assertTrue(transfers.restore(deleted))
        assertEquals(2_00L, db.transferDao().byId(b)!!.fromAmountMinor)
    }

    @Test fun `an account with transfers is archived, not deleted, and its currency is locked`() = runBlocking {
        val accounts = AccountRepository(db, clock)
        transfers.add(TransferInput(eur, usd, Money(1_00), Money(1_07), "2026-12-10"))
        assertTrue(accounts.isUsed(usd))
        assertTrue(accounts.delete(usd)!!.archived)
    }

    @Test fun `deleting a date range also deletes transfers in it`() = runBlocking {
        transfers.add(TransferInput(eur, cash, Money(1_00), Money(1_00), "2026-12-10"))
        transfers.add(TransferInput(eur, cash, Money(1_00), Money(1_00), "2026-11-10"))
        assertEquals(1, budget.previewRange("2026-12-01", "2026-12-31", app.flowi.domain.currency.MoneyConverter.identity("EUR"))!!.transfers)
        budget.deleteRange("2026-12-01", "2026-12-31")
        assertEquals(listOf("2026-11-10"), db.transferDao().all().map { it.date })
    }
}
