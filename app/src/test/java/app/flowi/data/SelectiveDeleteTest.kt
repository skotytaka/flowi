package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.model.Money
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.runBlocking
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
import java.time.ZoneOffset

/** Settings → Delete data: by period, by category, everything. */
@RunWith(RobolectricTestRunner::class)
class SelectiveDeleteTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var settings: SettingsRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("legacy/$name")!!.readText()

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsRepository(db, fakeSecretBox())
        budget = BudgetRepository(db, clock)
        // 3 incomes, 8 expenses (one with an unreadable date), an archived category
        BackupRepository(db, settings, "test", clock).importLegacyJson(fixture("v097_full.json"))
        Unit
    }

    @After fun tearDown() = db.close()

    @Test fun `by period counts and deletes both kinds of entries, inclusive`() = runBlocking {
        val d = budget.snapshot()
        val inRange = d.txns.filter { it.date.length == 10 && it.date >= "2026-12-01" && it.date <= "2026-12-31" }
        val p = budget.previewRange("2026-12-01", "31.12.2026", app.flowi.domain.currency.MoneyConverter.identity("EUR"))!!
        assertEquals(inRange.count { it.type == app.flowi.domain.model.TxnType.EXPENSE }, p.expenses.first)
        assertEquals(inRange.count { it.type == app.flowi.domain.model.TxnType.INCOME }, p.incomes.first)
        assertEquals(Money.sum(inRange.filter { it.type == app.flowi.domain.model.TxnType.EXPENSE }.map { it.amount }), p.expenses.second)
        assertTrue(budget.deleteRange("2026-12-01", "2026-12-31"))
        val after = budget.snapshot()
        assertEquals(d.txns.size - inRange.size, after.txns.size)
        assertTrue(after.txns.none { it.date.length == 10 && it.date >= "2026-12-01" && it.date <= "2026-12-31" })
        assertTrue(after.txns.any { it.date == "someday" })              // unreadable dates are never matched
        assertEquals(d.categories, after.categories)                       // categories stay
    }

    @Test fun `by period refuses a reversed or unreadable range`() = runBlocking {
        val before = budget.snapshot()
        assertNull(budget.previewRange("2026-12-31", "2026-12-01", app.flowi.domain.currency.MoneyConverter.identity("EUR")))
        assertNull(budget.previewRange("x", "2026-12-01", app.flowi.domain.currency.MoneyConverter.identity("EUR")))
        assertTrue(!budget.deleteRange("2026-12-31", "2026-12-01"))
        assertEquals(before, budget.snapshot())
    }

    @Test fun `by category deletes its expenses and keeps or removes the category`() = runBlocking {
        val food = budget.snapshot().active.single { it.name == "Food" }
        val p = budget.previewCategory(food.id, app.flowi.domain.currency.MoneyConverter.identity("EUR"))
        assertEquals(Money(12345), p.expenses.second)
        val others = budget.snapshot().expenses.filter { it.categoryId != food.id }
        budget.deleteCategoryData(food.id, alsoCategory = false)
        assertEquals(others, budget.snapshot().expenses)
        assertNotNull(budget.snapshot().active.singleOrNull { it.name == "Food" })
        budget.deleteCategoryData(food.id, alsoCategory = true)
        assertNull(budget.snapshot().categories.singleOrNull { it.name == "Food" })
        assertEquals(others, budget.snapshot().expenses)
    }

    @Test fun `by category also cleans up an archived category`() = runBlocking {
        val old = budget.snapshot().categories.single { it.name == "Old hobby" }
        budget.deleteCategoryData(old.id, alsoCategory = true)
        val d = budget.snapshot()
        assertNull(d.categories.singleOrNull { it.name == "Old hobby" })
        assertTrue(d.expenses.none { it.categoryId == old.id })
    }

    @Test fun `the Unallocated row survives deleting its expenses`() = runBlocking {
        val u = budget.snapshot().unallocated!!
        budget.deleteCategoryData(u.id, alsoCategory = true)
        assertNotNull(budget.snapshot().unallocated)
        assertTrue(budget.snapshot().expenses.none { it.categoryId == u.id })
    }

    @Test fun `everything removes data but keeps settings and keys`() = runBlocking {
        val p = budget.previewAll(app.flowi.domain.currency.MoneyConverter.identity("EUR"))
        assertEquals(8, p.expenses.first)
        assertEquals(3, p.incomes.first)
        assertEquals(5, p.categories)
        budget.deleteEverything()
        val d = budget.snapshot()
        assertTrue(d.txns.isEmpty())
        assertEquals(listOf(true), d.categories.map { it.isUnallocated })
        assertTrue(budget.previewAll(app.flowi.domain.currency.MoneyConverter.identity("EUR")).isEmpty)
        assertEquals("uk", settings.get(SettingKeys.LANGUAGE))
        assertEquals("EUR", settings.get(SettingKeys.CURRENCY))
        assertEquals("sk-test-123", settings.apiKey())
    }
}
