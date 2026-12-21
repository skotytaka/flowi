package app.flowi.data.db

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.execSQL
import app.flowi.domain.currency.Currencies

/** Name of the account created for existing entries (and on a fresh install), per app language. */
object DefaultAccount {
    val NAMES = linkedMapOf(
        "en" to "Main", "uk" to "Основний", "de" to "Hauptkonto", "ar" to "الحساب الرئيسي", "zh" to "主账户", "sk" to "Hlavný",
    )
    fun name(language: String?): String = NAMES[language] ?: NAMES.getValue("en")
}

/**
 * Hand-written migrations, each a list of plain SQL statements so the same
 * steps run through Room's SupportSQLite path (the app) and the driver path
 * (MigrationTestHelper). Never destructive.
 */
object Migrations {

    /**
     * v1 → v2: accounts, account groups, transfers, exchange rates.
     * - one default account (id 1), named in the app language, in the main
     *   currency, starting balance 0, counted in the total;
     * - every entry is assigned to it (txn is rebuilt with account_id NOT NULL);
     * - the currency setting moves from names ("Euro") to ISO codes ("EUR").
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) = statements1to2().forEach { db.execSQL(it) }
        override fun migrate(connection: SQLiteConnection) = statements1to2().forEach { connection.execSQL(it) }
    }

    /**
     * v2 → v3: recurring rules and occurrences, tags, subcategories, quick-add
     * favourites, saved filters; a note, photo and place on every entry.
     * Only adds: existing rows and ids are untouched (new columns are empty,
     * every category stays top-level).
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) = statements2to3().forEach { db.execSQL(it) }
        override fun migrate(connection: SQLiteConnection) = statements2to3().forEach { connection.execSQL(it) }
    }

    /** v3 → v4: rollover and goal columns on category (off), carried months, debts. Only adds. */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) = statements3to4().forEach { db.execSQL(it) }
        override fun migrate(connection: SQLiteConnection) = statements3to4().forEach { connection.execSQL(it) }
    }

    /** v4 → v5: the icon of a category, empty (chosen by the name). Only adds. */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) = statements4to5().forEach { db.execSQL(it) }
        override fun migrate(connection: SQLiteConnection) = statements4to5().forEach { connection.execSQL(it) }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)

    fun statements4to5(): List<String> = listOf("ALTER TABLE `category` ADD COLUMN `icon` TEXT NOT NULL DEFAULT ''")

    fun statements3to4(): List<String> = listOf(
        "ALTER TABLE `category` ADD COLUMN `rollover` TEXT NOT NULL DEFAULT 'reset'",
        "ALTER TABLE `category` ADD COLUMN `rollover_target` INTEGER",
        "ALTER TABLE `category` ADD COLUMN `rollover_negative` INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE `category` ADD COLUMN `rollover_from` TEXT",
        "ALTER TABLE `category` ADD COLUMN `goal_target_minor` INTEGER",
        "ALTER TABLE `category` ADD COLUMN `goal_deadline` TEXT",
        "ALTER TABLE `category` ADD COLUMN `goal_before_minor` INTEGER NOT NULL DEFAULT 0",
        "CREATE TABLE IF NOT EXISTS `rollover_entry` (`category_id` INTEGER NOT NULL, `month_start` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `target_id` INTEGER, `currency` TEXT NOT NULL, `is_fixed` INTEGER NOT NULL, PRIMARY KEY(`category_id`, `month_start`), FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `debt` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `i_owe` INTEGER NOT NULL, `person` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `date` TEXT NOT NULL, `due_date` TEXT, `note` TEXT NOT NULL, `account_id` INTEGER, `remind` INTEGER NOT NULL, `closed_at` INTEGER NOT NULL, FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
        "CREATE INDEX IF NOT EXISTS `index_debt_account_id` ON `debt` (`account_id`)",
        "CREATE TABLE IF NOT EXISTS `debt_payment` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `debt_id` INTEGER NOT NULL, `amount_minor` INTEGER NOT NULL, `date` TEXT NOT NULL, `account_id` INTEGER, `note` TEXT NOT NULL, FOREIGN KEY(`debt_id`) REFERENCES `debt`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
        "CREATE INDEX IF NOT EXISTS `index_debt_payment_debt_id` ON `debt_payment` (`debt_id`)",
        "CREATE INDEX IF NOT EXISTS `index_debt_payment_account_id` ON `debt_payment` (`account_id`)",
    )

    fun statements2to3(): List<String> = listOf(
            "ALTER TABLE `category` ADD COLUMN `parent_id` INTEGER REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION",
            "CREATE INDEX IF NOT EXISTS `index_category_parent_id` ON `category` (`parent_id`)",
            "ALTER TABLE `txn` ADD COLUMN `note` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `txn` ADD COLUMN `photo_path` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `txn` ADD COLUMN `place` TEXT NOT NULL DEFAULT ''",
            "CREATE TABLE IF NOT EXISTS `tag` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_tag_name` ON `tag` (`name`)",
            "CREATE TABLE IF NOT EXISTS `txn_tag` (`txn_id` INTEGER NOT NULL, `tag_id` INTEGER NOT NULL, PRIMARY KEY(`txn_id`, `tag_id`), FOREIGN KEY(`txn_id`) REFERENCES `txn`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tag_id`) REFERENCES `tag`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_txn_tag_tag_id` ON `txn_tag` (`tag_id`)",
            "CREATE TABLE IF NOT EXISTS `recurring_rule` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `account_id` INTEGER NOT NULL, `category_id` INTEGER, `source` TEXT NOT NULL, `description` TEXT NOT NULL, `note` TEXT NOT NULL, `frequency` TEXT NOT NULL, `interval` INTEGER NOT NULL, `weekday` INTEGER NOT NULL, `month_day` INTEGER NOT NULL, `start_date` TEXT NOT NULL, `end_date` TEXT, `max_count` INTEGER, `mode` TEXT NOT NULL, `generated_until` TEXT, `paused` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
            "CREATE INDEX IF NOT EXISTS `index_recurring_rule_account_id` ON `recurring_rule` (`account_id`)",
            "CREATE INDEX IF NOT EXISTS `index_recurring_rule_category_id` ON `recurring_rule` (`category_id`)",
            "CREATE TABLE IF NOT EXISTS `rule_tag` (`rule_id` INTEGER NOT NULL, `tag_id` INTEGER NOT NULL, PRIMARY KEY(`rule_id`, `tag_id`), FOREIGN KEY(`rule_id`) REFERENCES `recurring_rule`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tag_id`) REFERENCES `tag`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_rule_tag_tag_id` ON `rule_tag` (`tag_id`)",
            "CREATE TABLE IF NOT EXISTS `recurring_occurrence` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `rule_id` INTEGER NOT NULL, `occurrence_date` TEXT NOT NULL, `status` TEXT NOT NULL, `txn_id` INTEGER, `created_at` INTEGER NOT NULL, FOREIGN KEY(`rule_id`) REFERENCES `recurring_rule`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`txn_id`) REFERENCES `txn`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_occurrence_rule_id_occurrence_date` ON `recurring_occurrence` (`rule_id`, `occurrence_date`)",
            "CREATE INDEX IF NOT EXISTS `index_recurring_occurrence_txn_id` ON `recurring_occurrence` (`txn_id`)",
            "CREATE INDEX IF NOT EXISTS `index_recurring_occurrence_status` ON `recurring_occurrence` (`status`)",
            "CREATE TABLE IF NOT EXISTS `quick_template` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount_minor` INTEGER, `category_id` INTEGER, `account_id` INTEGER, `source` TEXT NOT NULL, `description` TEXT NOT NULL, `sort_order` INTEGER NOT NULL, FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            "CREATE INDEX IF NOT EXISTS `index_quick_template_category_id` ON `quick_template` (`category_id`)",
            "CREATE INDEX IF NOT EXISTS `index_quick_template_account_id` ON `quick_template` (`account_id`)",
            "CREATE TABLE IF NOT EXISTS `template_tag` (`template_id` INTEGER NOT NULL, `tag_id` INTEGER NOT NULL, PRIMARY KEY(`template_id`, `tag_id`), FOREIGN KEY(`template_id`) REFERENCES `quick_template`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tag_id`) REFERENCES `tag`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_template_tag_tag_id` ON `template_tag` (`tag_id`)",
            "CREATE TABLE IF NOT EXISTS `saved_filter` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `spec` TEXT NOT NULL, `sort_order` INTEGER NOT NULL)",
    )

    private fun q(s: String) = "'" + s.replace("'", "''") + "'"

    fun statements1to2(): List<String> {
        val currencyCase = Currencies.LEGACY_NAMES.entries.joinToString(" ") { (n, c) -> "WHEN ${q(n)} THEN ${q(c)}" }
        val nameCase = DefaultAccount.NAMES.entries.joinToString(" ") { (l, n) -> "WHEN ${q(l)} THEN ${q(n)}" }
        val codes = Currencies.codes.joinToString(",") { q(it) }
        return listOf(
            "CREATE TABLE IF NOT EXISTS `account_group` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `sort_order` INTEGER NOT NULL, `collapsed` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `account` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `icon` TEXT NOT NULL, `color` INTEGER NOT NULL, `currency` TEXT NOT NULL, `starting_balance_minor` INTEGER NOT NULL, `include_in_total` INTEGER NOT NULL, `group_id` INTEGER, `sort_order` INTEGER NOT NULL, `archived_at` INTEGER NOT NULL, FOREIGN KEY(`group_id`) REFERENCES `account_group`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            "CREATE INDEX IF NOT EXISTS `index_account_group_id` ON `account` (`group_id`)",
            "CREATE TABLE IF NOT EXISTS `transfer` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `from_account` INTEGER NOT NULL, `to_account` INTEGER NOT NULL, `from_amount_minor` INTEGER NOT NULL, `to_amount_minor` INTEGER NOT NULL, `rate` TEXT NOT NULL, `date` TEXT NOT NULL, `note` TEXT NOT NULL, `seq` INTEGER NOT NULL, FOREIGN KEY(`from_account`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`to_account`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
            "CREATE INDEX IF NOT EXISTS `index_transfer_from_account` ON `transfer` (`from_account`)",
            "CREATE INDEX IF NOT EXISTS `index_transfer_to_account` ON `transfer` (`to_account`)",
            "CREATE INDEX IF NOT EXISTS `index_transfer_date` ON `transfer` (`date`)",
            "CREATE TABLE IF NOT EXISTS `fx_rate` (`base` TEXT NOT NULL, `quote` TEXT NOT NULL, `rate` TEXT NOT NULL, `rate_date` TEXT NOT NULL, `fetched_at` INTEGER NOT NULL, `is_manual` INTEGER NOT NULL, PRIMARY KEY(`base`, `quote`, `rate_date`, `is_manual`))",
            // currency names → ISO codes
            "UPDATE `setting` SET `value` = CASE `value` $currencyCase ELSE `value` END WHERE `key` = 'currency'",
            // the default account
            "INSERT INTO `account` (`id`, `name`, `icon`, `color`, `currency`, `starting_balance_minor`, `include_in_total`, `group_id`, `sort_order`, `archived_at`) " +
                "VALUES (1, " +
                "CASE (SELECT `value` FROM `setting` WHERE `key` = 'language') $nameCase ELSE ${q(DefaultAccount.name("en"))} END, " +
                "'', 0, " +
                "COALESCE((SELECT `value` FROM `setting` WHERE `key` = 'currency' AND `value` IN ($codes)), ${q(Currencies.DEFAULT)}), " +
                "0, 1, NULL, 0, 0)",
            // txn gets account_id NOT NULL with a foreign key: rebuild the table, ids unchanged
            "CREATE TABLE IF NOT EXISTS `txn_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `category_id` INTEGER, `source` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `description` TEXT NOT NULL, `date` TEXT NOT NULL, `split_group` TEXT NOT NULL, `seq` INTEGER NOT NULL, `account_id` INTEGER NOT NULL, FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
            "INSERT INTO `txn_new` (`id`, `type`, `category_id`, `source`, `amount_minor`, `description`, `date`, `split_group`, `seq`, `account_id`) " +
                "SELECT `id`, `type`, `category_id`, `source`, `amount_minor`, `description`, `date`, `split_group`, `seq`, 1 FROM `txn`",
            "DROP TABLE `txn`",
            "ALTER TABLE `txn_new` RENAME TO `txn`",
            "CREATE INDEX IF NOT EXISTS `index_txn_category_id` ON `txn` (`category_id`)",
            "CREATE INDEX IF NOT EXISTS `index_txn_date` ON `txn` (`date`)",
            "CREATE INDEX IF NOT EXISTS `index_txn_type` ON `txn` (`type`)",
            "CREATE INDEX IF NOT EXISTS `index_txn_account_id` ON `txn` (`account_id`)",
        )
    }
}
