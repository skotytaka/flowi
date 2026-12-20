package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.backup.BackupFormat
import app.flowi.data.backup.DataSnapshot
import app.flowi.data.db.AccountEntity
import app.flowi.data.db.AccountGroupEntity
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.FxRateEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.TransferEntity
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.model.Money
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Backup format 3 (accounts, groups, transfers, manual rates) and the older files that still import. */
@RunWith(RobolectricTestRunner::class)
class BackupV3Test {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private lateinit var backup: BackupRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("legacy/$name")!!.readText()

    @Before fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        budget = BudgetRepository(db, clock)
        backup = BackupRepository(db, SettingsRepository(db, fakeSecretBox()), "1.0.0-test", clock)
    }

    @After fun tearDown() = db.close()

    /** 0.9.7 data (Euro, Ukrainian) plus a second account in a group, transfers and a manual rate. */
    private suspend fun richData() {
        backup.importLegacyJson(fixture("v097_full.json"))
        val accounts = db.accountDao()
        val group = accounts.insertGroup(AccountGroupEntity(name = "Savings", sortOrder = 0, collapsed = true))
        val usd = accounts.insert(
            AccountEntity(name = "Wise", icon = "💵", color = 3, currency = "USD", startingBalanceMinor = 50_000,
                includeInTotal = false, groupId = group, sortOrder = 1)
        )
        budget.addIncome("Freelance", Money(120_00), "2026-12-10", accountId = usd)
        db.transferDao().insert(TransferEntity(fromAccount = 1, toAccount = usd, fromAmountMinor = 100_00,
            toAmountMinor = 107_09, rate = "1.0709", date = "2026-12-11", note = "to dollars", seq = 0))
        db.transferDao().insert(TransferEntity(fromAccount = usd, toAccount = 1, fromAmountMinor = 10_00,
            toAmountMinor = 9_34, rate = "0.9338", date = "2026-12-12", seq = 1))
        db.fxRateDao().upsertAll(listOf(
            FxRateEntity("EUR", "UAH", "48.5", "2026-12-20", 1_766_000_000_000, isManual = true),
            FxRateEntity("EUR", "USD", "1.0709", "2026-12-20", 1_766_000_000_000, isManual = false),
        ))
    }

    @Test fun `v3 round trip keeps accounts, groups, transfers and manual rates`() = runBlocking {
        richData()
        val before = backup.snapshot()
        val json = backup.exportJson()
        val o = JSONObject(json)
        assertEquals(BackupFormat.VERSION, o.getInt("version"))
        assertEquals(2, o.getJSONObject("data").getJSONArray("accounts").length())
        assertEquals(1, o.getJSONObject("data").getJSONArray("manual_rates").length())   // fetched rates are not exported

        budget.deleteEverything()
        db.fxRateDao().clearAllManual()
        backup.importJson(json)
        val after = backup.snapshot()
        assertEquals(before.copy(settings = emptyMap()), after.copy(settings = emptyMap()))
        assertEquals(before.settings, after.settings)
        assertEquals(before.balances(), after.balances())
        // balance of the default (EUR) account: everything from 0.9.7, minus 100 out, plus 9.34 in
        val usd = after.accounts.first { it.currency == "USD" }
        assertEquals(50_000L + 120_00 + 107_09 - 10_00, after.balances()[usd.id])
    }

    @Test fun `v2 file imports into one default account in the file's currency`() = runBlocking {
        backup.importLegacyJson(fixture("v097_full.json"))
        val v3 = JSONObject(backup.exportJson())
        // make it look like an alpha03 file: version 2, no account fields, currency as a name
        val data = v3.getJSONObject("data")
        listOf("accounts", "account_groups", "transfers", "manual_rates").forEach { data.remove(it) }
        val txns = data.getJSONArray("txns")
        for (i in 0 until txns.length()) txns.getJSONObject(i).remove("account_id")
        data.getJSONObject("settings").put("currency", "Hryvnia").put("language", "de")
        v3.put("version", 2)

        val before = backup.snapshot()
        budget.deleteEverything()
        backup.importJson(v3.toString())
        val after = backup.snapshot()
        assertEquals("UAH", after.settings[SettingKeys.CURRENCY])
        val account = after.accounts.single()
        assertEquals("Hauptkonto", account.name)
        assertEquals("UAH", account.currency)
        assertEquals(0L, account.startingBalanceMinor)
        assertTrue(account.includeInTotal)
        assertEquals(before.txns.map { it.copy(accountId = 0) }, after.txns.map { it.copy(accountId = 0) })
        assertTrue(after.txns.all { it.accountId == account.id })
    }

    @Test fun `0_9_7 file imports into a default account named in its language`() = runBlocking {
        backup.importLegacyJson(fixture("v097_full.json"))
        val snap = backup.snapshot()
        val account = snap.accounts.single()
        assertEquals("Основний", account.name)
        assertEquals("EUR", account.currency)
        assertEquals("EUR", snap.settings[SettingKeys.CURRENCY])
        assertTrue(snap.txns.isNotEmpty() && snap.txns.all { it.accountId == account.id })
        assertEquals(snap.incomeTotal - snap.expenseTotalsByCategory().values.sum(), snap.balances()[account.id])
    }

    @Test fun `import replaces accounts and forgets the last used one`() = runBlocking {
        richData()
        val json = backup.exportJson()
        val usd = db.accountDao().all().first { it.currency == "USD" }.id
        budget.addIncome("x", Money(1), "2026-12-20", accountId = usd)    // remembered as last used
        backup.importJson(json)
        assertNull(db.settingDao().get(SettingKeys.LAST_ACCOUNT))
        assertEquals(2, db.accountDao().all().size)
    }

    @Test fun `a v3 file with an entry in a missing account is refused and nothing changes`() = runBlocking {
        richData()
        val before = backup.snapshot()
        val o = JSONObject(backup.exportJson())
        o.getJSONObject("data").getJSONArray("txns").getJSONObject(0).put("account_id", 99)
        try {
            backup.importJson(o.toString()); fail("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("account"))
        }
        assertEquals(before, backup.snapshot())
    }

    @Test fun `a transfer to the same account or with a bad rate is refused`() {
        val base = DataSnapshot(
            categories = listOf(app.flowi.data.db.CategoryEntity(1, "__unallocated__", "unallocated", null, null, false, "spending", 0, true, 0)),
            txns = emptyList(), settings = emptyMap(),
            accounts = listOf(AccountEntity(1, "A", currency = "EUR"), AccountEntity(2, "B", currency = "USD")),
        )
        base.validate()
        fun refused(s: DataSnapshot) = runCatching { s.validate() }.isFailure
        assertTrue(refused(base.copy(transfers = listOf(TransferEntity(1, 1, 1, 100, 100, "1", "2026-12-01")))))
        assertTrue(refused(base.copy(transfers = listOf(TransferEntity(1, 1, 2, 100, 100, "0", "2026-12-01")))))
        assertTrue(refused(base.copy(transfers = listOf(TransferEntity(1, 1, 2, 100, 100, "abc", "2026-12-01")))))
        assertTrue(refused(base.copy(accounts = base.accounts + AccountEntity(3, "C", currency = "XYZ"))))
        assertTrue(!refused(base.copy(transfers = listOf(TransferEntity(1, 1, 2, 100, 107, "1.07", "2026-12-01")))))
    }

    @Test fun `files from a newer Flowi are refused`() {
        val o = JSONObject().put("format", BackupFormat.FORMAT).put("version", 4).put("data", JSONObject())
        assertTrue(runCatching { BackupFormat.read(o) }.isFailure)
    }
}
