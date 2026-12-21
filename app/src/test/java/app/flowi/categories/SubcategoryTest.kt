package app.flowi.categories

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.ChildrenAction
import app.flowi.data.repository.SaveCategoryResult
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.BudgetSummary
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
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

@RunWith(RobolectricTestRunner::class)
class SubcategoryTest {
    private lateinit var db: FlowiDatabase
    private lateinit var repo: BudgetRepository
    private var food = 0L; private var groceries = 0L; private var eatingOut = 0L; private var fun_ = 0L

    private suspend fun top(name: String, bps: Int) =
        repo.saveCategory(null, name, CategoryMode.PERCENTAGE, bps, Money.ZERO, false, CategoryKind.SPENDING)
    private suspend fun child(name: String, parent: Long, id: Long? = null) =
        repo.saveCategory(id, name, CategoryMode.PERCENTAGE, 0, Money.ZERO, false, CategoryKind.SPENDING, parent)
    private suspend fun idOf(name: String) = db.categoryDao().all().first { it.name == name }.id
    private suspend fun summary(): BudgetSummary = BudgetCalculator.summarize(repo.snapshot(), PeriodFilter(BudgetPeriod.ALL, 1))

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), FlowiDatabase::class.java).allowMainThreadQueries().build()
        repo = BudgetRepository(db)
        repo.ensureUnallocated(); repo.ensureDefaultAccount()
        top("Food", 5000); top("Fun", 5000)
        food = idOf("Food"); fun_ = idOf("Fun")
        assertEquals(SaveCategoryResult.SAVED, child("Groceries", food)); assertEquals(SaveCategoryResult.SAVED, child("Eating out", food))
        groceries = idOf("Groceries"); eatingOut = idOf("Eating out")
        repo.addIncome("Salary", Money(1000_00), "2026-12-01")
        repo.addExpense(food, Money(50_00), "", "2026-12-02")
        repo.addExpense(groceries, Money(100_00), "", "2026-12-02")
        Unit
    }

    @After fun tearDown() = db.close()

    @Test fun `spending in subcategories counts toward the parent budget`() = runBlocking {
        val s = summary()
        assertEquals(listOf(food, fun_), s.lines.map { it.category.id })
        assertEquals(Money(150_00), s.line(food)!!.spent)
        assertEquals(Money(350_00), s.remaining(food))
        assertEquals(s.remaining(food), s.remaining(groceries))
        // stats level: each on its own
        assertEquals(mapOf(food to Money(50_00), groceries to Money(100_00)), s.spentByCategory)
        assertEquals(Money(500_00), s.allocation.byCategory[food])
    }

    @Test fun `children come after their parent and are not budget lines of their own`() = runBlocking {
        val d = repo.snapshot()
        assertEquals(listOf("Food", "Groceries", "Eating out", "Fun"), d.spendable.map { it.name })
        assertEquals(food, d.budgetCategory(groceries)!!.id)
        // reordering the parents leaves the children alone
        repo.setCategoryOrder(listOf(fun_, food))
        assertEquals(listOf("Fun", "Food", "Groceries", "Eating out"), repo.snapshot().spendable.map { it.name })
    }

    @Test fun `one level only, and names stay unique`() = runBlocking {
        assertEquals(SaveCategoryResult.INVALID, child("Deep", groceries))
        assertEquals(SaveCategoryResult.INVALID, child("Food", fun_, id = food))      // has children
        assertEquals(SaveCategoryResult.INVALID, child("Food", food, id = food))
        assertEquals(SaveCategoryResult.DUPLICATE_NAME, child("Fun", food))
        // a category without children may become one, and back
        assertEquals(SaveCategoryResult.SAVED, child("Fun", food, id = fun_))
        assertEquals(Money(150_00), summary().line(food)!!.spent)
        assertEquals(SaveCategoryResult.SAVED, repo.saveCategory(fun_, "Fun", CategoryMode.PERCENTAGE, 5000, Money.ZERO, false, CategoryKind.SPENDING))
        assertNull(repo.snapshot().category(fun_)!!.parentId)
    }

    @Test fun `delete the parent and move the children up, with undo`() = runBlocking {
        val before = repo.snapshot().categories
        val d = repo.deleteCategory(food, ChildrenAction.MOVE_UP)!!
        assertTrue(d.archived)
        val now = repo.snapshot()
        assertEquals(setOf("Fun", "Groceries", "Eating out"), now.active.map { it.name }.toSet())
        assertEquals(Money(100_00), summary().line(groceries)!!.spent)
        assertTrue(repo.undoDeleteCategory(d))
        assertEquals(before, repo.snapshot().categories)
    }

    @Test fun `delete the parent with its children, with undo`() = runBlocking {
        val before = repo.snapshot().categories
        val d = repo.deleteCategory(food, ChildrenAction.TOGETHER)!!
        val now = repo.snapshot()
        assertEquals(listOf("Fun"), now.spendable.map { it.name })
        assertNull(now.category(eatingOut))                     // never used: gone
        assertTrue(now.category(groceries)!!.isArchived)        // has an expense: kept
        assertEquals(2, now.expenses.size)
        assertTrue(repo.undoDeleteCategory(d))
        assertEquals(before, repo.snapshot().categories)
    }

    @Test fun `an unused parent of a used child is archived, not deleted`() = runBlocking {
        child("Cinema", fun_); repo.addExpense(idOf("Cinema"), Money(5_00), "", "2026-12-03")
        assertTrue(repo.deleteCategory(fun_)!!.archived)
        assertEquals(fun_, repo.snapshot().category(idOf("Cinema"))!!.parentId)
    }

    @Test fun `deleting a category's data includes its subcategories`() = runBlocking {
        val p = repo.previewCategory(food, MoneyConverter.identity("USD"))
        assertEquals(2 to Money(150_00), p.expenses)
        repo.deleteCategoryData(food, alsoCategory = true)
        val d = repo.snapshot()
        assertTrue(d.expenses.isEmpty())
        assertEquals(listOf("Fun"), d.categories.filter { !it.isUnallocated }.map { it.name })
        assertFalse(d.incomes.isEmpty())
    }
}
