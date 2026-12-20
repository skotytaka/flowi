package app.flowi.data.db

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.execSQL
import app.flowi.domain.currency.Currencies

/** Name of the account created for existing entries (and on a fresh install), per app language. */
object DefaultAccount {
    val NAMES = linkedMapOf(
        "en" to "Main", "uk" to "Основний", "de" to "Hauptkonto", "ar" to "الحساب الرئيسي", "zh" to "主账户",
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

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2)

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
