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
 * Schema v3 (1.0.0-alpha05) -> v4 (carrying over, goals, debts). Only adds:
 * every v3 row must come through unchanged and nothing is carried by itself.
 */
@RunWith(RobolectricTestRunner::class)
class Migration3to4Test {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val file = ctx.cacheDir.resolve("migration34-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        file = file,
        driver = AndroidSQLiteDriver(),
        databaseClass = FlowiDatabase::class
    )

    private val clock = Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"), ZoneOffset.UTC)

    private fun createV3() {
        helper.createDatabase(3).use { db ->
            db.execSQL("INSERT INTO category VALUES (1, '__unallocated__', 'unallocated', NULL, NULL, 0, 'spending', 2147483647, 1, 0, NULL)")
            db.execSQL("INSERT INTO category VALUES (2, 'Food', 'percentage', 3000, NULL, 1, 'spending', 0, 0, 0, NULL)")
            db.execSQL("INSERT INTO category VALUES (3, 'Groceries', 'percentage', NULL, NULL, 0, 'spending', 1, 0, 0, 2)")
            db.execSQL("INSERT INTO category VALUES (4, 'Holiday', 'monthly', NULL, 5000, 0, 'saving', 2, 0, 1766000000000, NULL)")
            db.execSQL("INSERT INTO account VALUES (1, 'Main', '', 0, 'EUR', 25000, 1, NULL, 0, 0)")
            db.execSQL("INSERT INTO txn (id, type, category_id, source, amount_minor, description, date, split_group, seq, account_id, note, photo_path, place) VALUES (1, 'EXPENSE', 3, '', 1250, 'Bread', '2026-12-02', '', 1, 1, 'n', 'p_1.jpg', 'Kyiv')")
            db.execSQL("INSERT INTO tag VALUES (1, 'trip')")
            db.execSQL("INSERT INTO txn_tag VALUES (1, 1)")
            db.execSQL("INSERT INTO setting VALUES ('currency', 'EUR')")
        }
    }

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { st ->
        val out = mutableListOf<List<String?>>()
        while (st.step()) out += (0 until st.getColumnCount()).map { if (st.isNull(it)) null else st.getText(it) }
        out
    }

    private val catCols = "id, name, mode, value_bps, value_minor, overdraft, kind, sort_order, is_unallocated, archived_at, parent_id"

    @Test fun `every v3 row comes through unchanged and planning starts off`() {
        createV3()
        val tables = listOf("account", "txn", "tag", "txn_tag", "setting")
        val before = mutableMapOf<String, List<List<String?>>>()
        AndroidSQLiteDriver().open(file.absolutePath).use { db ->
            tables.forEach { t -> before[t] = db.rows("SELECT * FROM $t") }
            before["category"] = db.rows("SELECT $catCols FROM category ORDER BY id")
        }
        helper.runMigrationsAndValidate(4, listOf(Migrations.MIGRATION_3_4)).use { db ->
            tables.forEach { t -> assertEquals(t, before[t], db.rows("SELECT * FROM $t")) }
            assertEquals(before["category"], db.rows("SELECT $catCols FROM category ORDER BY id"))
            assertEquals(listOf(listOf("4")), db.rows("SELECT COUNT(*) FROM category WHERE rollover = 'reset' AND rollover_target IS NULL AND rollover_from IS NULL AND rollover_negative = 0 AND goal_target_minor IS NULL AND goal_deadline IS NULL AND goal_before_minor = 0"))
            listOf("rollover_entry", "debt", "debt_payment").forEach { t -> assertEquals(t, listOf(listOf("0")), db.rows("SELECT COUNT(*) FROM $t")) }
            assertEquals(emptyList<List<String?>>(), db.rows("PRAGMA foreign_key_check"))
        }
    }

    @Test fun `the app opens the migrated database with the same balance`() = runBlocking {
        createV3()
        val db = Room.databaseBuilder(ctx, FlowiDatabase::class.java, file.absolutePath)
            .addMigrations(*Migrations.ALL).allowMainThreadQueries().build()
        try {
            val data = BudgetRepository(db, clock).snapshot()
            assertEquals(Money(250_00 - 12_50), data.balance(data.account(1)!!))
            assertEquals(Money(12_50), BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.MONTH, 1, clock)).line(2)!!.spent)
            assertNull(data.categories.firstOrNull { it.plan != app.flowi.domain.plan.CategoryPlan() })
        } finally {
            db.close()
        }
    }
}
