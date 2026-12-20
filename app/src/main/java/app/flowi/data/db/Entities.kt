package app.flowi.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema v1 (Flowi 1.0.0, Phase 1a).
 *
 * Money is Long minor units (cents). Percent values are Int basis points.
 * Dates are ISO "yyyy-MM-dd" text: it sorts and compares correctly, and a
 * malformed date from an old backup can be kept verbatim instead of being lost.
 */

/**
 * A budget category.
 *
 * - The Unallocated bucket is a real row with [isUnallocated] = true (exactly one).
 * - Deleting a category that still has expenses archives it instead: the row stays,
 *   so history and stats keep pointing at it.
 * - Names are unique among non-archived categories only. That is enforced by the
 *   unique index on (name, archived_at): active rows all have archived_at = 0,
 *   while every archived row has its own distinct archived_at value.
 */
@Entity(
    tableName = "category",
    indices = [Index(value = ["name", "archived_at"], unique = true)]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** One of [app.flowi.domain.model.CategoryMode] keys. */
    val mode: String,
    /** Percent in basis points, set only when mode = percentage. */
    @ColumnInfo(name = "value_bps") val valueBps: Int? = null,
    /** Fixed amount in cents, set only when mode = monthly or annual. */
    @ColumnInfo(name = "value_minor") val valueMinor: Long? = null,
    val overdraft: Boolean = false,
    /** One of [app.flowi.domain.model.CategoryKind] keys. */
    val kind: String = "spending",
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "is_unallocated") val isUnallocated: Boolean = false,
    /** 0 = active; otherwise a unique value (epoch millis, or a sequence for imported rows). */
    @ColumnInfo(name = "archived_at") val archivedAt: Long = 0,
) {
    val isArchived: Boolean get() = archivedAt != 0L
}

/**
 * An income or an expense. Expenses always reference a category (the
 * Unallocated row included); incomes have no category and carry a [source].
 */
@Entity(
    tableName = "txn",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index("category_id"), Index("date"), Index("type")]
)
data class TxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** One of [app.flowi.domain.model.TxnType] keys. */
    val type: String,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    /** Income source; empty for expenses. */
    val source: String = "",
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val description: String = "",
    /** ISO yyyy-MM-dd. */
    val date: String,
    /** Parts of one split expense share this id; empty otherwise. */
    @ColumnInfo(name = "split_group") val splitGroup: String = "",
    /** Insertion order within the same date (History shows newest first). */
    val seq: Long = 0,
)

/** Simple key/value settings (language, theme, currency, reset day, AI, flags). */
@Entity(tableName = "setting")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)

object SettingKeys {
    const val LANGUAGE = "language"
    const val THEME = "theme"
    const val CURRENCY = "currency"
    const val MONTH_RESET_DAY = "month_reset_day"
    const val AI_PROVIDER = "ai_provider"
    /** Plain-text API key written by 1.0.0-alpha01. Moved to [AI_API_KEY_ENC] at startup. */
    const val AI_API_KEY = "ai_api_key"
    /** API key encrypted with the Keystore ("v1:" + base64(iv || ciphertext)). */
    const val AI_API_KEY_ENC = "ai_api_key_enc"
    /** Set once the 0.9.7 SharedPreferences data was migrated (or found absent). */
    const val LEGACY_MIGRATION_DONE = "legacy_migration_done"
    /** JSON of the last migration/import report, shown once and then cleared. */
    const val PENDING_MIGRATION_REPORT = "pending_migration_report"

    // Automatic backup (device-specific: never exported)
    const val AUTO_BACKUP_FREQUENCY = "auto_backup_frequency"      // off | weekly | monthly
    const val AUTO_BACKUP_TREE_URI = "auto_backup_tree_uri"
    const val AUTO_BACKUP_KEEP = "auto_backup_keep"
    const val AUTO_BACKUP_PASSWORD_ENC = "auto_backup_password_enc"
    const val AUTO_BACKUP_LAST_SUCCESS = "auto_backup_last_success" // epoch millis
    const val AUTO_BACKUP_LAST_ERROR = "auto_backup_last_error"     // message key or text

    /** "1" while every amount is shown as •••• (device setting; widgets read it too). */
    const val HIDE_AMOUNTS = "hide_amounts"

    /** Settings that belong to the user's data and travel in backups. */
    val DATA_KEYS = listOf(LANGUAGE, THEME, CURRENCY, MONTH_RESET_DAY, AI_PROVIDER)
}
