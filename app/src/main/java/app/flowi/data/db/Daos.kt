package app.flowi.data.db

import androidx.room.Dao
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
