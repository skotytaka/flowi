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
    entities = [CategoryEntity::class, TxnEntity::class, SettingEntity::class],
    version = 1,
    exportSchema = true
)
abstract class FlowiDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun txnDao(): TxnDao
    abstract fun settingDao(): SettingDao

    companion object {
        const val NAME = "flowi.db"

        @Volatile private var instance: FlowiDatabase? = null

        fun get(context: Context): FlowiDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, FlowiDatabase::class.java, NAME
                ).build().also { instance = it }
            }
    }
}
