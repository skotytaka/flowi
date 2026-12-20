package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingKeys
import app.flowi.data.legacy.LegacyData
import app.flowi.data.legacy.MigrationReport
import app.flowi.data.legacy.StoragePlanner
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType
import app.flowi.domain.model.sumMoney
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 0.9.x → Room: parsing, planning, verification, report, and the one-time
 * SharedPreferences migration. Uses an in-memory Room database.
 */
@RunWith(RobolectricTestRunner::class)
class LegacyImportTest {

    private lateinit var db: FlowiDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var budget: BudgetRepository
    private lateinit var storage: BackupRepository
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("legacy/$name")!!.readText()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsRepository(db, fakeSecretBox())
        budget = BudgetRepository(db, clock)
        storage = BackupRepository(db, settings, "test", clock)
    }

    private suspend fun load(): BudgetData = budget.snapshot()
    private suspend fun allTime(d: BudgetData) =
        BudgetCalculator.summarize(d, PeriodFilter(BudgetPeriod.ALL, 1, clock))

    @After fun tearDown() = db.close()

    // ── Planning (pure) ──

    @Test fun `plan keeps every entry, converts to cents and archives orphans`() {
        val src = LegacyData.fromJson(fixture("v097_full.json"))
        val plan = StoragePlanner.plan(src)

        assertEquals(3, plan.incomeCount)
        assertEquals(8, plan.expenseCount)
        assertEquals(5, plan.activeCategoryCount)
        assertEquals(200000L + 50000L + 10L, plan.incomeTotal)

        val names = plan.categories.filter { it.archivedAt == 0L && !it.isUnallocated }.map { it.name }
        assertEquals(listOf("Rent", "Food", "Fun", "Emergency fund", "Insurance"), names)

        val fun_ = plan.categories.single { it.name == "Fun" }
        assertEquals(3350, fun_.valueBps)
        val rent = plan.categories.single { it.name == "Rent" }
        assertEquals(80000L, rent.valueMinor)
        assertNull(rent.valueBps)
        assertEquals("saving", plan.categories.single { it.name == "Emergency fund" }.kind)

        val unalloc = plan.categories.filter { it.isUnallocated }
        assertEquals(1, unalloc.size)
        assertEquals(CategoryMode.UNALLOCATED.key, unalloc[0].mode)

        val archived = plan.categories.filter { it.archivedAt != 0L }
        assertEquals(listOf("Old hobby"), archived.map { it.name })

        // hand-typed date normalised, unreadable one kept verbatim
        assertTrue(plan.txns.any { it.date == "2026-12-03" && it.amountMinor == 4000L })
        assertTrue(plan.txns.any { it.date == "2026-07-03" && it.amountMinor == 50000L })
        assertTrue(plan.txns.any { it.date == "someday" && it.amountMinor == 10L })

        assertEquals("uk", plan.settings[SettingKeys.LANGUAGE])
        assertEquals("15", plan.settings[SettingKeys.MONTH_RESET_DAY])
    }

    @Test fun `report lists every difference between cached totals and entries`() {
        val src = LegacyData.fromJson(fixture("v097_full.json"))
        val r = MigrationReport.build(src, StoragePlanner.plan(src))

        assertEquals(106355L, r.expenseTotalMinor)
        assertEquals(250010L, r.incomeTotalMinor)
        assertEquals(250000L, r.cachedTotalMoneyMinor)
        assertTrue(r.totalMoneyChanged)
        assertEquals(
            listOf(MigrationReport.CategoryChange("Food", 15000L, 12345L)),
            r.changedCategories
        )
        assertEquals(listOf("Old hobby"), r.archivedCategories)
        assertEquals(1, r.roundedAmounts)
        assertEquals(listOf("someday"), r.unreadableDates)
        assertTrue(r.hasDifferences)
        assertEquals(r, MigrationReport.fromJson(r.toJson()))
    }

    @Test fun `old 0_9_1 backups still import`() = runBlocking {
        val r = storage.importLegacyJson(fixture("v091_old.json"))
        assertEquals(1, r.incomes)
        val s = load()
        val st = settings.observe().first()
        assertEquals("matcha", st.theme)                          // retired theme mapped
        assertEquals("saving", s.active.single { it.name == "Investments" }.kind.key)  // kind guessed
        assertEquals("2026-02-01", s.incomes.single().date)
        assertEquals("en", st.language)
    }

    // ── Database round trip and verification ──

    @Test fun `import then load gives the same data, with totals from entries`() = runBlocking {
        val src = LegacyData.fromJson(fixture("v097_full.json"))
        storage.importLegacyJson(fixture("v097_full.json"))
        val s = load()
        val sum = allTime(s)

        assertEquals(src.incomes.size, s.incomes.size)
        assertEquals(src.expenses.size, s.expenses.size)
        val bySeq = compareBy<app.flowi.domain.model.Txn> { it.seq }
        assertEquals(src.expenses.map { it.description }, s.expenses.sortedWith(bySeq).map { it.description })   // order kept
        assertEquals(src.incomes.map { it.source }, s.incomes.sortedWith(bySeq).map { it.source })
        assertEquals(listOf("Rent", "Food", "Fun", "Emergency fund", "Insurance"), s.active.map { it.name })

        assertEquals(Money(250010), sum.income)                                    // from entries
        assertEquals(Money(12345), sum.lines.single { it.category.name == "Food" }.spent)   // from entries
        assertEquals(Money(500), sum.unallocated!!.spent)
        assertFalse(s.active.any { it.name == "Old hobby" })                        // archived, hidden
        val old = s.categories.single { it.name == "Old hobby" }
        assertEquals(Money(1500), s.expenses.filter { it.categoryId == old.id }.sumMoney { it.amount })  // still in history
        assertEquals(2, s.expenses.count { it.splitGroup == "s1" })

        val st = settings.observe().first()
        assertEquals("sk-test-123", settings.apiKey())
        assertEquals("claude", st.aiProvider)
        assertEquals("Euro", st.currency)
        assertEquals(15, st.monthResetDay)
    }

    @Test fun `export then import gives the same data`() = runBlocking {
        storage.importLegacyJson(fixture("v097_full.json"))
        val first = storage.exportJson()
        val before = load()
        storage.importJson(first)
        assertEquals(before, load())
        assertEquals(first, storage.exportJson())
    }

    @Test fun `failed import leaves the database unchanged`() = runBlocking {
        storage.importLegacyJson(fixture("v091_old.json"))
        val before = load()
        try {
            storage.importLegacyJson("""{"expenses":[{"category":"X","amount":"abc","date":"2026-01-01"}]}""")
            fail("NaN amount must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertEquals(before, load())
    }

    @Test fun `category names are unique among active categories only`() = runBlocking {
        val dao = db.categoryDao()
        dao.insert(CategoryEntity(name = "Food", mode = "percentage", valueBps = 100))
        dao.insert(CategoryEntity(name = "Food", mode = "percentage", valueBps = 100, archivedAt = 1))
        dao.insert(CategoryEntity(name = "Food", mode = "percentage", valueBps = 100, archivedAt = 2))
        try {
            dao.insert(CategoryEntity(name = "Food", mode = "percentage", valueBps = 100))
            fail("a second active 'Food' must be refused")
        } catch (_: android.database.sqlite.SQLiteConstraintException) { }
        assertEquals(1, dao.countActive())
    }

    @Test fun `deleting a category with expenses archives it`() = runBlocking {
        storage.importLegacyJson(fixture("v091_old.json"))
        val inv0 = load().active.single { it.name == "Investments" }
        budget.addExpense(inv0.id, Money(1000), "ETF", "2026-02-02")
        val d = budget.deleteCategory(inv0.id)!!
        assertTrue(d.archived)
        val inv = db.categoryDao().all().single { it.name == "Investments" }
        assertTrue(inv.archivedAt != 0L)
        assertEquals(1000L, db.txnDao().sum(TxnType.EXPENSE.key))
    }

    // ── One-time SharedPreferences migration ──

    @Test fun `jb_v3 data is migrated, verified, then removed`() = runBlocking {
        val prefs = ctx.getSharedPreferences(BackupRepository.LEGACY_PREFS_FILE, Context.MODE_PRIVATE)
        prefs.edit().putString(BackupRepository.LEGACY_PREFS_KEY, fixture("v097_full.json")).commit()

        val report = storage.migrateLegacyPrefs(prefs)
        assertNotNull(report)
        assertNull(prefs.getString(BackupRepository.LEGACY_PREFS_KEY, null))
        assertEquals(8, db.txnDao().count(TxnType.EXPENSE.key))
        assertEquals(report, storage.pendingReport())

        // runs only once
        assertNull(storage.migrateLegacyPrefs(prefs))
        storage.clearPendingReport()
        assertNull(storage.pendingReport())
    }

    @Test fun `broken jb_v3 data is kept untouched`() = runBlocking {
        val prefs = ctx.getSharedPreferences(BackupRepository.LEGACY_PREFS_FILE, Context.MODE_PRIVATE)
        val broken = """{"incomes":[{"source":"Job","amount":"oops","date":"2026-01-01"}]}"""
        prefs.edit().putString(BackupRepository.LEGACY_PREFS_KEY, broken).commit()
        try {
            storage.migrateLegacyPrefs(prefs)
            fail("must throw")
        } catch (_: Exception) { }
        assertEquals(broken, prefs.getString(BackupRepository.LEGACY_PREFS_KEY, null))
        assertEquals(0, db.txnDao().count(TxnType.INCOME.key))
        assertNull(db.settingDao().get(SettingKeys.LEGACY_MIGRATION_DONE))
    }

    @Test fun `fresh install has nothing to migrate`() = runBlocking {
        val prefs = ctx.getSharedPreferences("empty_test", Context.MODE_PRIVATE)
        assertNull(storage.migrateLegacyPrefs(prefs))
        assertNotNull(db.settingDao().get(SettingKeys.LEGACY_MIGRATION_DONE))
    }
}
