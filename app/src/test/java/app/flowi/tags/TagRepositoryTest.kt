package app.flowi.tags

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.TagRepository
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.budget.tagTotals
import app.flowi.domain.model.EntryExtras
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
class TagRepositoryTest {
    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var tags: TagRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T09:00:00Z"), ZoneOffset.UTC)
    private var cat = 0L

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), FlowiDatabase::class.java).allowMainThreadQueries().build()
        budget = BudgetRepository(db, clock)
        tags = TagRepository(db)
        cat = budget.ensureUnallocated()
        Unit
    }

    @After fun tearDown() = db.close()

    private suspend fun spend(amount: Long, date: String, vararg t: Long) =
        budget.addExpense(cat, Money(amount), "x", date, extras = EntryExtras(tags = t.toList()))!!

    @Test fun `names are cleaned and unique ignoring case, Cyrillic too`() = runBlocking {
        val a = tags.getOrCreate("  #Trip   2026 ")!!
        assertEquals(a, tags.getOrCreate("trip 2026"))
        val b = tags.getOrCreate("Їжа")!!
        assertEquals(b, tags.getOrCreate("їжа"))
        assertNull(tags.getOrCreate(" # "))
        assertFalse(tags.rename(b, "TRIP 2026"))
        assertTrue(tags.rename(a, "TRIP 2026"))
        assertEquals("TRIP 2026", db.tagDao().byId(a)!!.name)
    }

    @Test fun `totals per tag follow the period and count an entry for each of its tags`() = runBlocking {
        val a = tags.getOrCreate("a")!!; val b = tags.getOrCreate("b")!!; tags.getOrCreate("c")
        spend(10_00, "2026-12-02", a, b); spend(5_00, "2026-12-03", a); spend(99_00, "2026-10-01", b)
        budget.addIncome("gift", Money(7_00), "2026-12-04", extras = EntryExtras(tags = listOf(b)))
        val month = tagTotals(budget.snapshot(), PeriodFilter(BudgetPeriod.MONTH, 1, clock))
        assertEquals(listOf("a", "b", "c"), month.map { it.tag.name })
        assertEquals(listOf(15_00L, 10_00L, 0L), month.map { it.expenses.minor })
        assertEquals(7_00L, month[1].incomes.minor)
        assertEquals(109_00L, tagTotals(budget.snapshot(), PeriodFilter(BudgetPeriod.ALL, 1, clock)).first { it.tag.id == b }.expenses.minor)
    }

    @Test fun `delete and undo put the tag back on its entries`() = runBlocking {
        val a = tags.getOrCreate("a")!!
        val t = spend(1_00, "2026-12-02", a); val gone = spend(2_00, "2026-12-02", a)
        val removal = tags.delete(a)!!
        assertTrue(budget.snapshot().txns.all { it.tags.isEmpty() })
        budget.deleteTxn(gone)
        assertTrue(tags.restore(removal))
        assertEquals(listOf(t to listOf(a)), budget.snapshot().txns.map { it.id to it.tags })
    }

    @Test fun `merge moves links without duplicates, undo splits them again`() = runBlocking {
        val a = tags.getOrCreate("a")!!; val b = tags.getOrCreate("b")!!
        val onlyA = spend(1_00, "2026-12-02", a); val both = spend(2_00, "2026-12-02", a, b)
        val removal = tags.merge(a, b)!!
        assertEquals(mapOf(onlyA to listOf(b), both to listOf(b)), budget.snapshot().txns.associate { it.id to it.tags })
        assertNull(tags.merge(b, b))
        assertTrue(tags.restore(removal))
        assertEquals(mapOf(onlyA to listOf(a), both to listOf(a, b)), budget.snapshot().txns.associate { it.id to it.tags.sorted() })
    }

    @Test fun `editing keeps the extras unless they are given`() = runBlocking {
        val a = tags.getOrCreate("a")!!
        val id = budget.addExpense(cat, Money(1_00), "x", "2026-12-02", extras = EntryExtras(" hi ", listOf(a), "Shop"))!!
        budget.updateExpense(id, cat, Money(2_00), "y", "")
        budget.snapshot().txns.single().let { assertEquals(listOf("hi", "Shop", listOf(a)), listOf(it.note, it.place, it.tags)) }
        budget.updateExpense(id, cat, Money(2_00), "y", "", extras = EntryExtras())
        budget.snapshot().txns.single().let { assertEquals(listOf("", "", emptyList<Long>()), listOf(it.note, it.place, it.tags)) }
    }
}
