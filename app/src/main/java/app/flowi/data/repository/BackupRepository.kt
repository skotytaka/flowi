package app.flowi.data.repository

import android.content.SharedPreferences
import androidx.room.withTransaction
import app.flowi.data.backup.BackupFormat
import app.flowi.data.backup.DataSnapshot
import app.flowi.data.crypto.BackupCrypto
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.legacy.LegacyData
import app.flowi.data.legacy.MigrationReport
import app.flowi.data.legacy.StoragePlanner
import app.flowi.domain.model.TxnType
import org.json.JSONObject
import java.time.Clock

/** The file is password protected and no password was given. */
class PasswordRequiredException : Exception("password required")

/** The database content did not match what was written. Nothing was committed. */
class VerificationException(message: String) : IllegalStateException(message)

/**
 * Imports and exports. Every import replaces all data in one transaction that
 * is read back and verified before it commits; if anything differs, nothing
 * changes.
 */
class BackupRepository(
    private val db: FlowiDatabase,
    private val settings: SettingsRepository,
    private val appVersion: String,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val categories get() = db.categoryDao()
    private val txns get() = db.txnDao()
    private val accounts get() = db.accountDao()
    private val transfers get() = db.transferDao()
    private val rates get() = db.fxRateDao()
    private val tagDao get() = db.tagDao()
    private val recurring get() = db.recurringDao()
    private val templates get() = db.templateDao()
    private val savedFilters get() = db.savedFilterDao()
    private val plan get() = db.planDao()

    // ── Export ──

    /** All data as rows, with the data settings. */
    suspend fun snapshot(): DataSnapshot = db.withTransaction {
        val s = db.settingDao().all().associate { it.key to it.value }.filterKeys { it in SettingKeys.DATA_KEYS }
        DataSnapshot(
            categories.all(), txns.all(), s,
            accounts = accounts.all(), groups = accounts.groups(),
            transfers = transfers.all(), manualRates = rates.manual(),
            tags = tagDao.all(), txnTags = tagDao.txnTags(),
            rules = recurring.rules(), ruleTags = tagDao.ruleTags(), occurrences = recurring.occurrences(),
            templates = templates.all(), templateTags = tagDao.templateTags(),
            savedFilters = savedFilters.all(),
            rollovers = plan.rollovers(), debts = plan.debts(), debtPayments = plan.payments(),
        )
    }

    /** New-format backup, without secrets. */
    suspend fun exportJson(): String = BackupFormat.write(snapshot(), appVersion, clock.instant())

    /**
     * The backup file's bytes: encrypted (.flowi) when [password] is not
     * empty, plain JSON (.json) otherwise.
     */
    suspend fun exportFile(password: CharArray?, iterations: Int = BackupCrypto.DEFAULT_ITERATIONS): ByteArray {
        val json = exportJson().toByteArray(Charsets.UTF_8)
        return if (password == null || password.isEmpty()) json else BackupCrypto.encrypt(json, password, iterations)
    }

    /**
     * The JSON inside a backup file. Throws [PasswordRequiredException] for an
     * encrypted file without [password], and
     * [app.flowi.data.crypto.BackupDecryptionException] for a wrong password or
     * a damaged file.
     */
    fun decodeFile(bytes: ByteArray, password: CharArray?): String {
        if (!BackupCrypto.isEncrypted(bytes)) return String(bytes, Charsets.UTF_8)
        if (password == null || password.isEmpty()) throw PasswordRequiredException()
        return String(BackupCrypto.decrypt(bytes, password), Charsets.UTF_8)
    }

    // ── Import ──

    /**
     * Import a backup file: the new format, or a 0.9.x (or 1.0.0-alpha01) file.
     * Replaces everything; returns the report. Throws if the file cannot be
     * read or verification fails; then the database is unchanged.
     */
    suspend fun importJson(text: String): MigrationReport {
        val json = JSONObject(text)
        return if (BackupFormat.isFlowiBackup(json)) {
            val snap = BackupFormat.read(json)
            replaceAll(snap)
            markMigrated()
            MigrationReport.forSnapshot(snap)
        } else {
            importLegacyJson(text)
        }
    }

    /** Reads and checks a backup without writing anything. Throws if it cannot be imported. */
    fun check(text: String) {
        val json = JSONObject(text)
        if (BackupFormat.isFlowiBackup(json)) BackupFormat.read(json).validate()
        else StoragePlanner.plan(LegacyData.fromJson(text)).toSnapshot().validate()
    }

    /** A 0.9.x file: verified, entries are the source of truth, the report lists every difference. */
    suspend fun importLegacyJson(json: String): MigrationReport {
        val source = LegacyData.fromJson(json)
        val plan = StoragePlanner.plan(source)
        db.withTransaction {
            replaceAll(plan.toSnapshot())
            // keep the current key if the file has none
            if (plan.apiKey.isNotBlank()) settings.setApiKey(plan.apiKey)
        }
        markMigrated()
        return MigrationReport.build(source, plan)
    }

    /**
     * Replace all categories, entries and data settings with [snap], verify and
     * commit. Other settings (API key, auto-backup setup) are kept.
     */
    suspend fun replaceAll(input: DataSnapshot) {
        val snap = input.withDefaultAccount()
        snap.validate()
        db.withTransaction {
            plan.deleteAllRollovers()
            plan.deleteAllDebts()               // repayments go with them
            recurring.deleteAllRules()          // occurrences and rule tags go with them
            templates.deleteAll()
            savedFilters.deleteAll()
            tagDao.deleteAll()                  // entry tags go with them
            transfers.deleteAll()
            txns.deleteAll()
            categories.deleteAll()
            accounts.deleteAll()
            accounts.deleteAllGroups()
            rates.clearAllManual()
            accounts.insertGroups(snap.groups)
            accounts.insertAll(snap.accounts)
            categories.insertAll(snap.categoriesInInsertOrder)
            txns.insertAll(snap.txns)
            transfers.insertAll(snap.transfers)
            rates.upsertAll(snap.manualRates)
            tagDao.insertAll(snap.tags)
            tagDao.insertTxnTags(snap.txnTags)
            recurring.insertRules(snap.rules)
            tagDao.insertRuleTags(snap.ruleTags)
            recurring.insertOccurrences(snap.occurrences)
            templates.insertAll(snap.templates)
            tagDao.insertTemplateTags(snap.templateTags)
            savedFilters.insertAll(snap.savedFilters)
            plan.putRollovers(snap.rollovers)
            plan.insertDebts(snap.debts)
            plan.insertPayments(snap.debtPayments)
            // the carried months belong to the reset day in the file
            db.settingDao().remove(SettingKeys.ROLLOVER_RESET_DAY)
            db.settingDao().putAll(snap.settings.filterKeys { it in SettingKeys.DATA_KEYS }.map { (k, v) -> SettingEntity(k, v) })
            // the last-used account may not exist any more
            db.settingDao().remove(SettingKeys.LAST_ACCOUNT)
            verify(snap)
        }
    }

    /** Read back and compare counts and totals. Runs inside the transaction. */
    private suspend fun verify(snap: DataSnapshot) {
        fun check(ok: Boolean, what: String) { if (!ok) throw VerificationException(what) }
        check(txns.count(TxnType.INCOME.key) == snap.incomeCount, "income count")
        check(txns.count(TxnType.EXPENSE.key) == snap.expenseCount, "expense count")
        check(txns.sum(TxnType.INCOME.key) == snap.incomeTotal, "income total")
        check(categories.countActive() == snap.activeCategoryCount, "category count")
        val actual = txns.expenseSumsByCategory().associate { it.categoryId to it.total }
        check(actual == snap.expenseTotalsByCategory(), "expense totals per category")
        val pct = categories.all().filter { !it.isUnallocated && it.archivedAt == 0L }.sumOf { it.valueBps ?: 0 }
        check(pct == snap.activePercentBps, "percent sum")
        check(categories.unallocated() != null, "unallocated category")
        check(transfers.count() == snap.transfers.size, "transfer count")
        val stored = DataSnapshot(categories.all(), txns.all(), emptyMap(), accounts.all(), accounts.groups(), transfers.all(), debts = plan.debts(), debtPayments = plan.payments())
        check(stored.accounts.size == snap.accounts.size, "account count")
        check(stored.balances() == snap.balances(), "account balances")
        check(tagDao.txnTags().size == snap.txnTags.size && tagDao.all().size == snap.tags.size, "tags")
        check(recurring.rules().size == snap.rules.size && recurring.occurrences().size == snap.occurrences.size, "recurring rules")
        check(templates.all().size == snap.templates.size && savedFilters.all().size == snap.savedFilters.size, "favourites and filters")
        check(plan.rollovers().size == snap.rollovers.size && stored.debts.size == snap.debts.size && stored.debtPayments.size == snap.debtPayments.size, "debts and rollovers")
    }

    // ── One-time move of the 0.9.7 SharedPreferences data ──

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
        settings.put(SettingKeys.PENDING_MIGRATION_REPORT, report.toJson())
        check(prefs.edit().remove(LEGACY_PREFS_KEY).commit()) { "could not remove legacy data" }
        return report
    }

    private suspend fun markMigrated() = settings.put(SettingKeys.LEGACY_MIGRATION_DONE, "1")

    suspend fun pendingReport(): MigrationReport? =
        settings.get(SettingKeys.PENDING_MIGRATION_REPORT)?.let { runCatching { MigrationReport.fromJson(it) }.getOrNull() }

    suspend fun clearPendingReport() = settings.remove(SettingKeys.PENDING_MIGRATION_REPORT)

    companion object {
        const val LEGACY_PREFS_FILE = "jb_v3"
        const val LEGACY_PREFS_KEY = "data"
    }
}
