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
import app.flowi.data.repository.SaveAccountResult
import app.flowi.domain.model.Money
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class AccountRepositoryTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var accounts: AccountRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)
    private var main = 0L

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        db.settingDao().put(SettingEntity(SettingKeys.CURRENCY, "EUR"))
        db.settingDao().put(SettingEntity(SettingKeys.LANGUAGE, "de"))
        budget = BudgetRepository(db, clock)
        accounts = AccountRepository(db, clock)
        budget.ensureUnallocated()
        main = budget.ensureDefaultAccount()
    }

    @After fun tearDown() = db.close()

    private suspend fun add(name: String, currency: String = "USD", start: Long = 0, include: Boolean = true): Long {
        val (r, id) = accounts.save(null, AccountInput(name, currency = currency, startingBalance = Money(start), includeInTotal = include))
        assertEquals(SaveAccountResult.SAVED, r)
        return id!!
    }

    @Test fun `fresh install gets one default account in the main currency and language`() = runBlocking {
        val a = db.accountDao().all().single()
        assertEquals("Hauptkonto", a.name)
        assertEquals("EUR", a.currency)
        assertEquals(main, budget.ensureDefaultAccount())   // no second one
    }

    @Test fun `balance is start plus incomes minus expenses and the start is not income`() = runBlocking {
        val usd = add("Wise", start = 100_00)
        val u = db.categoryDao().unallocated()!!.id
        budget.addIncome("Job", Money(50_00), "2026-12-01", accountId = usd)
        budget.addExpense(u, Money(20_00), "", "2026-12-02", accountId = usd)
        val data = budget.snapshot()
        assertEquals(Money(130_00), data.balance(data.account(usd)!!))
        assertEquals(Money(50_00), data.incomes.sumOf { it.amount.minor }.let(::Money))
        assertEquals(Money.ZERO, data.balance(data.account(main)!!))
    }

    @Test fun `names are unique among active accounts, ignoring case`() = runBlocking {
        add("Cash")
        assertEquals(SaveAccountResult.DUPLICATE_NAME, accounts.save(null, AccountInput("cash ", currency = "EUR")).first)
        assertEquals(SaveAccountResult.INVALID, accounts.save(null, AccountInput("  ", currency = "EUR")).first)
        assertEquals(SaveAccountResult.INVALID, accounts.save(null, AccountInput("X", currency = "XYZ")).first)
    }

    @Test fun `currency is locked once the account has entries`() = runBlocking {
        val usd = add("Wise")
        assertEquals(SaveAccountResult.SAVED, accounts.save(usd, AccountInput("Wise", currency = "GBP")).first)
        budget.addIncome("Job", Money(1_00), "2026-12-01", accountId = usd)
        assertTrue(accounts.isUsed(usd))
        assertEquals(SaveAccountResult.CURRENCY_LOCKED, accounts.save(usd, AccountInput("Wise", currency = "USD")).first)
        // other fields still change
        assertEquals(SaveAccountResult.SAVED, accounts.save(usd, AccountInput("Wise card", currency = "GBP", includeInTotal = false)).first)
        val row = db.accountDao().byId(usd)!!
        assertEquals("GBP", row.currency); assertFalse(row.includeInTotal)
    }

    @Test fun `deleting an unused account deletes it and undo puts it back with its id`() = runBlocking {
        val id = add("Tmp", start = 5_00)
        val d = accounts.delete(id)!!
        assertFalse(d.archived)
        assertNull(db.accountDao().byId(id))
        assertTrue(accounts.undoDelete(d))
        assertEquals(5_00L, db.accountDao().byId(id)!!.startingBalanceMinor)
    }

    @Test fun `deleting an account with entries archives it, entries stay, undo restores`() = runBlocking {
        val id = add("Old")
        budget.addIncome("Job", Money(1_00), "2026-12-01", accountId = id)
        val d = accounts.delete(id)!!
        assertTrue(d.archived)
        assertTrue(db.accountDao().byId(id)!!.archivedAt != 0L)
        assertEquals(1, db.txnDao().all().count { it.accountId == id })
        assertTrue(accounts.undoDelete(d))
        assertEquals(0L, db.accountDao().byId(id)!!.archivedAt)
    }

    @Test fun `the last active account cannot be removed`() = runBlocking {
        assertNull(accounts.delete(main))
        val other = add("Other")
        assertNotNull(accounts.delete(main))
        assertNull(accounts.delete(other))
    }

    @Test fun `new entries go to the chosen account, then default to the last used one`() = runBlocking {
        val usd = add("Wise")
        val i1 = budget.addIncome("A", Money(1), "", accountId = usd)!!
        val i2 = budget.addIncome("B", Money(1), "")!!
        assertEquals(usd, db.txnDao().byId(i1)!!.accountId)
        assertEquals(usd, db.txnDao().byId(i2)!!.accountId)
        assertEquals(usd, budget.lastUsedAccount())
        // an archived account is never used for new entries
        accounts.delete(usd)
        val i3 = budget.addIncome("C", Money(1), "", accountId = usd)!!
        assertEquals(main, db.txnDao().byId(i3)!!.accountId)
    }

    @Test fun `split expense parts all go to one account`() = runBlocking {
        val usd = add("Wise")
        val u = db.categoryDao().unallocated()!!.id
        val ids = budget.addSplitExpense(listOf(u to Money(1_00), u to Money(2_00)), "Dinner", "", accountId = usd)!!
        assertTrue(ids.all { db.txnDao().byId(it)!!.accountId == usd })
    }

    @Test fun `editing an entry can move it to another account`() = runBlocking {
        val usd = add("Wise")
        val id = budget.addIncome("A", Money(1_00), "2026-12-01", accountId = main)!!
        budget.updateIncome(id, "A", Money(1_00), "2026-12-01", accountId = usd)
        assertEquals(usd, db.txnDao().byId(id)!!.accountId)
        budget.updateIncome(id, "A", Money(1_00), "2026-12-01", accountId = 999)   // unknown: kept
        assertEquals(usd, db.txnDao().byId(id)!!.accountId)
    }

    @Test fun `accounts can be reordered and restored at the end`() = runBlocking {
        val a = add("A"); val b = add("B")
        accounts.move(b, -1)
        assertEquals(listOf(main, b, a), budget.snapshot().activeAccounts.map { it.id })
        accounts.move(main, -1)   // already first: nothing happens
        assertEquals(listOf(main, b, a), budget.snapshot().activeAccounts.map { it.id })
        budget.addIncome("x", Money(1), "", accountId = main)
        accounts.delete(main)
        accounts.restore(main)
        assertEquals(listOf(b, a, main), budget.snapshot().activeAccounts.map { it.id })
    }

    @Test fun `delete everything leaves one empty default account`() = runBlocking {
        val usd = add("Wise", start = 10_00)
        budget.addIncome("A", Money(1_00), "", accountId = usd)
        budget.deleteEverything()
        val left = db.accountDao().all().single()
        assertEquals("EUR", left.currency)
        assertEquals(0L, left.startingBalanceMinor)
        assertNull(db.settingDao().get(SettingKeys.LAST_ACCOUNT))
    }

    @Test fun `groups - add, rename, unique names, collapse is remembered, delete keeps accounts`() = runBlocking {
        val g = accounts.addGroup("Savings")!!
        assertNull(accounts.addGroup(" savings "))
        assertNull(accounts.addGroup(""))
        val h = accounts.addGroup("Cards")!!
        assertFalse(accounts.renameGroup(h, "SAVINGS"))
        assertTrue(accounts.renameGroup(h, "Everyday"))
        val a = accounts.save(null, AccountInput("Piggy", currency = "EUR", groupId = g)).second!!
        accounts.setGroupCollapsed(g, true)
        assertTrue(db.accountDao().groupById(g)!!.collapsed)
        accounts.moveGroup(h, -1)
        assertEquals(listOf(h, g), budget.snapshot().groups.sortedBy { it.sortOrder }.map { it.id })
        accounts.deleteGroup(g)
        assertNull(db.accountDao().groupById(g))
        assertNull(db.accountDao().byId(a)!!.groupId)
    }
}
