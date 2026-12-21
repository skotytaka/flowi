package app.flowi.smart

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.photo.PhotoStore
import app.flowi.data.repository.BudgetRepository
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType
import app.flowi.ui.smart.ReviewRow
import app.flowi.ui.smart.rowProblem
import app.flowi.ui.smart.rowsOverBudget
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Saving what the user has checked: together or not at all, and never more than a category allows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewedEntriesTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: FlowiDatabase
    private lateinit var repo: BudgetRepository
    private var food = 0L
    private var home = 0L

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        repo = BudgetRepository(db, Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"), ZoneOffset.UTC))
        repo.ensureUnallocated()
        repo.saveCategory(null, "Food", CategoryMode.PERCENTAGE, 1000, Money.ZERO, false, CategoryKind.SPENDING)
        repo.saveCategory(null, "Home", CategoryMode.PERCENTAGE, 1000, Money.ZERO, true, CategoryKind.SPENDING)
        food = repo.snapshot().categories.first { it.name == "Food" }.id
        home = repo.snapshot().categories.first { it.name == "Home" }.id
    }

    @After fun tearDown() = db.close()

    private fun draft(amount: Long, cat: Long?, date: String = "2026-12-20") = EntryDraft(TxnType.EXPENSE, Money(amount), cat, null, "Shop", date)

    @Test fun `parts of one receipt belong together and the first has the photo`() = runBlocking {
        val ids = repo.addAll(listOf(draft(5_00, food), draft(7_00, home)), oneReceipt = true, photoPath = "p.jpg")!!
        val t = repo.snapshot().txns.sortedBy { it.id }
        assertEquals(ids, t.map { it.id })
        assertEquals(1, t.map { it.splitGroup }.distinct().size)
        assertTrue(t.first().splitGroup.isNotEmpty())
        assertEquals(listOf("p.jpg", ""), t.map { it.photoPath })
        assertTrue("undo", repo.deleteTxns(ids))
        assertEquals(0, repo.snapshot().txns.size)
        assertEquals("already gone", false, repo.deleteTxns(ids))
    }

    @Test fun `entries from text stay separate`() = runBlocking {
        repo.addAll(listOf(draft(5_00, food), draft(7_00, home), EntryDraft(TxnType.INCOME, Money(9_00), text = "Gift", date = "")), oneReceipt = false)
        assertEquals(listOf("", "", ""), repo.snapshot().txns.map { it.splitGroup })
    }

    @Test fun `all or nothing`() = runBlocking {
        assertNull("unknown category", repo.addAll(listOf(draft(5_00, food), draft(7_00, 999)), oneReceipt = true))
        assertNull("no category", repo.addAll(listOf(draft(5_00, food), draft(7_00, null)), oneReceipt = false))
        assertNull("no amount", repo.addAll(listOf(draft(5_00, food), draft(0, food)), oneReceipt = false))
        assertEquals(0, repo.snapshot().txns.size)
    }

    @Test fun `rows of one category are checked together`() = runBlocking {
        val data = repo.snapshot()
        fun row(k: Int, amount: Long, cat: Long?) = ReviewRow(k, draft(amount, cat), Money(amount).toInputString(), null)
        val rows = listOf(row(0, 6_00, food), row(1, 5_00, food), row(2, 50_00, home), row(3, 1_00, null))
        val over = rowsOverBudget(rows, data, { Money(10_00) }) { _, m -> m }
        assertEquals(setOf(0, 1), over)
        assertEquals("over_error", rowProblem(rows[0], over))
        assertNull("overdraft allowed", rowProblem(rows[2], over))
        assertEquals("smart_need_category", rowProblem(rows[3], over))
        assertEquals("smart_need_amount", rowProblem(rows[0].copy(amount = "x"), over))
    }

    @Test fun `a receipt is sent small and without its file being kept`() = runBlocking {
        val store = PhotoStore(ctx)
        val shot = File(ctx.cacheDir, "big.png").apply {
            outputStream().use { Bitmap.createBitmap(3000, 1500, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val name = store.importFrom(shot)!!
        val bytes = Base64.decode(store.jpegBase64(name)!!, Base64.NO_WRAP)
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(1600 to 800, b.width to b.height)
        assertEquals("JPEG", 0xFF.toByte(), bytes[0])
        assertEquals("held while it is checked", 0, store.cleanup { emptySet() })
        store.release(name)
        assertEquals(1, store.cleanup { emptySet() })
        assertNull(store.jpegBase64(name))
    }
}
