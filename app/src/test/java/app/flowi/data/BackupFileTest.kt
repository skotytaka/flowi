package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.backup.BackupFormat
import app.flowi.data.crypto.BackupCrypto
import app.flowi.data.crypto.BackupDecryptionException
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.PasswordRequiredException
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.model.TxnType
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Backup files end to end: v2 JSON, encrypted files, auto-detection, failures change nothing. */
@RunWith(RobolectricTestRunner::class)
class BackupFileTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var backup: BackupRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)
    private val pw = "pässwörd".toCharArray()

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("legacy/$name")!!.readText()

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        val settings = SettingsRepository(db, fakeSecretBox())
        budget = BudgetRepository(db, clock)
        backup = BackupRepository(db, settings, "1.0.0-test", clock)
        backup.importLegacyJson(fixture("v097_full.json"))
        Unit
    }

    @After fun tearDown() = db.close()

    @Test fun `v2 json has the documented envelope`() = runBlocking {
        val o = JSONObject(backup.exportJson())
        assertEquals("flowi-backup", o.getString("format"))
        assertEquals(BackupFormat.VERSION, o.getInt("version"))
        assertEquals("1.0.0-test", o.getString("app_version"))
        assertEquals("2026-12-20T12:00:00Z", o.getString("created_utc"))
        val data = o.getJSONObject("data")
        val cats = data.getJSONArray("categories")
        assertTrue((0 until cats.length()).any { cats.getJSONObject(it).getBoolean("unallocated") })
        assertTrue((0 until cats.length()).any { cats.getJSONObject(it).getLong("archived_at") != 0L })
        assertEquals(250010L, (0 until data.getJSONArray("txns").length())
            .map { data.getJSONArray("txns").getJSONObject(it) }
            .filter { it.getString("type") == TxnType.INCOME.key }.sumOf { it.getLong("amount_minor") })
        assertFalse(data.getJSONObject("settings").has("ai_api_key"))
    }

    @Test fun `plain export is detected and imports back identically`() = runBlocking {
        val before = budget.snapshot()
        val bytes = backup.exportFile(null)
        assertFalse(BackupCrypto.isEncrypted(bytes))
        budget.deleteEverything()
        backup.importJson(backup.decodeFile(bytes, null))
        assertEquals(before, budget.snapshot())
    }

    @Test fun `encrypted export round trip`() = runBlocking {
        val before = budget.snapshot()
        val bytes = backup.exportFile(pw.copyOf(), iterations = 1_000)
        assertTrue(BackupCrypto.isEncrypted(bytes))
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("Food"))
        budget.deleteEverything()
        backup.importJson(backup.decodeFile(bytes, pw.copyOf()))
        assertEquals(before, budget.snapshot())
    }

    @Test fun `encrypted file without a password asks for one`() = runBlocking {
        val bytes = backup.exportFile(pw.copyOf(), iterations = 1_000)
        try { backup.decodeFile(bytes, null); fail() } catch (_: PasswordRequiredException) { }
        try { backup.decodeFile(bytes, CharArray(0)); fail() } catch (_: PasswordRequiredException) { }
    }

    @Test fun `wrong password, tampering or truncation change nothing`() = runBlocking {
        val bytes = backup.exportFile(pw.copyOf(), iterations = 1_000)
        budget.deleteEverything()
        budget.addIncome("Kept", app.flowi.domain.model.Money(4200), "2026-12-01")
        val before = budget.snapshot()
        val tampered = bytes.copyOf().also { it[it.size - 5] = (it[it.size - 5].toInt() xor 1).toByte() }
        val attempts = listOf(
            { backup.decodeFile(bytes, "nope".toCharArray()) },
            { backup.decodeFile(tampered, pw.copyOf()) },
            { backup.decodeFile(bytes.copyOf(bytes.size / 2), pw.copyOf()) },
        )
        for (a in attempts) {
            try { a(); fail("must be rejected") } catch (_: BackupDecryptionException) { }
            assertEquals(before, budget.snapshot())
        }
    }

    @Test fun `a broken v2 file is refused before anything is written`() = runBlocking {
        val o = JSONObject(backup.exportJson())
        // an expense pointing at a category that does not exist
        o.getJSONObject("data").getJSONArray("txns").getJSONObject(0).put("type", TxnType.EXPENSE.key).put("category_id", 999)
        val before = budget.snapshot()
        try { backup.importJson(o.toString()); fail() } catch (_: IllegalArgumentException) { }
        try { backup.check(o.toString()); fail() } catch (_: IllegalArgumentException) { }
        assertEquals(before, budget.snapshot())
    }

    @Test fun `a newer format version is refused`() = runBlocking {
        val o = JSONObject(backup.exportJson()).put("version", BackupFormat.VERSION + 1)
        try { backup.importJson(o.toString()); fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun `0_9_x files are still detected`() = runBlocking {
        backup.check(fixture("v091_old.json"))
        val r = backup.importJson(fixture("v091_old.json"))
        assertEquals(1, r.incomes)
    }
}
