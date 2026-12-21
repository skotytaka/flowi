package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.AccountRepository
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.FirstSteps
import app.flowi.data.repository.OnboardingRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.data.repository.StarterCategory
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.HomeBlock
import app.flowi.domain.model.HomeLayout
import app.flowi.domain.model.Money
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock

@RunWith(RobolectricTestRunner::class)
class OnboardingTest {
    private lateinit var db: FlowiDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var budget: BudgetRepository
    private lateinit var start: OnboardingRepository

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), FlowiDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsRepository(db, fakeSecretBox())
        budget = BudgetRepository(db, Clock.systemUTC())
        start = OnboardingRepository(db, settings, budget, AccountRepository(db, Clock.systemUTC()))
    }

    @After fun close() = db.close()

    @Test fun `only an empty new install sees the first pages`() = runBlocking {
        assertTrue(start.isNeeded())
        budget.ensureUnallocated()
        budget.ensureDefaultAccount()
        assertTrue("closed on the first page: shown again", start.isNeeded())
        budget.addIncome("Salary", Money(100), "2026-12-01", null)
        assertFalse("someone who updates has data", start.isNeeded())
        budget.deleteTxns(budget.snapshot().txns.map { it.id })
        assertFalse("and is not asked later either", start.isNeeded())
    }

    @Test fun `the phone's language is suggested, a chosen one stays`() = runBlocking {
        start.suggestLanguage("fr", setOf("en", "sk"))
        assertEquals("en", settings.observe().first().language)
        start.suggestLanguage("sk", setOf("en", "sk"))
        assertEquals("sk", settings.observe().first().language)
        start.suggestLanguage("en", setOf("en", "sk"))
        assertEquals("sk", settings.observe().first().language)
    }

    @Test fun `the answers become the account, the currency and the categories`() = runBlocking {
        budget.ensureUnallocated()
        budget.ensureDefaultAccount()
        start.apply(FirstSteps("EUR", "Card", Money(150_00), listOf(StarterCategory("Food", 2500, CategoryKind.SPENDING), StarterCategory("Savings", 1000, CategoryKind.SAVING))))
        val d = budget.snapshot()
        val a = d.accounts.single()
        assertEquals(Triple("Card", "EUR", Money(150_00)), Triple(a.name, a.currency, a.startingBalance))
        assertEquals("EUR", settings.observe().first().currency)
        assertEquals(listOf("Food" to 2500, "Savings" to 1000), d.active.map { it.name to it.valueBps })
        assertTrue("a starting balance is not income", d.txns.isEmpty())
        assertFalse(start.isNeeded())
    }

    @Test fun `the home layout is kept, and travels in backups`() = runBlocking {
        val changed = HomeLayout().move(HomeBlock.CATEGORIES, -5).show(HomeBlock.PLAN, false)
        assertEquals(HomeBlock.CATEGORIES, changed.visible.first())
        assertFalse(HomeBlock.PLAN in changed.visible)
        settings.put("home_layout", changed.save())
        assertEquals(changed, settings.observe().first().homeLayout)
        assertTrue(changed.save() in BackupRepository(db, settings, "test", Clock.systemUTC()).exportJson())
    }

    @Test fun `an unknown or damaged layout never loses a part`() {
        assertEquals(HomeLayout(), HomeLayout.read(null))
        assertEquals(HomeLayout(), HomeLayout.read("nonsense,,;"))
        val l = HomeLayout.read("categories,-plan,plan,later,categories")
        assertEquals(HomeBlock.entries.toSet(), l.order.toSet())
        assertEquals(HomeBlock.entries.size, l.order.size)
        assertEquals(setOf(HomeBlock.PLAN), l.hidden)
        assertEquals(HomeLayout().move(HomeBlock.BALANCE, -1), HomeLayout())
    }
}
