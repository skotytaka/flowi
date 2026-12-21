package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.SaveCategoryResult
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.BudgetSummary
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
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

/** Targeted writes by id, and the totals derived from them. */
@RunWith(RobolectricTestRunner::class)
class BudgetRepositoryTest {

    private lateinit var db: FlowiDatabase
    private lateinit var repo: BudgetRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        repo = BudgetRepository(db, clock)
        repo.ensureUnallocated()
        Unit
    }

    @After fun tearDown() = db.close()

    private suspend fun pct(name: String, percent: Int) =
        repo.saveCategory(null, name, CategoryMode.PERCENTAGE, percent * 100, Money.ZERO, false, CategoryKind.SPENDING)

    private suspend fun cat(name: String): Category = repo.snapshot().active.single { it.name == name }

    private suspend fun summary(): BudgetSummary =
        BudgetCalculator.summarize(repo.snapshot(), PeriodFilter(BudgetPeriod.ALL, 1, clock))

    private suspend fun spent(name: String) = summary().lines.single { it.category.name == name }.spent

    @Test fun `spending from unallocated uses the real Unallocated row`() = runBlocking {
        repo.addIncome("Job", Money(10000), "2026-12-01")
        val u = repo.snapshot().unallocated!!
        repo.addExpense(u.id, Money(500), "Coffee", "2026-12-02")
        val s = summary()
        assertEquals(Money(500), s.unallocated!!.spent)
        assertEquals(Money(9500), s.remaining(u.id))
        assertFalse(repo.snapshot().active.any { it.isUnallocated })
    }

    @Test fun `percent categories can never exceed 100 percent in total`() = runBlocking {
        assertEquals(SaveCategoryResult.SAVED, pct("A", 60))
        assertEquals(SaveCategoryResult.SAVED, pct("B", 40))
        assertEquals(SaveCategoryResult.OVER_PERCENT_CAP,
            repo.saveCategory(null, "C", CategoryMode.PERCENTAGE, 50, Money.ZERO, false, CategoryKind.SPENDING))
        assertNull(repo.snapshot().active.firstOrNull { it.name == "C" })
        // editing A excludes A itself from the sum
        val a = cat("A")
        repo.saveCategory(a.id, "A", CategoryMode.PERCENTAGE, 5500, Money.ZERO, false, CategoryKind.SPENDING)
        assertEquals(5500, cat("A").valueBps)
        assertEquals(SaveCategoryResult.OVER_PERCENT_CAP,
            repo.saveCategory(a.id, "A", CategoryMode.PERCENTAGE, 6100, Money.ZERO, false, CategoryKind.SPENDING))
        assertEquals(5500, cat("A").valueBps)
        // fixed categories do not count toward the cap
        assertEquals(SaveCategoryResult.SAVED,
            repo.saveCategory(null, "Rent", CategoryMode.MONTHLY, 0, Money(90000), false, CategoryKind.SPENDING))
    }

    @Test fun `names are unique among active categories`() = runBlocking {
        pct("Food", 10)
        assertEquals(SaveCategoryResult.DUPLICATE_NAME, pct(" Food ", 10))
        assertEquals("letter case does not make another category", SaveCategoryResult.DUPLICATE_NAME, pct("fOOD", 10))
        assertEquals(SaveCategoryResult.INVALID, pct("  ", 10))
    }

    @Test fun `a split expense charges every category and parts stay linked`() = runBlocking {
        pct("Food", 50); pct("Fun", 50)
        repo.addIncome("Job", Money(20000), "2026-12-01")
        val ids = repo.addSplitExpense(listOf(cat("Food").id to Money(3000), cat("Fun").id to Money(2000)), "Dinner", "2026-12-02")!!
        assertEquals(Money(3000), spent("Food"))
        assertEquals(Money(2000), spent("Fun"))
        assertEquals(2, repo.snapshot().expenses.map { it.splitGroup }.filter { it.isNotEmpty() }.count())
        assertEquals(1, repo.snapshot().expenses.map { it.splitGroup }.distinct().size)
        repo.deleteTxn(ids[1])
        assertEquals(Money.ZERO, spent("Fun"))
        assertEquals(Money(3000), spent("Food"))
    }

    @Test fun `a split with a non-positive part saves nothing`() = runBlocking {
        pct("Food", 50)
        assertNull(repo.addSplitExpense(listOf(cat("Food").id to Money(100), cat("Food").id to Money.ZERO), "", ""))
        assertTrue(repo.snapshot().expenses.isEmpty())
    }

    @Test fun `editing and deleting entries updates totals`() = runBlocking {
        pct("Food", 50); pct("Fun", 50)
        val inc = repo.addIncome("Job", Money(10000), "2026-12-01")!!
        val exp = repo.addExpense(cat("Food").id, Money(1000), "", "2026-12-02")!!
        assertTrue(repo.updateExpense(exp, cat("Fun").id, Money(1200), "moved", "2026-12-03"))
        assertEquals(Money.ZERO, spent("Food"))
        assertEquals(Money(1200), spent("Fun"))
        assertEquals("2026-12-03", repo.snapshot().expenses.single().date)
        // a blank date keeps the old one
        repo.updateExpense(exp, cat("Fun").id, Money(1200), "moved", "")
        assertEquals("2026-12-03", repo.snapshot().expenses.single().date)
        repo.updateIncome(inc, "Job", Money(15000), "2026-12-01")
        assertEquals(Money(15000), summary().income)
        repo.deleteTxn(inc)
        assertEquals(Money.ZERO, summary().income)
    }

    @Test fun `zero and negative amounts are ignored`() = runBlocking {
        pct("Food", 10)
        assertNull(repo.addIncome("Job", Money.ZERO, "2026-12-01"))
        assertNull(repo.addIncome("Job", Money(-500), "2026-12-01"))
        assertNull(repo.addExpense(cat("Food").id, Money.ZERO, "", "2026-12-01"))
        assertTrue(repo.snapshot().txns.isEmpty())
    }

    @Test fun `empty date means today and new entries get the next order number`() = runBlocking {
        repo.addIncome("A", Money(100), "")
        repo.addIncome("B", Money(100), "")
        val incomes = repo.snapshot().incomes.sortedBy { it.seq }
        assertEquals(listOf("A", "B"), incomes.map { it.source })
        assertEquals("2026-12-20", incomes[0].date)
        assertEquals(incomes[0].seq + 1, incomes[1].seq)
    }

    @Test fun `rename keeps the id and every expense`() = runBlocking {
        pct("Food", 10)
        val food = cat("Food")
        repo.addExpense(food.id, Money(700), "", "2026-12-01")
        repo.saveCategory(food.id, "Groceries", CategoryMode.PERCENTAGE, 1000, Money.ZERO, false, CategoryKind.SPENDING)
        assertEquals(food.id, cat("Groceries").id)
        assertEquals(Money(700), spent("Groceries"))
    }

    @Test fun `deleting a category with expenses archives it, an empty one is removed`() = runBlocking {
        pct("Food", 10); pct("Empty", 10)
        val food = cat("Food")
        repo.addExpense(food.id, Money(700), "", "2026-12-01")
        assertTrue(repo.deleteCategory(food.id)!!.archived)
        assertFalse(repo.deleteCategory(cat("Empty").id)!!.archived)
        val all = repo.snapshot().categories
        assertNull(all.firstOrNull { it.name == "Empty" })
        assertTrue(all.single { it.name == "Food" }.isArchived)
        assertEquals(1, repo.snapshot().expenses.size)
        // a new "Food" is a new row, not a merge
        pct("Food", 10)
        assertTrue(cat("Food").id != food.id)
        assertEquals(Money.ZERO, spent("Food"))
    }

    @Test fun `archive stamps never collide, even for the same name`() = runBlocking {
        repeat(3) {
            pct("Food", 10)
            val id = cat("Food").id
            repo.addExpense(id, Money(100), "", "2026-12-01")
            assertTrue(repo.deleteCategory(id)!!.archived)
        }
        val stamps = repo.snapshot().categories.filter { it.name == "Food" }.map { it.archivedAt }
        assertEquals(3, stamps.toSet().size)
    }

    @Test fun `the Unallocated row cannot be deleted`() = runBlocking {
        assertNull(repo.deleteCategory(repo.snapshot().unallocated!!.id))
        assertNotNull(repo.snapshot().unallocated)
    }

    @Test fun `drag and drop order is saved`() = runBlocking {
        pct("A", 10); pct("B", 10); pct("C", 10)
        val ids = repo.snapshot().active.map { it.id }
        repo.setCategoryOrder(listOf(ids[2], ids[0], ids[1]))
        assertEquals(listOf("C", "A", "B"), repo.snapshot().active.map { it.name })
        // a new category goes to the end
        pct("D", 10)
        assertEquals(listOf("C", "A", "B", "D"), repo.snapshot().active.map { it.name })
    }

    @Test fun `delete everything keeps only the Unallocated row`() = runBlocking {
        pct("A", 10)
        repo.addIncome("Job", Money(100), "")
        repo.deleteEverything()
        val d = repo.snapshot()
        assertTrue(d.txns.isEmpty())
        assertEquals(listOf(true), d.categories.map { it.isUnallocated })
    }

    // ── Undo ──

    @Test fun `undo puts a deleted entry back with the same id and values`() = runBlocking {
        pct("Food", 50)
        val id = repo.addExpense(cat("Food").id, Money(1234), "Lunch", "2026-12-02")!!
        val before = repo.snapshot()
        val deleted = repo.deleteTxn(id)!!
        assertTrue(repo.snapshot().expenses.isEmpty())
        assertTrue(repo.restoreTxns(listOf(deleted)))
        assertEquals(before, repo.snapshot())
        assertNull(repo.deleteTxn(9999))
    }

    @Test fun `undo of an income keeps its order number`() = runBlocking {
        repo.addIncome("A", Money(100), "2026-12-01")
        val b = repo.addIncome("B", Money(200), "2026-12-01")!!
        repo.addIncome("C", Money(300), "2026-12-01")
        val before = repo.snapshot()
        repo.restoreTxns(listOf(repo.deleteTxn(b)!!))
        assertEquals(before, repo.snapshot())
    }

    @Test fun `undo of an archived category makes it active again with its expenses`() = runBlocking {
        pct("Food", 50)
        val food = cat("Food")
        repo.addExpense(food.id, Money(700), "", "2026-12-01")
        val before = repo.snapshot()
        val d = repo.deleteCategory(food.id)!!
        assertTrue(d.archived)
        assertTrue(repo.undoDeleteCategory(d))
        assertEquals(before, repo.snapshot())
        assertEquals(Money(700), spent("Food"))
    }

    @Test fun `undo of a removed empty category restores the same row`() = runBlocking {
        pct("A", 10); pct("Empty", 20); pct("C", 10)
        val before = repo.snapshot()
        val d = repo.deleteCategory(cat("Empty").id)!!
        assertFalse(d.archived)
        assertTrue(repo.undoDeleteCategory(d))
        assertEquals(before, repo.snapshot())
        assertEquals(listOf("A", "Empty", "C"), repo.snapshot().active.map { it.name })
    }

    @Test fun `undo fails safely when the name was taken again meanwhile`() = runBlocking {
        pct("Food", 10)
        val food = cat("Food")
        repo.addExpense(food.id, Money(700), "", "2026-12-01")
        val d = repo.deleteCategory(food.id)!!
        pct("Food", 10)
        val before = repo.snapshot()
        assertFalse(repo.undoDeleteCategory(d))
        assertEquals(before, repo.snapshot())
    }

    @Test fun `undo of an entry fails safely when its category is gone`() = runBlocking {
        pct("Food", 10)
        val food = cat("Food")
        val e = repo.deleteTxn(repo.addExpense(food.id, Money(100), "", "")!!)!!
        repo.deleteCategory(food.id)
        val before = repo.snapshot()
        assertFalse(repo.restoreTxns(listOf(e)))
        assertEquals(before, repo.snapshot())
    }
}
