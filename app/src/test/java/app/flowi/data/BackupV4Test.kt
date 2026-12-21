package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.backup.BackupFormat
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.QuickTemplateEntity
import app.flowi.data.db.RecurringOccurrenceEntity
import app.flowi.data.db.RecurringRuleEntity
import app.flowi.data.db.RuleTagEntity
import app.flowi.data.db.SavedFilterEntity
import app.flowi.data.db.TagEntity
import app.flowi.data.db.TemplateTagEntity
import app.flowi.data.db.TxnTagEntity
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Backup format 4: tags, recurring rules, subcategories, favourites, saved filters, note/place/photo. */
@RunWith(RobolectricTestRunner::class)
class BackupV4Test {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var backup: BackupRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)

    private fun fixture(name: String): String = javaClass.classLoader!!.getResource("legacy/$name")!!.readText()

    @Before fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        budget = BudgetRepository(db, clock)
        backup = BackupRepository(db, SettingsRepository(db, fakeSecretBox()), "1.0.0-test", clock)
    }

    @After fun tearDown() = db.close()

    private suspend fun richData() {
        backup.importLegacyJson(fixture("v097_full.json"))
        val parent = db.categoryDao().all().first { !it.isUnallocated && it.archivedAt == 0L }
        val child = db.categoryDao().insert(CategoryEntity(name = "Groceries", mode = "percentage", parentId = parent.id, sortOrder = 99))
        val txn = db.txnDao().all().first { it.type == "EXPENSE" }
        db.txnDao().update(txn.copy(categoryId = child, note = "weekly shop", place = "Kyiv, Khreshchatyk", photoPath = "p_1.jpg"))
        val trip = db.tagDao().insert(TagEntity(name = "trip"))
        val work = db.tagDao().insert(TagEntity(name = "Work"))
        db.tagDao().insertTxnTags(listOf(TxnTagEntity(txn.id, trip), TxnTagEntity(txn.id, work)))
        val rule = db.recurringDao().insertRule(RecurringRuleEntity(type = "EXPENSE", amountMinor = 15_000_00, accountId = 1,
            categoryId = parent.id, description = "Rent", frequency = "monthly", monthDay = 31, startDate = "2026-10-31",
            maxCount = 12, mode = "ask", generatedUntil = "2026-12-20", createdAt = 5))
        db.tagDao().insertRuleTags(listOf(RuleTagEntity(rule, work)))
        db.recurringDao().insertOccurrence(RecurringOccurrenceEntity(ruleId = rule, occurrenceDate = "2026-11-30", status = "added", txnId = txn.id))
        db.recurringDao().insertOccurrence(RecurringOccurrenceEntity(ruleId = rule, occurrenceDate = "2026-12-31", status = "pending"))
        val tpl = db.templateDao().insert(QuickTemplateEntity(amountMinor = 3_50, categoryId = child, accountId = 1, description = "Coffee", sortOrder = 0))
        db.templateDao().insert(QuickTemplateEntity(type = "INCOME", source = "Tips", sortOrder = 1))
        db.tagDao().insertTemplateTags(listOf(TemplateTagEntity(tpl, trip)))
        db.savedFilterDao().insert(SavedFilterEntity(name = "Trips", spec = "{\"tags\":[$trip]}", sortOrder = 0))
    }

    @Test fun `v4 round trip keeps everything`() = runBlocking {
        richData()
        val food = db.categoryDao().all().first { !it.isUnallocated }
        db.categoryDao().update(food.copy(icon = "star"))
        val before = backup.snapshot()
        val json = backup.exportJson()
        assertEquals(BackupFormat.VERSION, JSONObject(json).getInt("version"))
        budget.deleteEverything()
        assertEquals(0, db.tagDao().all().size)
        backup.importJson(json)
        val after = backup.snapshot()
        assertEquals(before.copy(settings = emptyMap()), after.copy(settings = emptyMap()))
        assertEquals("star", after.categories.first { it.id == food.id }.icon)
        assertEquals(1, after.categories.count { it.parentId != null })
        assertEquals("Kyiv, Khreshchatyk", after.txns.first { it.note == "weekly shop" }.place)
    }

    @Test fun `a v3 file imports with empty v4 parts`() = runBlocking {
        backup.importLegacyJson(fixture("v097_full.json"))
        val o = JSONObject(backup.exportJson())
        val data = o.getJSONObject("data")
        listOf("tags", "recurring_rules", "recurring_occurrences", "quick_templates", "saved_filters").forEach { data.remove(it) }
        o.put("version", 3)
        val before = backup.snapshot()
        richData()
        backup.importJson(o.toString())
        val after = backup.snapshot()
        assertEquals(before.copy(settings = emptyMap()), after.copy(settings = emptyMap()))
        assertTrue(after.tags.isEmpty() && after.rules.isEmpty() && after.templates.isEmpty())
    }

    @Test fun `broken references are refused and nothing changes`() = runBlocking {
        richData()
        val before = backup.snapshot()
        val o = JSONObject(backup.exportJson())
        o.getJSONObject("data").getJSONArray("categories").getJSONObject(1).put("parent_id", 999_999)
        try { backup.importJson(o.toString()); fail() } catch (e: IllegalArgumentException) { /* expected */ }
        assertEquals(before, backup.snapshot())
    }
}
