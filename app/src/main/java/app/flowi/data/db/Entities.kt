package app.flowi.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema v3 (Flowi 1.0.0, Phase 4): v2 plus recurring rules and their
 * occurrences, tags, subcategories (category.parent_id), quick-add
 * favourites, saved filters, and a note, photo and place on every entry.
 *
 * Schema v2 (Phase 3): v1 plus accounts, account groups,
 * transfers and exchange rates; every entry belongs to an account.
 *
 * Money is Long minor units (cents). Percent values are Int basis points.
 * Dates are ISO "yyyy-MM-dd" text: it sorts and compares correctly, and a
 * malformed date from an old backup can be kept verbatim instead of being lost.
 *
 * Schema v4 (Phase 5): v3 plus rollover and goal columns on category,
 * rollover_entry, debt and debt_payment.
 *
 * Schema v5 (1.0.0): v4 plus the icon of a category.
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
    foreignKeys = [
        // NO ACTION, not RESTRICT: checked at the end of each statement, so
        // "delete every category" in one statement works with subcategories
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["parent_id"], onDelete = ForeignKey.NO_ACTION)
    ],
    indices = [Index(value = ["name", "archived_at"], unique = true), Index("parent_id")]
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
    /**
     * Set on a subcategory (one level only). Subcategories have no allocation
     * rule of their own: their spending counts toward the parent's budget.
     */
    @ColumnInfo(name = "parent_id") val parentId: Long? = null,
    /** reset | carry | save: what happens to money left when a budget month ends. */
    val rollover: String = "reset",
    /** The savings category for "save" (not a foreign key: a missing one means "carry"). */
    @ColumnInfo(name = "rollover_target") val rolloverTarget: Long? = null,
    @ColumnInfo(name = "rollover_negative") val rolloverNegative: Boolean = false,
    /** Start of the budget month it was turned on in. */
    @ColumnInfo(name = "rollover_from") val rolloverFrom: String? = null,
    @ColumnInfo(name = "goal_target_minor") val goalTargetMinor: Long? = null,
    @ColumnInfo(name = "goal_deadline") val goalDeadline: String? = null,
    @ColumnInfo(name = "goal_before_minor") val goalBeforeMinor: Long = 0,
    /** A key of the icon set; empty = the app picks one that fits the name. */
    val icon: String = "",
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
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index("category_id"), Index("date"), Index("type"), Index("account_id")]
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
    /** The account the money came into or went out of; amounts are in its currency. */
    @ColumnInfo(name = "account_id") val accountId: Long,
    /** Free text, searchable. */
    val note: String = "",
    /** File name of the photo in app-private storage ("" = none). Never in JSON backups. */
    @ColumnInfo(name = "photo_path") val photoPath: String = "",
    /** Place name, typed or looked up once (no coordinates are kept). */
    val place: String = "",
)

/** Optional group of accounts on the Budget screen ("Everyday", "Savings"). */
@Entity(tableName = "account_group")
data class AccountGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    val collapsed: Boolean = false,
)

/**
 * Where money is: a bank account, cash, a card. Balance = starting balance
 * + incomes - expenses + transfers in - transfers out, in [currency].
 * An account with entries is archived instead of deleted.
 */
@Entity(
    tableName = "account",
    foreignKeys = [
        ForeignKey(
            entity = AccountGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["group_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [Index("group_id")]
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** An emoji or a short icon key; empty = the default icon. */
    val icon: String = "",
    /** Index into the chart palette. */
    val color: Int = 0,
    /** ISO 4217 code. Cannot change once the account has entries. */
    val currency: String,
    /** Money already on the account when it was added (not income). */
    @ColumnInfo(name = "starting_balance_minor") val startingBalanceMinor: Long = 0,
    @ColumnInfo(name = "include_in_total") val includeInTotal: Boolean = true,
    @ColumnInfo(name = "group_id") val groupId: Long? = null,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    /** 0 = active, otherwise when it was archived (epoch millis). */
    @ColumnInfo(name = "archived_at") val archivedAt: Long = 0,
)

/**
 * Money moved between two of the user's accounts. Not income, not spending:
 * never part of budgets or stats. Both amounts are kept, each in its
 * account's currency, with the rate used (decimal text, to-units per from-unit).
 */
@Entity(
    tableName = "transfer",
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["from_account"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["to_account"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("from_account"), Index("to_account"), Index("date")]
)
data class TransferEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "from_account") val fromAccount: Long,
    @ColumnInfo(name = "to_account") val toAccount: Long,
    @ColumnInfo(name = "from_amount_minor") val fromAmountMinor: Long,
    @ColumnInfo(name = "to_amount_minor") val toAmountMinor: Long,
    /** Decimal text; "1" when both accounts have the same currency. */
    val rate: String = "1",
    /** ISO yyyy-MM-dd. */
    val date: String,
    val note: String = "",
    val seq: Long = 0,
)

/**
 * An exchange rate: 1 [base] = [rate] [quote], as published for [rateDate].
 * Fetched rows are cached; a manual row ([isManual]) overrides the pair until cleared.
 */
@Entity(tableName = "fx_rate", primaryKeys = ["base", "quote", "rate_date", "is_manual"])
data class FxRateEntity(
    val base: String,
    val quote: String,
    /** Decimal text, never a floating-point number. */
    val rate: String,
    @ColumnInfo(name = "rate_date") val rateDate: String,
    /** Epoch millis when it was fetched or entered. */
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
    @ColumnInfo(name = "is_manual") val isManual: Boolean = false,
)

/** A free label (#trip). Names are unique, ignoring case (checked when saving). */
@Entity(tableName = "tag", indices = [Index(value = ["name"], unique = true)])
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

/** Tags of an entry. */
@Entity(
    tableName = "txn_tag",
    primaryKeys = ["txn_id", "tag_id"],
    foreignKeys = [
        ForeignKey(entity = TxnEntity::class, parentColumns = ["id"], childColumns = ["txn_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tag_id")]
)
data class TxnTagEntity(
    @ColumnInfo(name = "txn_id") val txnId: Long,
    @ColumnInfo(name = "tag_id") val tagId: Long,
)

/**
 * A repeating income or expense. Occurrences are generated up to today, each
 * at most once (see [RecurringOccurrenceEntity]). Editing a rule changes only
 * occurrences after [generatedUntil].
 */
@Entity(
    tableName = "recurring_rule",
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("account_id"), Index("category_id")]
)
data class RecurringRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** [app.flowi.domain.model.TxnType] key. */
    val type: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    /** Expenses only. */
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    /** Incomes only. */
    val source: String = "",
    val description: String = "",
    val note: String = "",
    /** daily | weekly | monthly | yearly */
    val frequency: String,
    /** Every N units (1 = every day/week/month/year). */
    val interval: Int = 1,
    /** Weekly rules: ISO day of week 1 (Monday) … 7. */
    val weekday: Int = 0,
    /** Monthly rules: day of month 1…31, clamped to the month's last day. */
    @ColumnInfo(name = "month_day") val monthDay: Int = 0,
    /** ISO yyyy-MM-dd: the first possible occurrence. */
    @ColumnInfo(name = "start_date") val startDate: String,
    /** ISO yyyy-MM-dd or null: no occurrence after it. */
    @ColumnInfo(name = "end_date") val endDate: String? = null,
    /** At most this many occurrences, or null. */
    @ColumnInfo(name = "max_count") val maxCount: Int? = null,
    /** auto (added at once) | ask (waits in the inbox on Home). */
    val mode: String = "auto",
    /** Every occurrence up to this date (ISO) was handled; null = none yet. */
    @ColumnInfo(name = "generated_until") val generatedUntil: String? = null,
    val paused: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
)

/** Tags put on the entries of a rule. */
@Entity(
    tableName = "rule_tag",
    primaryKeys = ["rule_id", "tag_id"],
    foreignKeys = [
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["id"], childColumns = ["rule_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tag_id")]
)
data class RuleTagEntity(
    @ColumnInfo(name = "rule_id") val ruleId: Long,
    @ColumnInfo(name = "tag_id") val tagId: Long,
)

/**
 * One date of a rule, handled once: the unique (rule_id, occurrence_date)
 * makes catching up after missed days idempotent.
 */
@Entity(
    tableName = "recurring_occurrence",
    foreignKeys = [
        ForeignKey(entity = RecurringRuleEntity::class, parentColumns = ["id"], childColumns = ["rule_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TxnEntity::class, parentColumns = ["id"], childColumns = ["txn_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index(value = ["rule_id", "occurrence_date"], unique = true), Index("txn_id"), Index("status")]
)
data class RecurringOccurrenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "rule_id") val ruleId: Long,
    @ColumnInfo(name = "occurrence_date") val occurrenceDate: String,
    /** added | pending | skipped */
    val status: String,
    /** The entry it created (null while pending, when skipped, or after the entry was deleted). */
    @ColumnInfo(name = "txn_id") val txnId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
)

/** A one-tap entry on Home ("Coffee 3.50 · Food · Card"). Empty amount: the tap opens a prefilled dialog. */
@Entity(
    tableName = "quick_template",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("category_id"), Index("account_id")]
)
data class QuickTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String = "EXPENSE",
    @ColumnInfo(name = "amount_minor") val amountMinor: Long? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    val source: String = "",
    val description: String = "",
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)

@Entity(
    tableName = "template_tag",
    primaryKeys = ["template_id", "tag_id"],
    foreignKeys = [
        ForeignKey(entity = QuickTemplateEntity::class, parentColumns = ["id"], childColumns = ["template_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tag_id")]
)
data class TemplateTagEntity(
    @ColumnInfo(name = "template_id") val templateId: Long,
    @ColumnInfo(name = "tag_id") val tagId: Long,
)

/** A named History filter; [spec] is JSON (see app.flowi.domain.search.TxnFilter). */
@Entity(tableName = "saved_filter")
data class SavedFilterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val spec: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)

/**
 * Money left in a category that was carried into the budget month starting
 * [monthStart] (into [targetId] if set). Stored so past months stay as they were.
 */
@Entity(
    tableName = "rollover_entry",
    primaryKeys = ["category_id", "month_start"],
    foreignKeys = [ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE)],
)
data class RolloverEntity(
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "month_start") val monthStart: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "target_id") val targetId: Long? = null,
    /** The main currency when it was calculated. */
    val currency: String,
    @ColumnInfo(name = "is_fixed") val isFixed: Boolean = false,
)

/** Money borrowed or lent. With an account it changes that account's balance; never income or spending. */
@Entity(
    tableName = "debt",
    foreignKeys = [ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("account_id")]
)
data class DebtEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** true = I owe it, false = it is owed to me. */
    @ColumnInfo(name = "i_owe") val iOwe: Boolean,
    val person: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String,
    val date: String,
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
    val note: String = "",
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    val remind: Boolean = true,
    /** 0 = open, else closed by hand (epoch millis). */
    @ColumnInfo(name = "closed_at") val closedAt: Long = 0,
)

@Entity(
    tableName = "debt_payment",
    foreignKeys = [
        ForeignKey(entity = DebtEntity::class, parentColumns = ["id"], childColumns = ["debt_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("debt_id"), Index("account_id")]
)
data class DebtPaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "debt_id") val debtId: Long,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val date: String,
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    val note: String = "",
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
    /** Main currency, an ISO code (names before schema v2). Totals are shown in it. */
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

    /** Id of the account the last entry was added to (the next one defaults to it). */
    const val LAST_ACCOUNT = "last_account"
    /** Epoch millis of the last successful exchange-rate download. */
    const val RATES_UPDATED = "rates_updated"
    /** JSON {base: {from, to, quotes}}: which daily rates were already downloaded. */
    const val RATES_HISTORY = "rates_history"

    /** "1" while every amount is shown as •••• (device setting; widgets read it too). */
    const val HIDE_AMOUNTS = "hide_amounts"

    // Notifications (device settings: never exported)
    const val NOTIFY_BILLS = "notify_bills"
    const val NOTIFY_BILL_DAYS = "notify_bill_days"
    const val NOTIFY_LOW = "notify_low"
    const val NOTIFY_INBOX = "notify_inbox"
    const val NOTIFY_DEBTS = "notify_debts"
    /** The reset day the stored rollovers were made for. */
    const val ROLLOVER_RESET_DAY = "rollover_reset_day"
    /** "1" after the note about approximate location was shown once. */
    const val PLACE_NOTE_SEEN = "place_note_seen"
    /** Where the user agreed to send entries for reading: "provider:text", "provider:receipt", comma separated. */
    const val AI_ENTRY_CONSENT = "ai_entry_consent"
    /** "1": automatic backups are full ones with photos. */
    const val AUTO_BACKUP_PHOTOS = "auto_backup_photos"
    /** JSON of what was already shown (see NotificationState). */
    const val NOTIFY_STATE = "notify_state"

    /** Order and visibility of the Home screen's parts (see HomeLayout). */
    const val HOME_LAYOUT = "home_layout"
    /** "1" once the first-start pages were shown, or were not needed. */
    const val ONBOARDING_DONE = "onboarding_done"

    /** Settings that belong to the user's data and travel in backups. */
    val DATA_KEYS = listOf(LANGUAGE, THEME, CURRENCY, MONTH_RESET_DAY, AI_PROVIDER, HOME_LAYOUT)
}
