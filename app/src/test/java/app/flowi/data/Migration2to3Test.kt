package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.Migrations
import app.flowi.data.repository.BudgetRepository
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.model.Money
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Schema v2 (1.0.0-alpha04, on the owner's phone) → v3 (recurring, tags,
 * subcategories, favourites, saved filters, note/photo/place). Only adds:
 * every v2 row must come through unchanged.
 */
@RunWith(RobolectricTestRunner::class)
class Migration2to3Test {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val file = ctx.cacheDir.resolve("migration23-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        file = file,
        driver = AndroidSQLiteDriver(),
        databaseClass = FlowiDatabase::class
    )

    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)

    private fun createV2() {
        helper.createDatabase(2).use { db ->
            db.execSQL("INSERT INTO category VALUES (1, '__unallocated__', 'unallocated', NULL, NULL, 0, 'spending', 2147483647, 1, 0)")
            db.execSQL("INSERT INTO category VALUES (2, 'Food', 'percentage', 3000, NULL, 1, 'spending', 0, 0, 0)")
            db.execSQL("INSERT INTO category VALUES (3, 'Rent', 'monthly', NULL, 1500000, 0, 'spending', 1, 0, 0)")
            db.execSQL("INSERT INTO category VALUES (4, 'Food', 'percentage', 1000, NULL, 0, 'spending', 3, 0, 1700000000000)")
            db.execSQL("INSERT INTO account_group VALUES (1, 'Everyday', 0, 1)")
            db.execSQL("INSERT INTO account VALUES (1, 'Основний', '', 0, 'UAH', 0, 1, NULL, 0, 0)")
            db.execSQL("INSERT INTO account VALUES (2, 'Wise', 'mi:card', 3, 'EUR', 25000, 1, 1, 1, 0)")
            db.execSQL("INSERT INTO account VALUES (3, 'Old cash', '💵', 1, 'USD', 1000, 0, NULL, 2, 1766000000000)")
            fun txn(id: Long, type: String, cat: String, src: String, amount: Long, desc: String, date: String, split: String, seq: Long, acc: Long) =
                db.execSQL("INSERT INTO txn VALUES ($id, '$type', $cat, '${src.replace("'", "''")}', $amount, '${desc.replace("'", "''")}', '$date', '$split', $seq, $acc)")
            txn(1, "INCOME", "NULL", "Salary", 4_000_000, "", "2026-12-01", "", 1, 1)
            txn(2, "INCOME", "NULL", "Client's fee", 500_00, "", "2026-12-02", "", 2, 2)
            txn(3, "EXPENSE", "2", "", 120_50, "Lunch", "2026-12-02", "", 3, 1)
            txn(4, "EXPENSE", "2", "", 30_00, "Dinner", "2026-12-03", "s1", 4, 2)
            txn(5, "EXPENSE", "3", "", 70_00, "Dinner", "2026-12-03", "s1", 5, 2)
            txn(6, "EXPENSE", "4", "", 9_99, "Old", "25.13.2024", "", 6, 3)      // unreadable old date, kept verbatim
            txn(8, "EXPENSE", "1", "", 5_00, "Coffee's", "2026-12-04", "", 7, 1)
            db.execSQL("INSERT INTO transfer VALUES (1, 1, 2, 4850000, 100000, '0.0206185567', '2026-12-05', 'top up', 1)")
            db.execSQL("INSERT INTO fx_rate VALUES ('EUR', 'UAH', '48.476', '2026-12-18', 1766000000000, 0)")
            db.execSQL("INSERT INTO fx_rate VALUES ('EUR', 'UAH', '50', '2026-12-19', 1766100000000, 1)")
            listOf("currency" to "UAH", "language" to "uk", "theme" to "sakura", "month_reset_day" to "5",
                "last_account" to "2", "rates_history" to "{\"EUR\":{}}", "hide_amounts" to "1").forEach { (k, v) ->
                db.execSQL("INSERT INTO setting VALUES ('$k', '${v.replace("'", "''")}')")
            }
        }
    }

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { st ->
        val out = mutableListOf<List<String?>>()
        while (st.step()) out += (0 until st.getColumnCount()).map { if (st.isNull(it)) null else st.getText(it) }
        out
    }

    private val tables = listOf("category", "account_group", "account", "transfer", "fx_rate", "setting")
    private val txnCols = "id, type, category_id, source, amount_minor, description, date, split_group, seq, account_id"
    private val catCols = "id, name, mode, value_bps, value_minor, overdraft, kind, sort_order, is_unallocated, archived_at"

    @Test fun `every v2 row comes through unchanged and the new parts start empty`() {
        createV2()
        val before = mutableMapOf<String, List<List<String?>>>()
        AndroidSQLiteDriver().open(file.absolutePath).use { db ->
            tables.forEach { t -> before[t] = db.rows("SELECT * FROM $t ORDER BY 1, 2") }
            before["txn"] = db.rows("SELECT $txnCols FROM txn ORDER BY id")
        }
        helper.runMigrationsAndValidate(3, listOf(Migrations.MIGRATION_2_3)).use { db ->
            (tables - "category").forEach { t -> assertEquals(t, before[t], db.rows("SELECT * FROM $t ORDER BY 1, 2")) }
            assertEquals(before["category"], db.rows("SELECT $catCols FROM category ORDER BY 1, 2"))
            assertEquals(before["txn"], db.rows("SELECT $txnCols FROM txn ORDER BY id"))
            assertEquals(listOf(listOf("4")), db.rows("SELECT COUNT(*) FROM category WHERE parent_id IS NULL"))
            assertEquals(listOf(listOf("7")), db.rows("SELECT COUNT(*) FROM txn WHERE note = '' AND photo_path = '' AND place = ''"))
            listOf("tag", "txn_tag", "recurring_rule", "rule_tag", "recurring_occurrence", "quick_template", "template_tag", "saved_filter").forEach { t ->
                assertEquals(t, listOf(listOf("0")), db.rows("SELECT COUNT(*) FROM $t"))
            }
            assertEquals(emptyList<List<String?>>(), db.rows("PRAGMA foreign_key_check"))
            // new rows work, and the unique occurrence key holds
            db.execSQL("INSERT INTO recurring_rule (type, amount_minor, account_id, category_id, source, description, note, frequency, interval, weekday, month_day, start_date, end_date, max_count, mode, generated_until, paused, created_at) VALUES ('EXPENSE', 100, 1, 3, '', 'Rent', '', 'monthly', 1, 0, 31, '2026-12-01', NULL, NULL, 'auto', NULL, 0, 0)")
            db.execSQL("INSERT INTO recurring_occurrence (rule_id, occurrence_date, status, txn_id, created_at) VALUES (1, '2026-12-31', 'pending', NULL, 0)")
            db.execSQL("INSERT OR IGNORE INTO recurring_occurrence (rule_id, occurrence_date, status, txn_id, created_at) VALUES (1, '2026-12-31', 'added', 3, 0)")
            assertEquals(listOf(listOf("pending")), db.rows("SELECT status FROM recurring_occurrence"))
        }
    }

    @Test fun `the app opens the migrated database with the same totals and balances`() = runBlocking {
        createV2()
        val db = Room.databaseBuilder(ctx, FlowiDatabase::class.java, file.absolutePath)
            .addMigrations(*Migrations.ALL).allowMainThreadQueries().build()
        try {
            val data = BudgetRepository(db, clock).snapshot()
            assertEquals(7, data.txns.size)
            assertEquals(3, data.accounts.size)
            val all = BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.ALL, 5, clock))
            assertEquals(Money(4_000_000 + 500_00), all.income)
            assertEquals(Money(4_000_000 - 120_50 - 5_00 - 4_850_000), data.balance(data.account(1)!!))
            assertEquals(Money(250_00 + 500_00 - 30_00 - 70_00 + 1000_00), data.balance(data.account(2)!!))
            assertEquals("25.13.2024", data.txns.first { it.id == 6L }.date)
            assertNull(data.categories.firstOrNull { it.parentId != null })
        } finally {
            db.close()
        }
    }
}
