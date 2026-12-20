package app.flowi.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface CategoryDao {
    @Query("SELECT * FROM category ORDER BY sort_order, name")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT * FROM category WHERE is_unallocated = 1 LIMIT 1")
    suspend fun unallocated(): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(categories: List<CategoryEntity>): List<Long>

    @Query("DELETE FROM category")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM category WHERE archived_at = 0 AND is_unallocated = 0")
    suspend fun countActive(): Int
}

/** Sum of expenses per category, used by verification and the legacy bridge. */
data class CategorySum(
    val categoryId: Long,
    val total: Long,
    val count: Int,
)

@Dao
interface TxnDao {
    @Query("SELECT * FROM txn ORDER BY type, seq, id")
    suspend fun all(): List<TxnEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(txns: List<TxnEntity>)

    @Query("DELETE FROM txn")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM txn WHERE type = :type")
    suspend fun count(type: String): Int

    @Query("SELECT COALESCE(SUM(amount_minor), 0) FROM txn WHERE type = :type")
    suspend fun sum(type: String): Long

    @Query(
        "SELECT category_id AS categoryId, SUM(amount_minor) AS total, COUNT(*) AS count " +
            "FROM txn WHERE type = 'EXPENSE' GROUP BY category_id"
    )
    suspend fun expenseSumsByCategory(): List<CategorySum>
}

@Dao
interface SettingDao {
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
