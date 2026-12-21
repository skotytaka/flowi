package app.flowi.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoryDao {
    @Query("SELECT * FROM category ORDER BY sort_order, id")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category ORDER BY sort_order, id")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT * FROM category WHERE id = :id")
    suspend fun byId(id: Long): CategoryEntity?

    @Query("SELECT * FROM category WHERE is_unallocated = 1 LIMIT 1")
    suspend fun unallocated(): CategoryEntity?

    @Query("SELECT * FROM category WHERE name = :name AND archived_at = 0 LIMIT 1")
    suspend fun activeByName(name: String): CategoryEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) FROM category WHERE archived_at = 0 AND is_unallocated = 0")
    suspend fun maxActiveSortOrder(): Int

    @Query("SELECT COALESCE(MAX(archived_at), 0) FROM category")
    suspend fun maxArchivedAt(): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(categories: List<CategoryEntity>): List<Long>

    @Update
    suspend fun update(category: CategoryEntity)

    @Update
    suspend fun updateAll(categories: List<CategoryEntity>)

    @Query("DELETE FROM category WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM category")
    suspend fun deleteAll()

    /** Everything except the Unallocated row. */
    @Query("DELETE FROM category WHERE is_unallocated = 0")
    suspend fun deleteAllButUnallocated()

    @Query("SELECT COUNT(*) FROM category WHERE archived_at = 0 AND is_unallocated = 0")
    suspend fun countActive(): Int
}

/** Sum of expenses per category, used by verification. */
data class CategorySum(
    val categoryId: Long,
    val total: Long,
    val count: Int,
)

/** Count and total of a set of entries. */
data class CountSum(
    val count: Int,
    val total: Long,
)

@Dao
interface TxnDao {
    @Query("SELECT * FROM txn ORDER BY type, seq, id")
    fun observeAll(): Flow<List<TxnEntity>>

    @Query("SELECT * FROM txn ORDER BY type, seq, id")
    suspend fun all(): List<TxnEntity>

    @Query("SELECT * FROM txn WHERE id = :id")
    suspend fun byId(id: Long): TxnEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(txn: TxnEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(txns: List<TxnEntity>)

    @Update
    suspend fun update(txn: TxnEntity)

    @Query("DELETE FROM txn WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM txn")
    suspend fun deleteAll()

    @Query("SELECT COALESCE(MAX(seq), -1) FROM txn WHERE type = :type")
    suspend fun maxSeq(type: String): Long

    @Query("SELECT DISTINCT photo_path FROM txn WHERE photo_path != ''")
    suspend fun photoNames(): List<String>

    @Query("SELECT COUNT(*) FROM txn WHERE type = :type")
    suspend fun count(type: String): Int

    @Query("SELECT COALESCE(SUM(amount_minor), 0) FROM txn WHERE type = :type")
    suspend fun sum(type: String): Long

    @Query(
        "SELECT category_id AS categoryId, SUM(amount_minor) AS total, COUNT(*) AS count " +
            "FROM txn WHERE type = 'EXPENSE' GROUP BY category_id"
    )
    suspend fun expenseSumsByCategory(): List<CategorySum>

    @Query("SELECT COUNT(*) FROM txn WHERE category_id = :categoryId")
    suspend fun countInCategory(categoryId: Long): Int

    @Query("SELECT * FROM txn WHERE category_id = :categoryId ORDER BY seq, id")
    suspend fun inCategory(categoryId: Long): List<TxnEntity>

    @Query("DELETE FROM txn WHERE category_id = :categoryId")
    suspend fun deleteInCategory(categoryId: Long)

    @Query(
        "SELECT COUNT(*) AS count, COALESCE(SUM(amount_minor), 0) AS total FROM txn " +
            "WHERE type = :type AND category_id = :categoryId"
    )
    suspend fun countSumInCategory(type: String, categoryId: Long): CountSum

    /** Dates are ISO text, so BETWEEN works; unreadable legacy dates never match. */
    @Query(
        "SELECT COUNT(*) AS count, COALESCE(SUM(amount_minor), 0) AS total FROM txn " +
            "WHERE type = :type AND date >= :from AND date <= :to AND length(date) = 10"
    )
    suspend fun countSumInRange(type: String, from: String, to: String): CountSum

    @Query("DELETE FROM txn WHERE date >= :from AND date <= :to AND length(date) = 10")
    suspend fun deleteInRange(from: String, to: String)

    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(amount_minor), 0) AS total FROM txn WHERE type = :type")
    suspend fun countSum(type: String): CountSum
}

@Dao
interface SettingDao {
    @Query("SELECT * FROM setting")
    fun observeAll(): Flow<List<SettingEntity>>

    @Query("SELECT * FROM setting")
    suspend fun all(): List<SettingEntity>

    @Query("SELECT value FROM setting WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Upsert
    suspend fun put(setting: SettingEntity)

    @Upsert
    suspend fun putAll(settings: List<SettingEntity>)

    @Query("DELETE FROM setting WHERE `key` = :key")
    suspend fun remove(key: String)
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM account ORDER BY sort_order, id")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM account ORDER BY sort_order, id")
    suspend fun all(): List<AccountEntity>

    @Query("SELECT * FROM account WHERE id = :id")
    suspend fun byId(id: Long): AccountEntity?

    /** The first active account in the user's order: where entries go when none is chosen. */
    @Query("SELECT * FROM account WHERE archived_at = 0 ORDER BY sort_order, id LIMIT 1")
    suspend fun firstActive(): AccountEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) FROM account")
    suspend fun maxSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(account: AccountEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(accounts: List<AccountEntity>)

    @Update
    suspend fun update(account: AccountEntity)

    @Update
    suspend fun updateAll(accounts: List<AccountEntity>)

    @Query("DELETE FROM account WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM account")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM txn WHERE account_id = :id")
    suspend fun txnCount(id: Long): Int

    @Query("SELECT COUNT(*) FROM transfer WHERE from_account = :id OR to_account = :id")
    suspend fun transferCount(id: Long): Int

    // ── Groups ──

    @Query("SELECT * FROM account_group ORDER BY sort_order, id")
    fun observeGroups(): Flow<List<AccountGroupEntity>>

    @Query("SELECT * FROM account_group ORDER BY sort_order, id")
    suspend fun groups(): List<AccountGroupEntity>

    @Query("SELECT * FROM account_group WHERE id = :id")
    suspend fun groupById(id: Long): AccountGroupEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) FROM account_group")
    suspend fun maxGroupSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGroup(group: AccountGroupEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGroups(groups: List<AccountGroupEntity>)

    @Update
    suspend fun updateGroup(group: AccountGroupEntity)

    @Query("DELETE FROM account_group WHERE id = :id")
    suspend fun deleteGroup(id: Long)

    @Query("DELETE FROM account_group")
    suspend fun deleteAllGroups()
}

@Dao
interface TransferDao {
    @Query("SELECT * FROM transfer ORDER BY seq, id")
    fun observeAll(): Flow<List<TransferEntity>>

    @Query("SELECT * FROM transfer ORDER BY seq, id")
    suspend fun all(): List<TransferEntity>

    @Query("SELECT * FROM transfer WHERE id = :id")
    suspend fun byId(id: Long): TransferEntity?

    @Query("SELECT COALESCE(MAX(seq), -1) FROM transfer")
    suspend fun maxSeq(): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(t: TransferEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(t: List<TransferEntity>)

    @Update
    suspend fun update(t: TransferEntity)

    @Query("DELETE FROM transfer WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM transfer")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM transfer WHERE date >= :from AND date <= :to AND length(date) = 10")
    suspend fun countInRange(from: String, to: String): Int

    @Query("DELETE FROM transfer WHERE date >= :from AND date <= :to AND length(date) = 10")
    suspend fun deleteInRange(from: String, to: String)

    @Query("SELECT COUNT(*) FROM transfer")
    suspend fun count(): Int
}

@Dao
interface FxRateDao {
    @Query("SELECT * FROM fx_rate ORDER BY base, quote, rate_date")
    fun observeAll(): Flow<List<FxRateEntity>>

    @Query("SELECT * FROM fx_rate ORDER BY base, quote, rate_date")
    suspend fun all(): List<FxRateEntity>

    @Upsert
    suspend fun upsertAll(rates: List<FxRateEntity>)

    @Query("SELECT * FROM fx_rate WHERE is_manual = 1")
    suspend fun manual(): List<FxRateEntity>

    @Query("DELETE FROM fx_rate WHERE is_manual = 1 AND base = :base AND quote = :quote")
    suspend fun clearManual(base: String, quote: String)

    @Query("DELETE FROM fx_rate WHERE is_manual = 1")
    suspend fun clearAllManual()

    @Query("SELECT MIN(rate_date) FROM fx_rate WHERE is_manual = 0 AND base = :base")
    suspend fun oldestFetched(base: String): String?
}

@Dao
interface TagDao {
    @Query("SELECT * FROM tag ORDER BY name COLLATE NOCASE, id")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tag ORDER BY name COLLATE NOCASE, id")
    suspend fun all(): List<TagEntity>

    @Query("SELECT * FROM tag WHERE id = :id")
    suspend fun byId(id: Long): TagEntity?

    @Query("SELECT * FROM tag WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun byName(name: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(tag: TagEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(tags: List<TagEntity>)

    @Update
    suspend fun update(tag: TagEntity)

    @Query("DELETE FROM tag WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM tag")
    suspend fun deleteAll()

    @Query("SELECT * FROM txn_tag")
    fun observeTxnTags(): Flow<List<TxnTagEntity>>

    @Query("SELECT * FROM txn_tag")
    suspend fun txnTags(): List<TxnTagEntity>

    @Query("SELECT tag_id FROM txn_tag WHERE txn_id = :txnId")
    suspend fun tagsOf(txnId: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTxnTags(rows: List<TxnTagEntity>)

    @Query("DELETE FROM txn_tag WHERE txn_id = :txnId")
    suspend fun clearTxnTags(txnId: Long)

    @Query("DELETE FROM txn_tag WHERE txn_id = :txnId AND tag_id = :tagId")
    suspend fun deleteTxnTag(txnId: Long, tagId: Long)

    @Query("DELETE FROM rule_tag WHERE rule_id = :ruleId AND tag_id = :tagId")
    suspend fun deleteRuleTag(ruleId: Long, tagId: Long)

    @Query("DELETE FROM template_tag WHERE template_id = :templateId AND tag_id = :tagId")
    suspend fun deleteTemplateTag(templateId: Long, tagId: Long)

    @Query("SELECT * FROM txn_tag WHERE tag_id = :tagId")
    suspend fun txnTagsOf(tagId: Long): List<TxnTagEntity>

    @Query("SELECT * FROM rule_tag")
    suspend fun ruleTags(): List<RuleTagEntity>

    @Query("SELECT * FROM rule_tag")
    fun observeRuleTags(): Flow<List<RuleTagEntity>>

    @Query("SELECT * FROM template_tag")
    fun observeTemplateTags(): Flow<List<TemplateTagEntity>>

    @Query("SELECT * FROM rule_tag WHERE tag_id = :tagId")
    suspend fun ruleTagsOf(tagId: Long): List<RuleTagEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRuleTags(rows: List<RuleTagEntity>)

    @Query("DELETE FROM rule_tag WHERE rule_id = :ruleId")
    suspend fun clearRuleTags(ruleId: Long)

    @Query("SELECT * FROM template_tag")
    suspend fun templateTags(): List<TemplateTagEntity>

    @Query("SELECT * FROM template_tag WHERE tag_id = :tagId")
    suspend fun templateTagsOf(tagId: Long): List<TemplateTagEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTemplateTags(rows: List<TemplateTagEntity>)

    @Query("DELETE FROM template_tag WHERE template_id = :templateId")
    suspend fun clearTemplateTags(templateId: Long)
}

@Dao
interface RecurringDao {
    @Query("SELECT * FROM recurring_rule ORDER BY id")
    fun observeRules(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rule ORDER BY id")
    suspend fun rules(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rule WHERE id = :id")
    suspend fun rule(id: Long): RecurringRuleEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRule(rule: RecurringRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRules(rules: List<RecurringRuleEntity>)

    @Update
    suspend fun updateRule(rule: RecurringRuleEntity)

    @Query("DELETE FROM recurring_rule WHERE id = :id")
    suspend fun deleteRule(id: Long)

    @Query("DELETE FROM recurring_rule")
    suspend fun deleteAllRules()

    @Query("SELECT * FROM recurring_occurrence ORDER BY occurrence_date, id")
    fun observeOccurrences(): Flow<List<RecurringOccurrenceEntity>>

    @Query("SELECT * FROM recurring_occurrence ORDER BY occurrence_date, id")
    suspend fun occurrences(): List<RecurringOccurrenceEntity>

    @Query("SELECT * FROM recurring_occurrence WHERE id = :id")
    suspend fun occurrence(id: Long): RecurringOccurrenceEntity?

    @Query("SELECT COUNT(*) FROM recurring_occurrence WHERE rule_id = :ruleId")
    suspend fun occurrenceCount(ruleId: Long): Int

    /** Ignored when the date was already handled: that is what makes catch-up idempotent. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOccurrence(o: RecurringOccurrenceEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOccurrences(o: List<RecurringOccurrenceEntity>)

    @Update
    suspend fun updateOccurrence(o: RecurringOccurrenceEntity)

    @Query("SELECT COUNT(*) FROM recurring_occurrence WHERE status = 'pending'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM recurring_rule WHERE account_id = :accountId")
    suspend fun rulesOnAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM recurring_rule WHERE category_id = :categoryId")
    suspend fun rulesInCategory(categoryId: Long): Int
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM quick_template ORDER BY sort_order, id")
    fun observeAll(): Flow<List<QuickTemplateEntity>>

    @Query("SELECT * FROM quick_template ORDER BY sort_order, id")
    suspend fun all(): List<QuickTemplateEntity>

    @Query("SELECT * FROM quick_template WHERE id = :id")
    suspend fun byId(id: Long): QuickTemplateEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) FROM quick_template")
    suspend fun maxSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(t: QuickTemplateEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(t: List<QuickTemplateEntity>)

    @Update
    suspend fun update(t: QuickTemplateEntity)

    @Update
    suspend fun updateAll(t: List<QuickTemplateEntity>)

    @Query("DELETE FROM quick_template WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM quick_template")
    suspend fun deleteAll()
}

@Dao
interface SavedFilterDao {
    @Query("SELECT * FROM saved_filter ORDER BY sort_order, id")
    fun observeAll(): Flow<List<SavedFilterEntity>>

    @Query("SELECT * FROM saved_filter ORDER BY sort_order, id")
    suspend fun all(): List<SavedFilterEntity>

    @Query("SELECT COALESCE(MAX(sort_order), -1) FROM saved_filter")
    suspend fun maxSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(f: SavedFilterEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(f: List<SavedFilterEntity>)

    @Update
    suspend fun update(f: SavedFilterEntity)

    @Update
    suspend fun updateAll(f: List<SavedFilterEntity>)

    @Query("DELETE FROM saved_filter WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM saved_filter")
    suspend fun deleteAll()
}

@Dao
interface PlanDao {
    @Query("SELECT * FROM rollover_entry ORDER BY month_start, category_id")
    fun observeRollovers(): Flow<List<RolloverEntity>>
    @Query("SELECT * FROM rollover_entry ORDER BY month_start, category_id")
    suspend fun rollovers(): List<RolloverEntity>
    @Query("SELECT COUNT(*) FROM rollover_entry WHERE category_id = :id") suspend fun rolloversOf(id: Long): Int
    @Upsert suspend fun putRollovers(rows: List<RolloverEntity>)
    @Delete suspend fun deleteRollovers(rows: List<RolloverEntity>)
    @Query("DELETE FROM rollover_entry") suspend fun deleteAllRollovers()

    @Query("SELECT * FROM debt ORDER BY id")
    fun observeDebts(): Flow<List<DebtEntity>>
    @Query("SELECT * FROM debt ORDER BY id")
    suspend fun debts(): List<DebtEntity>
    @Query("SELECT * FROM debt WHERE id = :id") suspend fun debt(id: Long): DebtEntity?
    @Insert suspend fun insertDebt(row: DebtEntity): Long
    @Insert suspend fun insertDebts(rows: List<DebtEntity>)
    @Update suspend fun updateDebt(row: DebtEntity)
    @Query("DELETE FROM debt WHERE id = :id") suspend fun deleteDebt(id: Long)
    @Query("DELETE FROM debt") suspend fun deleteAllDebts()

    @Query("SELECT * FROM debt_payment ORDER BY date, id")
    fun observePayments(): Flow<List<DebtPaymentEntity>>
    @Query("SELECT * FROM debt_payment ORDER BY date, id")
    suspend fun payments(): List<DebtPaymentEntity>
    @Query("SELECT * FROM debt_payment WHERE id = :id") suspend fun payment(id: Long): DebtPaymentEntity?
    @Insert suspend fun insertPayment(row: DebtPaymentEntity): Long
    @Insert suspend fun insertPayments(rows: List<DebtPaymentEntity>)
    @Update suspend fun updatePayment(row: DebtPaymentEntity)
    @Query("DELETE FROM debt_payment WHERE id = :id") suspend fun deletePayment(id: Long)

    @Query("SELECT (SELECT COUNT(*) FROM debt WHERE account_id = :id) + (SELECT COUNT(*) FROM debt_payment WHERE account_id = :id)")
    suspend fun debtsOnAccount(id: Long): Int
}
