package app.flowi.data

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.flowi.data.db.FlowiDatabase
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every schema version must be exported to app/schemas/. Later phases add
 * migration tests here: create version N from its exported schema, insert
 * rows, run the migration to N+1, and check every row survived.
 */
@RunWith(RobolectricTestRunner::class)
class SchemaTest {

    // The file + driver constructor is used because the name-based one fails on
    // Windows hosts (it compares the database name with a path split on '/').
    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        file = ApplicationProvider.getApplicationContext<Context>().cacheDir.resolve("schema-test.db"),
        driver = AndroidSQLiteDriver(),
        databaseClass = FlowiDatabase::class
    )

    @Test fun `schema v1 is exported and creates the expected tables`() {
        helper.createDatabase(1).use { db ->
            val tables = mutableListOf<String>()
            db.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").use { stmt ->
                while (stmt.step()) tables += stmt.getText(0)
            }
            assertTrue(tables.containsAll(listOf("category", "txn", "setting")))
        }
    }
}
