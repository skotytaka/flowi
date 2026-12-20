package app.flowi.recurring

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.TagEntity
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.RecurringRepository
import app.flowi.data.repository.RuleInput
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType
import app.flowi.domain.recurring.Frequency
import app.flowi.domain.recurring.RuleMode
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
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class RecurringRepositoryTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private var now = Instant.parse("2026-12-20T09:00:00Z")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now
    }
    private fun repo() = RecurringRepository(db, clock)
    private var account = 0L
    private var rent = 0L

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        budget = BudgetRepository(db, clock)
        budget.ensureUnallocated()
        account = budget.ensureDefaultAccount()
        budget.saveCategory(null, "Rent", CategoryMode.MONTHLY, 0, Money(1000_00), false, CategoryKind.SPENDING)
        rent = db.categoryDao().all().first { it.name == "Rent" }.id
        Unit
    }

    @After fun tearDown() = db.close()

    private fun rentRule(mode: RuleMode = RuleMode.AUTO, start: String = "2026-09-30", count: Int? = null, tags: List<Long> = emptyList()) =
        RuleInput(TxnType.EXPENSE, Money(800_00), account, rent, "Flat", note = "landlord", frequency = Frequency.MONTHLY,
            monthDay = 30, startDate = start, maxCount = count, mode = mode, tags = tags)

    @Test fun `auto rule catches up every missed month once, with its tags and note`() = runBlocking {
        val tag = db.tagDao().insert(TagEntity(name = "home"))
        val id = repo().save(null, rentRule(tags = listOf(tag)))!!
        assertEquals(3, repo().catchUp(LocalDate.parse("2026-12-20")).added)       // 30 Sep, 30 Oct, 30 Nov
        // again (daily job, app start, reboot): nothing new
        assertEquals(0, repo().catchUp(LocalDate.parse("2026-12-20")).added)
        assertEquals(0, repo().catchUp(LocalDate.parse("2026-12-29")).added)
        val txns = budget.snapshot().txns
        assertEquals(listOf("2026-09-30", "2026-10-30", "2026-11-30"), txns.map { it.date })
        assertTrue(txns.all { it.amount == Money(800_00) && it.categoryId == rent && it.note == "landlord" && it.tags == listOf(tag) })
        assertEquals(3, db.recurringDao().occurrences().count { it.ruleId == id && it.txnId != null })
        // a month later
        assertEquals(1, repo().catchUp(LocalDate.parse("2026-12-30")).added)
    }

    @Test fun `deleting an added entry does not bring it back`() = runBlocking {
        repo().save(null, rentRule(start = "2026-11-30"))
        repo().catchUp(LocalDate.parse("2026-12-20"))
        val t = budget.snapshot().txns.single()
        budget.deleteTxn(t.id)
        repo().catchUp(LocalDate.parse("2026-12-20"))
        assertTrue(budget.snapshot().txns.isEmpty())
        assertNull(db.recurringDao().occurrences().single().txnId)
    }

    @Test fun `ask me rule fills the inbox - confirm, edit and skip`() = runBlocking {
        repo().save(null, rentRule(mode = RuleMode.ASK))
        assertEquals(3, repo().catchUp(LocalDate.parse("2026-12-20")).pending)
        val pending = db.recurringDao().occurrences()
        assertTrue(budget.snapshot().txns.isEmpty())
        assertNotNull(repo().confirm(pending[0].id))
        // edit then confirm: another amount, same date unless changed
        val draft = app.flowi.domain.model.EntryDraft(TxnType.EXPENSE, Money(750_00), rent, account, "Flat (discount)", "")
        assertNotNull(repo().confirm(pending[1].id, draft))
        assertTrue(repo().skip(pending[2].id))
        assertNull(repo().confirm(pending[2].id))                // skipped: not confirmable
        assertTrue(repo().unskip(pending[2].id))                 // undo
        assertTrue(repo().skip(pending[2].id))
        val txns = budget.snapshot().txns.sortedBy { it.date }
        assertEquals(listOf("2026-09-30" to Money(800_00), "2026-10-30" to Money(750_00)), txns.map { it.date to it.amount })
        assertNull(repo().confirm(pending[0].id))                // already added
        assertEquals(0, repo().catchUp(LocalDate.parse("2026-12-20")).pending)
    }

    @Test fun `editing a rule changes only future dates`() = runBlocking {
        now = Instant.parse("2026-11-01T09:00:00Z")
        val id = repo().save(null, rentRule())!!
        repo().catchUp(LocalDate.parse("2026-11-01"))           // 30 Sep, 30 Oct
        now = Instant.parse("2026-12-20T09:00:00Z")
        // the rent goes up, and the day moves to the 5th
        repo().save(id, rentRule().copy(amount = Money(900_00), monthDay = 5))
        repo().catchUp(LocalDate.parse("2027-01-10"))
        val txns = budget.snapshot().txns.sortedBy { it.date }.map { it.date to it.amount.minor }
        // the edit applies from today: dates up to yesterday that were not handled yet are not added
        // with the new values (30 Nov, 5 Dec); the next one is 5 Jan with the new amount
        assertEquals(listOf("2026-09-30" to 800_00L, "2026-10-30" to 800_00L, "2027-01-05" to 900_00L), txns)
    }

    @Test fun `an archived category sends auto dates to the inbox`() = runBlocking {
        repo().save(null, rentRule(start = "2026-12-01"))
        budget.addExpense(rent, Money(1_00), "", "2026-12-01")    // so the category is archived, not deleted
        budget.deleteCategory(rent)
        repo().catchUp(LocalDate.parse("2027-01-01"))
        assertEquals(1, budget.snapshot().txns.size)
        assertEquals(1, db.recurringDao().occurrences().count { it.status == "pending" })
    }

    @Test fun `count, pause and delete with undo`() = runBlocking {
        val id = repo().save(null, rentRule(count = 2))!!
        assertEquals(2, repo().catchUp(LocalDate.parse("2027-06-01")).added)
        val id2 = repo().save(null, rentRule(start = "2026-12-01"))!!
        repo().setPaused(id2, true)
        assertEquals(0, repo().catchUp(LocalDate.parse("2027-01-01")).added)
        now = Instant.parse("2027-02-10T09:00:00Z")
        repo().setPaused(id2, false)                               // the paused months are not added later
        assertEquals(0, repo().catchUp(LocalDate.parse("2027-02-10")).added)
        val d = repo().delete(id)!!
        assertNull(db.recurringDao().rule(id))
        assertEquals(2, budget.snapshot().txns.size)              // its entries stay
        assertTrue(repo().restore(d))
        assertEquals(2, db.recurringDao().occurrenceCount(id))
        // the restored rule has used its count; the resumed one goes on from today
        assertEquals(4, repo().catchUp(LocalDate.parse("2027-06-01")).added)
        assertEquals(2, db.recurringDao().occurrenceCount(id))
    }

    @Test fun `invalid rules are refused`() = runBlocking {
        assertNull(repo().save(null, rentRule().copy(amount = Money.ZERO)))
        assertNull(repo().save(null, rentRule().copy(startDate = "x")))
        assertNull(repo().save(null, rentRule().copy(endDate = "2026-01-01")))
        assertNull(repo().save(null, rentRule().copy(categoryId = null)))
        assertNull(repo().save(null, rentRule().copy(type = TxnType.INCOME)))
        assertNull(repo().save(null, rentRule().copy(interval = 0)))
        assertFalse(db.recurringDao().rules().isNotEmpty())
    }
}
