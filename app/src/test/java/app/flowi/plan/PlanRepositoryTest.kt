package app.flowi.plan

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.AccountInput
import app.flowi.data.repository.AccountRepository
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.DebtInput
import app.flowi.data.repository.PlanRepository
import app.flowi.data.repository.RateRepository
import app.flowi.data.repository.SaveAccountResult
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.plan.CategoryPlan
import app.flowi.domain.plan.RolloverMode
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Rollovers and debts in the database, and backup format 5. */
@RunWith(RobolectricTestRunner::class)
class PlanRepositoryTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var plan: PlanRepository
    private lateinit var accounts: AccountRepository
    private lateinit var settings: SettingsRepository
    private lateinit var backup: BackupRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC)

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        budget = BudgetRepository(db, clock)
        accounts = AccountRepository(db, clock)
        settings = SettingsRepository(db, fakeSecretBox())
        plan = PlanRepository(db, budget, RateRepository(db, clock = clock), clock)
        backup = BackupRepository(db, settings, "1.0.0-test", clock)
        settings.setCurrency("EUR")
        budget.ensureUnallocated()
        Unit
    }

    @After fun tearDown() = db.close()

    private suspend fun account(name: String, currency: String = "EUR") = accounts.save(null, AccountInput(name, currency = currency)).second!!

    private suspend fun category(name: String, kind: CategoryKind, p: CategoryPlan): Long {
        budget.saveCategory(null, name, CategoryMode.MONTHLY, 0, Money(100_00), false, kind, planning = p)
        return budget.snapshot().categories.first { it.name == name }.id
    }

    @Test fun `carrying starts with this month, runs once per month and survives editing the category`() = runBlocking {
        val holiday = category("Holiday", CategoryKind.SAVING, CategoryPlan(goalTarget = Money(900_00), goalDeadline = "2027-06-01", goalBefore = Money(50_00)))
        val food = category("Food", CategoryKind.SPENDING, CategoryPlan(RolloverMode.SAVE, holiday, goalTarget = Money(5_00)))
        val acc = account("Main")
        budget.addExpense(food, Money(25_00), "x", "2026-11-05", acc)
        val saved = budget.snapshot().category(food)!!.plan
        assertEquals("2026-11-01", saved.rolloverFrom)
        assertNull("only savings have goals", saved.goalTarget)
        assertEquals(0, plan.updateRollovers(LocalDate.parse("2026-11-30")))
        assertEquals(1, plan.updateRollovers(LocalDate.parse("2026-12-01")))
        assertEquals(0, plan.updateRollovers(LocalDate.parse("2026-12-01")))
        val row = db.planDao().rollovers().single()
        assertEquals(75_00L, row.amountMinor)
        assertEquals(holiday, row.targetId)
        budget.saveCategory(food, "Food & drinks", CategoryMode.MONTHLY, 0, Money(100_00), false, CategoryKind.SPENDING)
        assertEquals(saved, budget.snapshot().category(food)!!.plan)
    }

    @Test fun `a changed reset day keeps the carried money`() = runBlocking {
        val food = category("Food", CategoryKind.SPENDING, CategoryPlan(RolloverMode.CARRY))
        plan.updateRollovers(LocalDate.parse("2026-12-20"))
        settings.setMonthResetDay(15)
        plan.updateRollovers(LocalDate.parse("2026-12-20"))
        val row = db.planDao().rollovers().single()
        assertEquals("2026-12-15" to 100_00L, row.monthStart to row.amountMinor)
        assertEquals("2026-12-15", budget.snapshot().category(food)!!.plan.rolloverFrom)
        // deleting and undoing keeps it too
        assertTrue(budget.undoDeleteCategory(budget.deleteCategory(food)!!))
        assertEquals(row, db.planDao().rollovers().single())
    }

    @Test fun `debts keep their account, currency and limits`() = runBlocking {
        val eur = account("Main")
        val usd = account("Dollars", "USD")
        val id = plan.saveDebt(null, DebtInput(true, " Olha ", Money(100_00), "PLN", accountId = eur))!!
        assertEquals("the account decides", "EUR", budget.snapshot().debts.single().currency)
        assertEquals("Olha", budget.snapshot().debts.single().person)
        assertNull(plan.addPayment(id, Money(100_01), "", null))
        assertNull(plan.addPayment(id, Money(10_00), "", usd))
        val pay = plan.addPayment(id, Money(40_00), "2026-11-21", eur)!!
        suspend fun balance() = budget.snapshot().let { it.balance(it.account(eur)!!) }
        assertEquals(Money(60_00), balance())
        assertNull("currency is fixed once there are repayments", plan.saveDebt(id, DebtInput(true, "Olha", Money(100_00), "USD", accountId = usd)))
        assertEquals(SaveAccountResult.CURRENCY_LOCKED, accounts.save(eur, AccountInput("Main", currency = "USD")).first)
        assertTrue("an account with debts is archived, not deleted", accounts.delete(eur)!!.archived)
        val removed = plan.deletePayment(pay)!!
        assertEquals(Money(100_00), balance())
        assertTrue(plan.restorePayment(removed))
        val before = budget.snapshot().debts
        assertTrue(plan.restoreDebt(plan.deleteDebt(id)!!))
        assertEquals(before, budget.snapshot().debts)
        assertNull(plan.saveDebt(null, DebtInput(true, " ", Money(1), "EUR")))
        assertNull(plan.saveDebt(null, DebtInput(true, "x", Money.ZERO, "EUR")))
    }

    @Test fun `backup format 5 keeps plans, carried money and debts`() = runBlocking {
        val acc = account("Main")
        val holiday = category("Holiday", CategoryKind.SAVING, CategoryPlan(goalTarget = Money(900_00), goalDeadline = "2027-06-01", goalBefore = Money(50_00)))
        category("Food", CategoryKind.SPENDING, CategoryPlan(RolloverMode.SAVE, holiday, rolloverNegative = true))
        category("Fun", CategoryKind.SPENDING, CategoryPlan(RolloverMode.CARRY))
        plan.updateRollovers(LocalDate.parse("2027-01-10"))
        val d = plan.saveDebt(null, DebtInput(false, "Ivan", Money(80_00), "EUR", "2026-11-01", "2026-12-24", "bike", acc))!!
        plan.addPayment(d, Money(20_00), "2026-11-10", acc, "cash")
        val closed = plan.saveDebt(null, DebtInput(true, "Bank", Money(5_00), "PLN", remind = false))!!
        plan.setClosed(closed, true)
        val before = backup.snapshot()
        assertEquals(4, before.rollovers.size)
        val json = backup.exportJson()
        assertEquals(5, JSONObject(json).getInt("version"))
        budget.deleteEverything()
        assertEquals(0, db.planDao().debts().size + db.planDao().payments().size + db.planDao().rollovers().size)
        backup.importJson(json)
        assertEquals(before.copy(settings = emptyMap()), backup.snapshot().copy(settings = emptyMap()))
        assertNotNull(budget.snapshot().debts.first { it.person == "Bank" }.takeIf { !it.isOpen })
    }
}
