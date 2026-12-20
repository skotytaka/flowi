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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Schema v1 (1.0.0-alpha01..03) → v2 (accounts). A v1 database with the kind
 * of data a real phone has is migrated; every row, id and total must survive.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val file = ctx.cacheDir.resolve("migration-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        file = file,
        driver = AndroidSQLiteDriver(),
        databaseClass = FlowiDatabase::class
    )

    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)

    /** v1 rows: Unallocated, active and archived categories, incomes, split expenses, settings, an encrypted key. */
    private fun createV1(currency: String = "Hryvnia", language: String = "uk") {
        helper.createDatabase(1).use { db ->
            fun cat(id: Long, name: String, mode: String, bps: String, minor: String, kind: String, sort: Int, unalloc: Int, archived: Long) =
                db.execSQL("INSERT INTO category VALUES ($id, '$name', '$mode', $bps, $minor, ${if (id == 3L) 1 else 0}, '$kind', $sort, $unalloc, $archived)")
            cat(1, "__unallocated__", "unallocated", "NULL", "NULL", "spending", Int.MAX_VALUE, 1, 0)
            cat(2, "Food", "percentage", "3000", "NULL", "spending", 0, 0, 0)
            cat(3, "Rent", "monthly", "NULL", "1500000", "spending", 1, 0, 0)
            cat(4, "Fund", "percentage", "2050", "NULL", "saving", 2, 0, 0)
            cat(5, "Food", "percentage", "1000", "NULL", "spending", 3, 0, 1_700_000_000_000)   // archived, same name
            cat(6, "Car", "annual", "NULL", "1200000", "spending", 4, 0, 0)
            fun txn(id: Long, type: String, cat: String, src: String, amount: Long, desc: String, date: String, split: String, seq: Long) =
                db.execSQL("INSERT INTO txn VALUES ($id, '$type', $cat, '${src.replace("'", "''")}', $amount, '$desc', '$date', '$split', $seq)")
            txn(1, "INCOME", "NULL", "Salary", 4_000_000, "", "2026-11-01", "", 1)
            txn(2, "INCOME", "NULL", "Bonus's", 123_45, "", "2026-12-01", "", 2)
            txn(3, "EXPENSE", "2", "", 120_50, "Lunch", "2026-12-02", "", 1)
            txn(4, "EXPENSE", "2", "", 30_00, "Dinner", "2026-12-03", "s1700", 2)       // split part
            txn(5, "EXPENSE", "6", "", 70_00, "Dinner", "2026-12-03", "s1700", 3)       // split part
            txn(6, "EXPENSE", "5", "", 999_99, "Old food", "2025-01-10", "", 4)          // archived category
            txn(7, "EXPENSE", "1", "", 5_00, "Coffee", "2026-12-04", "", 5)              // Unallocated
            txn(9, "EXPENSE", "3", "", 1_500_000, "December", "2026-12-05", "", 6)       // gap in ids
            fun set(k: String, v: String) = db.execSQL("INSERT INTO setting VALUES ('$k', '$v')")
            set("currency", currency); set("language", language); set("theme", "dark"); set("month_reset_day", "5")
            set("ai_provider", "claude"); set("ai_api_key_enc", "v1:abc+/=="); set("legacy_migration_done", "1")
            set("hide_amounts", "1")
        }
    }

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { st ->
        val out = mutableListOf<List<String?>>()
        while (st.step()) out += (0 until st.getColumnCount()).map { if (st.isNull(it)) null else st.getText(it) }
        out
    }

    private val txnCols = "id, type, category_id, source, amount_minor, description, date, split_group, seq"

    @Test fun `migration keeps categories, entries and settings exactly`() {
        createV1()
        // what v1 had, read back through a plain connection
        val v1Cats: List<List<String?>>
        val v1Txns: List<List<String?>>
        val v1Settings: List<List<String?>>
        AndroidSQLiteDriver().open(file.absolutePath).use { db ->
            v1Cats = db.rows("SELECT * FROM category ORDER BY id")
            v1Txns = db.rows("SELECT $txnCols FROM txn ORDER BY id")
            v1Settings = db.rows("SELECT key, value FROM setting WHERE key <> 'currency' ORDER BY key")
        }
        helper.runMigrationsAndValidate(2, listOf(Migrations.MIGRATION_1_2)).use { db ->
            assertEquals(v1Cats, db.rows("SELECT * FROM category ORDER BY id"))
            assertEquals(v1Txns, db.rows("SELECT $txnCols FROM txn ORDER BY id"))
            assertEquals(v1Settings, db.rows("SELECT key, value FROM setting WHERE key <> 'currency' ORDER BY key"))
            assertEquals(listOf(listOf("UAH")), db.rows("SELECT value FROM setting WHERE key = 'currency'"))
            assertEquals(
                listOf(listOf("1", "Основний", "UAH", "0", "1", null, "0")),
                db.rows("SELECT id, name, currency, starting_balance_minor, include_in_total, group_id, archived_at FROM account"),
            )
            assertEquals(listOf(listOf("1", "8")), db.rows("SELECT account_id, COUNT(*) FROM txn GROUP BY account_id"))
            assertEquals(listOf(listOf("0")), db.rows("SELECT COUNT(*) FROM transfer"))
            assertEquals(listOf(listOf("0")), db.rows("SELECT COUNT(*) FROM fx_rate"))
            assertEquals(emptyList<List<String?>>(), db.rows("PRAGMA foreign_key_check"))
            // the next new entry continues after the highest id
            db.execSQL("INSERT INTO txn (type, category_id, source, amount_minor, description, date, split_group, seq, account_id) VALUES ('INCOME', NULL, 'x', 1, '', '2026-12-20', '', 9, 1)")
            assertEquals(listOf(listOf("10")), db.rows("SELECT MAX(id) FROM txn"))
        }
    }

    @Test fun `every currency name becomes its ISO code`() {
        val names = mapOf("Dollar" to "USD", "Euro" to "EUR", "Hryvnia" to "UAH", "Pound" to "GBP",
            "Zloty" to "PLN", "Koruna" to "CZK", "Rupiah" to "IDR")
        names.forEach { (name, code) ->
            file.delete()
            createV1(currency = name, language = "de")
            helper.runMigrationsAndValidate(2, listOf(Migrations.MIGRATION_1_2)).use { db ->
                assertEquals(name, listOf(listOf(code)), db.rows("SELECT value FROM setting WHERE key = 'currency'"))
                assertEquals(name, listOf(listOf("Hauptkonto", code)), db.rows("SELECT name, currency FROM account"))
            }
        }
    }

    @Test fun `no currency or language setting gives a USD account named Main`() {
        helper.createDatabase(1).use { db ->
            db.execSQL("INSERT INTO category VALUES (1, '__unallocated__', 'unallocated', NULL, NULL, 0, 'spending', 2147483647, 1, 0)")
        }
        helper.runMigrationsAndValidate(2, listOf(Migrations.MIGRATION_1_2)).use { db ->
            assertEquals(listOf(listOf("Main", "USD")), db.rows("SELECT name, currency FROM account"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT value FROM setting WHERE key = 'currency'"))
        }
    }

    @Test fun `the app opens the migrated database and the totals are unchanged`() = runBlocking {
        createV1()
        val db = Room.databaseBuilder(ctx, FlowiDatabase::class.java, file.absolutePath)
            .addMigrations(*Migrations.ALL).allowMainThreadQueries().build()
        try {
            val data = BudgetRepository(db, clock).snapshot()
            assertEquals(6, data.categories.size)
            assertEquals(8, data.txns.size)
            val all = BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.ALL, 5, clock))
            assertEquals(Money(4_000_000 + 123_45), all.income)
            assertEquals(Money(120_50 + 30_00 + 70_00 + 999_99 + 5_00 + 1_500_000), all.expenses)
            val main = data.accounts.single()
            // balance = income - expenses, the same as the old home total minus spending
            assertEquals(all.income - all.expenses, data.balance(main))
            assertEquals(2, data.txns.count { it.splitGroup == "s1700" })
            assertTrue(data.category(5)!!.archivedAt != 0L)
        } finally {
            db.close()
        }
    }
}
