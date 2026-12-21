package app.flowi.favourites

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.AccountInput
import app.flowi.data.repository.AccountRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.TagRepository
import app.flowi.data.repository.TemplateRepository
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.budget.canAddAtOnce
import app.flowi.domain.budget.quickAddAccount
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.QuickTemplate
import app.flowi.domain.model.TxnType
import kotlinx.coroutines.flow.first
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

@RunWith(RobolectricTestRunner::class)
class FavouritesTest {
    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var repo: TemplateRepository
    private var account = 0L
    private var food = 0L
    private var games = 0L

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), FlowiDatabase::class.java).allowMainThreadQueries().build()
        budget = BudgetRepository(db)
        repo = TemplateRepository(db)
        budget.ensureUnallocated()
        account = budget.ensureDefaultAccount()
        budget.saveCategory(null, "Food", CategoryMode.PERCENTAGE, 1000, Money.ZERO, false, CategoryKind.SPENDING)
        budget.saveCategory(null, "Games", CategoryMode.PERCENTAGE, 1000, Money.ZERO, true, CategoryKind.SPENDING)
        food = db.categoryDao().all().first { it.name == "Food" }.id
        games = db.categoryDao().all().first { it.name == "Games" }.id
        budget.addIncome("Salary", Money(100_00), "2026-12-01")       // 10.00 for each
        Unit
    }

    @After fun tearDown() = db.close()

    private fun fav(text: String, amount: Long? = 3_50, cat: Long? = food) = QuickTemplate(0, TxnType.EXPENSE, amount?.let { Money(it) }, cat, account, text)
    private suspend fun names() = repo.observe().first().map { it.text }

    @Test fun `create, edit, reorder, delete and undo`() = runBlocking {
        val tag = TagRepository(db).getOrCreate("cafe")!!
        val a = repo.save(fav("Coffee").copy(tags = listOf(tag)))
        val b = repo.save(fav("Bus", null))
        val c = repo.save(fav("Lunch"))
        assertEquals(listOf("Coffee", "Bus", "Lunch"), names())
        repo.setOrder(listOf(c, a, b))
        assertEquals(listOf("Lunch", "Coffee", "Bus"), names())
        repo.save(fav("Big coffee", 5_00).copy(id = a, tags = listOf(tag)))
        val removed = repo.delete(a)!!
        assertEquals(listOf("Lunch", "Bus"), names())
        assertTrue(repo.restore(removed))
        val back = repo.observe().first()
        assertEquals(listOf("Lunch", "Big coffee", "Bus"), back.map { it.text })          // at its old place
        assertEquals(QuickTemplate(a, TxnType.EXPENSE, Money(5_00), food, account, "Big coffee", listOf(tag)), back[1])
        assertNull(back[2].amount)
    }

    @Test fun `a favourite of a deleted category stays and asks again`() = runBlocking {
        val id = repo.save(fav("Coffee"))
        budget.deleteCategory(food)
        val f = repo.observe().first().single { it.id == id }
        assertNull(f.categoryId)
        assertFalse(canAddNow(f))
    }

    private suspend fun canAddNow(f: QuickTemplate): Boolean {
        val d = budget.snapshot()
        return canAddAtOnce(f, d, BudgetCalculator.summarize(d, PeriodFilter(BudgetPeriod.ALL, 1)), f.amount)
    }

    @Test fun `one tap respects the budget and the overdraft switch`() = runBlocking {
        assertTrue(canAddNow(fav("Coffee", 10_00)))
        assertFalse(canAddNow(fav("Dinner", 10_01)))              // blocked: the dialog explains
        assertTrue(canAddNow(fav("Game", 10_01, games)))          // overdraft allowed
        assertFalse(canAddNow(fav("Ask", null)))
        assertFalse(canAddNow(fav("No category", 1_00, null)))
        assertTrue(canAddNow(QuickTemplate(0, TxnType.INCOME, Money(5_00), null, account, "Tip")))
        // an archived account must be replaced first
        assertFalse(canAddNow(fav("Coffee").copy(accountId = 999)))
    }

    @Test fun `without an account of its own it shows the account it will be saved to`() = runBlocking {
        val crowns = AccountRepository(db).save(null, AccountInput("Praha", currency = "CZK")).second!!
        budget.addIncome("Gift", Money(100_00), "2026-12-01", crowns)
        val last = budget.lastUsedAccount()
        assertEquals(crowns, last)
        assertEquals(last, quickAddAccount(budget.snapshot(), last))
        // archived or unknown: the same fallback as when saving
        assertEquals(account, quickAddAccount(budget.snapshot(), 999))
        assertEquals(account, quickAddAccount(budget.snapshot(), null))
    }
}
