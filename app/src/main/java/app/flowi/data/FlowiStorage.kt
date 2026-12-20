package app.flowi.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import app.flowi.AppState
import app.flowi.Category
import app.flowi.Expense
import app.flowi.Income
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.TxnEntity
import app.flowi.data.db.TxnType
import app.flowi.data.legacy.LEGACY_UNALLOCATED
import app.flowi.data.legacy.MigrationReport
import app.flowi.data.legacy.StoragePlan
import app.flowi.data.legacy.StoragePlanner
import app.flowi.domain.MoneyMath

/** The database content did not match what was written. Nothing was committed. */
class VerificationException(message: String) : IllegalStateException(message)

/**
 * Storage for Phase 1a.
 *
 * The UI still works on the 0.9.7 in-memory model (AppState, Doubles). This
 * class is the bridge: it loads AppState from Room and writes it back, always
 * inside one transaction that is verified before it commits. Phase 1b replaces
 * the bridge with repositories and ViewModels working on Room directly.
 */
class FlowiStorage(private val db: FlowiDatabase) {

    private val categories get() = db.categoryDao()
    private val txns get() = db.txnDao()
    private val settings get() = db.settingDao()

    /**
     * Replace everything in the database with [state], verify, and commit.
     * Throws [VerificationException] (and rolls back) if the read-back differs.
     */
    suspend fun replaceAll(state: AppState): StoragePlan {
        val plan = StoragePlanner.plan(state)
        db.withTransaction {
            txns.deleteAll()
            categories.deleteAll()
            val ids = categories.insertAll(plan.categories.map {
                CategoryEntity(
                    name = it.name, mode = it.mode, valueBps = it.valueBps, valueMinor = it.valueMinor,
                    overdraft = it.overdraft, kind = it.kind, sortOrder = it.sortOrder,
                    isUnallocated = it.isUnallocated, archivedAt = it.archivedAt,
                )
            })
            txns.insertAll(plan.txns.map {
                TxnEntity(
                    type = it.type, categoryId = it.categoryIndex?.let { i -> ids[i] }, source = it.source,
                    amountMinor = it.amountMinor, description = it.description, date = it.date,
                    splitGroup = it.splitGroup, seq = it.seq,
                )
            })
            settings.putAll(plan.settings.map { (k, v) -> SettingEntity(k, v) })
            verify(plan, ids)
        }
        return plan
    }

    /** Read back and compare counts and totals with the plan. Runs inside the transaction. */
    private suspend fun verify(plan: StoragePlan, ids: List<Long>) {
        fun check(ok: Boolean, what: () -> String) { if (!ok) throw VerificationException(what()) }

        check(txns.count(TxnType.INCOME) == plan.incomeCount) { "income count" }
        check(txns.count(TxnType.EXPENSE) == plan.expenseCount) { "expense count" }
        check(txns.sum(TxnType.INCOME) == plan.incomeTotal) { "income total" }
        check(categories.countActive() == plan.activeCategoryCount) { "category count" }

        val expected = plan.expenseTotalsByCategory().mapKeys { (i, _) -> ids[i] }
        val actual = txns.expenseSumsByCategory().associate { it.categoryId to it.total }
        check(actual == expected) { "expense totals per category" }

        val stored = categories.all()
        val pctExpected = plan.categories.filter { it.archivedAt == 0L }.sumOf { it.valueBps ?: 0 }
        val pctActual = stored.filter { !it.isArchived }.sumOf { it.valueBps ?: 0 }
        check(pctActual == pctExpected) { "percent sum" }
    }

    /** Build the in-memory model from the database. Cached totals are derived from entries. */
    suspend fun load(): AppState? = db.withTransaction {
        val cats = categories.all()
        val s = settings.all().associate { it.key to it.value }
        if (cats.isEmpty() && s[SettingKeys.LEGACY_MIGRATION_DONE] == null) return@withTransaction null

        val byId = cats.associateBy { it.id }
        val all = txns.all()
        val expenses = all.filter { it.type == TxnType.EXPENSE }.sortedBy { it.seq }.map { t ->
            Expense(
                category = byId[t.categoryId]?.legacyName() ?: LEGACY_UNALLOCATED,
                amount = MoneyMath.fromMinor(t.amountMinor),
                description = t.description,
                date = t.date,
                splitId = t.splitGroup,
            )
        }
        val incomes = all.filter { it.type == TxnType.INCOME }.sortedBy { it.seq }.map { t ->
            Income(source = t.source, amount = MoneyMath.fromMinor(t.amountMinor), date = t.date)
        }
        val spentById = all.filter { it.type == TxnType.EXPENSE }
            .groupBy { it.categoryId }
            .mapValues { (_, l) -> l.sumOf { it.amountMinor } }

        val active = cats.filter { !it.isArchived && !it.isUnallocated }.sortedBy { it.sortOrder }
        val catMap = LinkedHashMap<String, Category>()
        active.forEach { c ->
            catMap[c.name] = Category(
                name = c.name,
                value = c.valueBps?.let { MoneyMath.fromBps(it) } ?: MoneyMath.fromMinor(c.valueMinor ?: 0L),
                mode = c.mode,
                overdraft = c.overdraft,
                spent = MoneyMath.fromMinor(spentById[c.id] ?: 0L),
                kind = c.kind,
            )
        }
        // Like 0.9.7: the Unallocated bucket appears in the model once it has been spent from
        cats.firstOrNull { it.isUnallocated }?.let { u ->
            val spent = spentById[u.id] ?: 0L
            if (spent != 0L || all.any { it.categoryId == u.id }) {
                catMap[LEGACY_UNALLOCATED] = Category(
                    LEGACY_UNALLOCATED, 0.0, "unallocated", u.overdraft, MoneyMath.fromMinor(spent)
                )
            }
        }

        AppState(
            totalMoney = MoneyMath.fromMinor(all.filter { it.type == TxnType.INCOME }.sumOf { it.amountMinor }),
            categories = catMap,
            expenses = expenses,
            incomes = incomes,
            language = s[SettingKeys.LANGUAGE] ?: "en",
            themeName = s[SettingKeys.THEME] ?: "matcha",
            currency = s[SettingKeys.CURRENCY] ?: "Dollar",
            monthResetDay = (s[SettingKeys.MONTH_RESET_DAY]?.toIntOrNull() ?: 1).coerceIn(1, 31),
            categoryOrder = active.map { it.name },
            aiProvider = s[SettingKeys.AI_PROVIDER] ?: "gemini",
            aiApiKey = s[SettingKeys.AI_API_KEY] ?: "",
        )
    }

    private fun CategoryEntity.legacyName() = if (isUnallocated) LEGACY_UNALLOCATED else name

    /**
     * Import a 0.9.7 (or 1.0.0-alpha) JSON backup: replace everything, verify,
     * and return the report. Throws on parse or verification failure, in which
     * case the database is unchanged.
     */
    suspend fun importLegacyJson(json: String): MigrationReport {
        val source = AppState.fromJson(json)
        val plan = replaceAll(source)
        markMigrated()
        return MigrationReport.build(source, plan)
    }

    /**
     * One-time move of the 0.9.7 SharedPreferences blob (jb_v3/data) into Room.
     * The old data is removed only after the database content was verified.
     * Returns the report, or null when there was nothing to migrate.
     */
    suspend fun migrateLegacyPrefs(prefs: SharedPreferences): MigrationReport? {
        if (settings.get(SettingKeys.LEGACY_MIGRATION_DONE) != null) return null
        val json = prefs.getString(LEGACY_PREFS_KEY, null)
        if (json == null) { markMigrated(); return null }
        val report = importLegacyJson(json)          // throws → old data kept
        settings.put(SettingEntity(SettingKeys.PENDING_MIGRATION_REPORT, report.toJson()))
        check(prefs.edit().remove(LEGACY_PREFS_KEY).commit()) { "could not remove legacy data" }
        return report
    }

    private suspend fun markMigrated() =
        settings.put(SettingEntity(SettingKeys.LEGACY_MIGRATION_DONE, "1"))

    suspend fun pendingReport(): MigrationReport? =
        settings.get(SettingKeys.PENDING_MIGRATION_REPORT)?.let { runCatching { MigrationReport.fromJson(it) }.getOrNull() }

    suspend fun clearPendingReport() = settings.remove(SettingKeys.PENDING_MIGRATION_REPORT)

    companion object {
        const val LEGACY_PREFS_FILE = "jb_v3"
        const val LEGACY_PREFS_KEY = "data"
    }
}
