package app.flowi.data

import androidx.room.testing.MigrationTestHelper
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

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        FlowiDatabase::class.java
    )

    @Test fun `schema v1 is exported and creates the expected tables`() {
        helper.createDatabase("schema-test", 1).use { db ->
            val tables = mutableListOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { c ->
                while (c.moveToNext()) tables += c.getString(0)
            }
            assertTrue(tables.containsAll(listOf("category", "txn", "setting")))
        }
    }
}
