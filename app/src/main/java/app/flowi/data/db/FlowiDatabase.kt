package app.flowi.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Flowi's Room database. Every schema change must:
 *  1. bump [version],
 *  2. ship an exported schema in app/schemas/ (done by the Room Gradle plugin),
 *  3. add a Migration with a test in androidTest/test.
 * Destructive migration is never enabled: losing user data is not an option.
 */
@Database(
    entities = [
        CategoryEntity::class, TxnEntity::class, SettingEntity::class,
        AccountGroupEntity::class, AccountEntity::class, TransferEntity::class, FxRateEntity::class,
        TagEntity::class, TxnTagEntity::class, RecurringRuleEntity::class, RuleTagEntity::class,
        RecurringOccurrenceEntity::class, QuickTemplateEntity::class, TemplateTagEntity::class, SavedFilterEntity::class,
        RolloverEntity::class, DebtEntity::class, DebtPaymentEntity::class,
    ],
    version = 4,
    exportSchema = true
)
abstract class FlowiDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun txnDao(): TxnDao
    abstract fun settingDao(): SettingDao
    abstract fun accountDao(): AccountDao
    abstract fun transferDao(): TransferDao
    abstract fun fxRateDao(): FxRateDao
    abstract fun tagDao(): TagDao
    abstract fun recurringDao(): RecurringDao
    abstract fun templateDao(): TemplateDao
    abstract fun savedFilterDao(): SavedFilterDao
    abstract fun planDao(): PlanDao

    companion object {
        const val NAME = "flowi.db"

        @Volatile private var instance: FlowiDatabase? = null

        fun get(context: Context): FlowiDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, FlowiDatabase::class.java, NAME
                ).addMigrations(*Migrations.ALL).build().also { instance = it }
            }
    }
}
