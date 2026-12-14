package ca.pkay.rcloneexplorer.Database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import ca.pkay.rcloneexplorer.Database.dao.FilterDao
import ca.pkay.rcloneexplorer.Database.dao.TaskDao
import ca.pkay.rcloneexplorer.Database.dao.TriggerDao
import ca.pkay.rcloneexplorer.Database.entity.FilterEntity
import ca.pkay.rcloneexplorer.Database.entity.TaskEntity
import ca.pkay.rcloneexplorer.Database.entity.TriggerEntity

@Database(
    entities = [TaskEntity::class, TriggerEntity::class, FilterEntity::class],
    version = AppDatabase.VERSION,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun triggerDao(): TriggerDao
    abstract fun filterDao(): FilterDao

    companion object {
        const val VERSION = 7
        const val NAME = DatabaseInfo.DATABASE_NAME

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    NAME
                )
                    .addMigrations(*DatabaseMigrations.ALL)
                    // Legacy callers still perform synchronous queries. Remove this
                    // once all database access has moved to coroutines.
                    .allowMainThreadQueries()
                    .build()
                    .also { instance = it }
            }
        }

        /** Test hook to release the process-wide instance. */
        internal fun clearInstanceForTest() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }
    }
}
