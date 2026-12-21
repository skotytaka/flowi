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
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.iconKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Schema v4 (1.0.0-alpha09) -> v5 (category icons). Only adds: every row must come through unchanged. */
@RunWith(RobolectricTestRunner::class)
class Migration4to5Test {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val file = ctx.cacheDir.resolve("migration45-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(), file = file, driver = AndroidSQLiteDriver(), databaseClass = FlowiDatabase::class
    )

    private val catCols = "id, name, mode, value_bps, value_minor, overdraft, kind, sort_order, is_unallocated, archived_at, parent_id, " +
        "rollover, rollover_target, rollover_from, rollover_negative, goal_target_minor, goal_deadline, goal_before_minor"

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { st ->
        val out = mutableListOf<List<String?>>()
        while (st.step()) out += (0 until st.getColumnCount()).map { if (st.isNull(it)) null else st.getText(it) }
        out
    }

    private fun createV4() {
        helper.createDatabase(4).use { db ->
            fun category(id: Int, values: String) = db.execSQL("INSERT INTO category ($catCols) VALUES ($id, $values)")
            category(1, "'__unallocated__', 'unallocated', NULL, NULL, 0, 'spending', 2147483647, 1, 0, NULL, 'reset', NULL, NULL, 0, NULL, NULL, 0")
            category(2, "'Food', 'percentage', 3000, NULL, 1, 'spending', 0, 0, 0, NULL, 'carry', NULL, '2026-11-01', 1, NULL, NULL, 0")
            category(3, "'Coffee', 'percentage', NULL, NULL, 0, 'spending', 1, 0, 0, 2, 'reset', NULL, NULL, 0, NULL, NULL, 0")
            category(4, "'Holiday', 'monthly', NULL, 5000, 0, 'saving', 2, 0, 0, NULL, 'reset', NULL, NULL, 0, 150000, '2030-06-01', 32000")
            db.execSQL("INSERT INTO account VALUES (1, 'Main', '💳', 0, 'EUR', 25000, 1, NULL, 0, 0)")
            db.execSQL("INSERT INTO txn (id, type, category_id, source, amount_minor, description, date, split_group, seq, account_id, note, photo_path, place) VALUES (1, 'EXPENSE', 3, '', 350, 'Espresso', '2026-12-02', '', 1, 1, '', '', '')")
            db.execSQL("INSERT INTO setting VALUES ('currency', 'EUR')")
        }
    }

    @Test fun `every v4 row comes through unchanged and no icon is chosen`() {
        createV4()
        val tables = listOf("account", "txn", "setting", "rollover_entry", "debt", "debt_payment")
        val before = mutableMapOf<String, List<List<String?>>>()
        AndroidSQLiteDriver().open(file.absolutePath).use { db ->
            tables.forEach { t -> before[t] = db.rows("SELECT * FROM $t") }
            before["category"] = db.rows("SELECT $catCols FROM category ORDER BY id")
        }
        helper.runMigrationsAndValidate(5, listOf(Migrations.MIGRATION_4_5)).use { db ->
            tables.forEach { t -> assertEquals(t, before[t], db.rows("SELECT * FROM $t")) }
            assertEquals(before["category"], db.rows("SELECT $catCols FROM category ORDER BY id"))
            assertEquals(listOf(listOf("4")), db.rows("SELECT COUNT(*) FROM category WHERE icon = ''"))
            assertEquals(emptyList<List<String?>>(), db.rows("PRAGMA foreign_key_check"))
        }
    }

    @Test fun `an icon is chosen, kept by other changes and set back to automatic`() = runBlocking {
        createV4()
        val db = Room.databaseBuilder(ctx, FlowiDatabase::class.java, file.absolutePath).addMigrations(*Migrations.ALL).allowMainThreadQueries().build()
        try {
            val repo = BudgetRepository(db)
            suspend fun food() = repo.snapshot().category(2)!!
            suspend fun save(name: String, icon: String?) =
                repo.saveCategory(2, name, CategoryMode.PERCENTAGE, 3000, Money.ZERO, true, CategoryKind.SPENDING, icon = icon)
            assertEquals("food", food().iconKey)
            save("Food", "star")
            assertEquals("star", food().iconKey)
            save("Meals", null)
            assertEquals("star", food().iconKey)
            save("Food", "")
            assertEquals("food", food().iconKey)
            // a subcategory is written in another way
            repo.saveCategory(3, "Coffee", CategoryMode.PERCENTAGE, 0, Money.ZERO, false, CategoryKind.SPENDING, parentId = 2, icon = "heart")
            repo.saveCategory(3, "Coffee bar", CategoryMode.PERCENTAGE, 0, Money.ZERO, false, CategoryKind.SPENDING, parentId = 2)
            assertEquals("heart", repo.snapshot().category(3)!!.icon)
        } finally {
            db.close()
        }
    }
}
