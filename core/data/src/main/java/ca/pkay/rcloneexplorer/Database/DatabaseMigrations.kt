package ca.pkay.rcloneexplorer.Database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLES_TASKS
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLE_FILTERS
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLE_TRIGGER
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_DELETE_EXCLUDED
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_FILTER_ID
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_FOLLOWUPS_FAIL
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_FOLLOWUPS_SUCCESS
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_MD5
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_WIFI
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TRIGGER_ADD_TYPE

/** Upgrades databases created by the pre-Room SQLiteOpenHelper. */
internal object DatabaseMigrations {
    val MIGRATION_1_2 =
        object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_CREATE_TABLE_TRIGGER)
            }
        }

    val MIGRATION_2_3 =
        object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_UPDATE_TASK_ADD_MD5)
                db.execSQL(SQL_UPDATE_TASK_ADD_WIFI)
            }
        }

    val MIGRATION_3_4 =
        object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_UPDATE_TRIGGER_ADD_TYPE)
            }
        }

    val MIGRATION_4_5 =
        object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_CREATE_TABLE_FILTERS)
                db.execSQL(SQL_UPDATE_TASK_ADD_FILTER_ID)
                db.execSQL(SQL_UPDATE_TASK_ADD_DELETE_EXCLUDED)
            }
        }

    val MIGRATION_5_6 =
        object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_UPDATE_TASK_ADD_FOLLOWUPS_FAIL)
                db.execSQL(SQL_UPDATE_TASK_ADD_FOLLOWUPS_SUCCESS)
            }
        }

    val MIGRATION_6_7 =
        object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Recreate tables with the schema Room expects while copying all rows and
                // dropping references that no longer point at existing rows.
                db.execSQL("ALTER TABLE `filter_table` RENAME TO `filter_table_legacy`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `filter_table` " +
                        "(`filter_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`filter_title` TEXT, `filter_filters` TEXT)",
                )
                db.execSQL(
                    "INSERT INTO `filter_table` (`filter_id`, `filter_title`, `filter_filters`) " +
                        "SELECT `filter_id`, `filter_title`, `filter_filters` FROM `filter_table_legacy`",
                )

                db.execSQL("ALTER TABLE `trigger_table` RENAME TO `trigger_table_legacy`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `trigger_table` " +
                        "(`trigger_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`trigger_title` TEXT, `trigger_enabled` INTEGER, `trigger_time` INTEGER, " +
                        "`trigger_weekday` INTEGER, `trigger_target` INTEGER, " +
                        "`trigger_type` INTEGER DEFAULT 0)",
                )
                db.execSQL(
                    "INSERT INTO `trigger_table` (`trigger_id`, `trigger_title`, `trigger_enabled`, " +
                        "`trigger_time`, `trigger_weekday`, `trigger_target`, `trigger_type`) " +
                        "SELECT `trigger_id`, `trigger_title`, `trigger_enabled`, `trigger_time`, " +
                        "`trigger_weekday`, " +
                        "CASE WHEN `trigger_target` IN (SELECT `task_id` FROM `task_table`) " +
                        "THEN `trigger_target` ELSE NULL END, " +
                        "`trigger_type` FROM `trigger_table_legacy`",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `task_table_new` " +
                        "(`task_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `task_title` TEXT, " +
                        "`task_remote_id` TEXT, `task_remote_type` INTEGER, `task_remote_path` TEXT, " +
                        "`task_local_path` TEXT, `task_direction` INTEGER, `task_use_md5sum` INTEGER, " +
                        "`task_use_only_wifi` INTEGER, `task_filter_id` INTEGER, " +
                        "`task_delete_excluded` INTEGER, `task_onFailFollowupTask` INTEGER, " +
                        "`task_onSuccessFollowupTask` INTEGER, " +
                        "FOREIGN KEY(`task_filter_id`) REFERENCES `filter_table`(`filter_id`) " +
                        "ON UPDATE NO ACTION ON DELETE SET NULL )",
                )
                db.execSQL(
                    "INSERT INTO `task_table_new` (`task_id`, `task_title`, `task_remote_id`, " +
                        "`task_remote_type`, `task_remote_path`, `task_local_path`, `task_direction`, " +
                        "`task_use_md5sum`, `task_use_only_wifi`, `task_filter_id`, " +
                        "`task_delete_excluded`, `task_onFailFollowupTask`, " +
                        "`task_onSuccessFollowupTask`) " +
                        "SELECT `task_id`, `task_title`, `task_remote_id`, `task_remote_type`, " +
                        "`task_remote_path`, `task_local_path`, `task_direction`, `task_use_md5sum`, " +
                        "`task_use_only_wifi`, " +
                        "CASE WHEN `task_filter_id` IN (SELECT `filter_id` FROM `filter_table`) " +
                        "THEN `task_filter_id` ELSE NULL END, " +
                        "`task_delete_excluded`, " +
                        "CASE WHEN `task_onFailFollowupTask` = -1 OR `task_onFailFollowupTask` IN " +
                        "(SELECT `task_id` FROM `task_table`) " +
                        "THEN `task_onFailFollowupTask` ELSE NULL END, " +
                        "CASE WHEN `task_onSuccessFollowupTask` = -1 OR " +
                        "`task_onSuccessFollowupTask` IN (SELECT `task_id` FROM `task_table`) " +
                        "THEN `task_onSuccessFollowupTask` ELSE NULL END " +
                        "FROM `task_table`",
                )
                db.execSQL("DROP TABLE `task_table`")
                db.execSQL("DROP TABLE `filter_table_legacy`")
                db.execSQL("DROP TABLE `trigger_table_legacy`")
                db.execSQL("ALTER TABLE `task_table_new` RENAME TO `task_table`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_task_table_task_filter_id` " +
                        "ON `task_table` (`task_filter_id`)",
                )
            }
        }

    val ALL =
        arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
        )
}
