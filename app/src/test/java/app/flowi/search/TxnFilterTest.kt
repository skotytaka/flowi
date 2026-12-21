package app.flowi.search

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.SavedFilterRepository
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Tag
import app.flowi.domain.model.Transfer
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import app.flowi.domain.search.EntryKind
import app.flowi.domain.search.HistoryEntry
import app.flowi.domain.search.TxnFilter
import app.flowi.domain.search.filterTotals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class TxnFilterTest {
    private fun cat(id: Long, name: String, parent: Long? = null) = Category(id, name, CategoryMode.PERCENTAGE, parentId = parent)
    private fun exp(id: Long, minor: Long, date: String, cat: Long, desc: String = "", acc: Long = 1, note: String = "", place: String = "", tags: List<Long> = emptyList()) =
        Txn(id, TxnType.EXPENSE, cat, "", Money(minor), desc, date, seq = id, accountId = acc, note = note, place = place, tags = tags)

    private val data = BudgetData(
        categories = listOf(cat(1, "Food"), cat(2, "Groceries", parent = 1), cat(3, "Fun")),
        accounts = listOf(Account(1, "Main", currency = "EUR"), Account(2, "Dollars", currency = "USD")),
        tags = listOf(Tag(1, "trip"), Tag(2, "kids")),
        txns = listOf(
            exp(1, 10_00, "2026-12-01", 1, "Обід у кафе"),
            exp(2, 25_50, "2026-12-05", 2, "Milk", note = "for the CAKE", tags = listOf(1)),
            exp(3, 99_00, "2026-11-20", 3, "Cinema", acc = 2, place = "Košice", tags = listOf(2)),
            Txn(4, TxnType.INCOME, null, "Salary", Money(2000_00), "", "2026-12-05", seq = 9, accountId = 1),
        ),
        transfers = listOf(Transfer(1, 1, 2, Money(50_00), Money(55_00), BigDecimal("1.1"), "2026-12-06", "for the trip")),
    )
    private val today = LocalDate.parse("2026-12-21")
    private fun ids(f: TxnFilter, resetDay: Int = 1) =
        f.apply(data, resetDay, today).map { (if (it is HistoryEntry.Entry) "e" else "t") + it.id }

    @Test fun `no filter shows everything, newest first`() {
        assertEquals(listOf("t1", "e4", "e2", "e1", "e3"), ids(TxnFilter()))
        assertEquals(listOf("e2", "e1", "e3"), ids(TxnFilter(kind = EntryKind.EXPENSE)))
        assertEquals(listOf("e4"), ids(TxnFilter(kind = EntryKind.INCOME)))
        assertEquals(listOf("t1"), ids(TxnFilter(kind = EntryKind.TRANSFER)))
    }

    @Test fun `text finds notes, descriptions, sources and places in any case and script`() {
        assertEquals(listOf("e2"), ids(TxnFilter(text = "cake")))
        assertEquals(listOf("e1"), ids(TxnFilter(text = "ОБІД")))
        assertEquals(listOf("e4"), ids(TxnFilter(text = "sal")))
        assertEquals(listOf("e3"), ids(TxnFilter(text = "KOŠICE")))
        assertEquals(listOf("t1"), ids(TxnFilter(text = "trip")))
        // every word, in any field
        assertEquals(listOf("e2"), ids(TxnFilter(text = " milk  cake ")))
        assertTrue(ids(TxnFilter(text = "milk cinema")).isEmpty())
        // % and _ are plain text
        assertTrue(ids(TxnFilter(text = "%")).isEmpty())
    }

    @Test fun `amount and date ranges include their ends`() {
        assertEquals(listOf("e2", "e1"), ids(TxnFilter(min = Money(10_00), max = Money(25_50))))
        assertEquals(listOf("t1"), ids(TxnFilter(min = Money(55_00), max = Money(60_00))))    // either side of a transfer
        assertEquals(listOf("e4", "e2", "e1"), ids(TxnFilter(from = "2026-12-01", to = "2026-12-05")))
        assertEquals(listOf("t1", "e4", "e2", "e1"), ids(TxnFilter(thisMonth = true)))
        // a budget month from the 6th
        assertEquals(listOf("t1"), ids(TxnFilter(thisMonth = true), resetDay = 6))
    }

    @Test fun `accounts, categories with children, and tags`() {
        assertEquals(listOf("t1", "e3"), ids(TxnFilter(accounts = setOf(2))))
        assertEquals(listOf("e2", "e1"), ids(TxnFilter(categories = setOf(1))))
        assertEquals(listOf("e2"), ids(TxnFilter(categories = setOf(2))))
        assertEquals(listOf("e2", "e3"), ids(TxnFilter(tags = setOf(1, 2))))
        assertEquals(listOf("e2"), ids(TxnFilter(tags = setOf(1, 2), categories = setOf(1))))
        // what was deleted since no longer filters
        assertEquals(TxnFilter(tags = setOf(1)), TxnFilter(tags = setOf(1, 77), accounts = setOf(9), categories = setOf(8)).existing(data))
    }

    @Test fun `totals are in the main currency and say what has no rate`() {
        val rows = TxnFilter().apply(data, 1, today)
        val t = filterTotals(rows, data, MoneyConverter("EUR", FxTable.EMPTY))
        assertEquals(Money(35_50), t.expenses)
        assertEquals(Money(2000_00), t.incomes)
        assertEquals(5, t.count)
        assertEquals(1, t.unconverted)
    }

    @Test fun `a filter survives JSON, and broken JSON is an empty filter`() {
        val f = TxnFilter("a b", EntryKind.INCOME, Money(1), Money(2_00), "2026-01-01", "2026-02-01", true, setOf(1, 2), setOf(3), setOf(4))
        assertEquals(f, TxnFilter.fromJson(f.toJson()))
        assertEquals(TxnFilter(), TxnFilter.fromJson(TxnFilter().toJson()))
        assertEquals(TxnFilter(), TxnFilter.fromJson("nope"))
    }

    @Test fun `saved filters - save, replace, rename, reorder, delete and undo`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), FlowiDatabase::class.java).allowMainThreadQueries().build()
        val repo = SavedFilterRepository(db)
        suspend fun names() = repo.observe().first().map { it.name }
        val a = repo.save("Big", TxnFilter(min = Money(100_00)))!!
        val b = repo.save("Trip", TxnFilter(tags = setOf(1)))!!
        assertEquals(a, repo.save("big", TxnFilter(min = Money(200_00))))
        assertEquals(Money(200_00), repo.observe().first().first { it.id == a }.filter.min)
        assertNull(repo.save("  ", TxnFilter()))
        repo.move(b, -1)
        assertEquals(listOf("Trip", "big"), names())
        assertFalse(repo.rename(b, "BIG"))
        assertTrue(repo.rename(b, "Journey"))
        val row = repo.delete(b)!!
        assertEquals(listOf("big"), names())
        assertTrue(repo.restore(row))
        assertEquals(listOf("Journey", "big"), names())
        db.close()
    }
}
