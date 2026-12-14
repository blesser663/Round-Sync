package ca.pkay.rcloneexplorer.Database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "trigger_table")
data class TriggerEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "trigger_id")
    val id: Long = 0,
    @ColumnInfo(name = "trigger_title")
    val title: String? = null,
    @ColumnInfo(name = "trigger_enabled")
    val enabled: Int? = null,
    @ColumnInfo(name = "trigger_time")
    val time: Int? = null,
    @ColumnInfo(name = "trigger_weekday")
    val weekdays: Int? = null,
    @ColumnInfo(name = "trigger_target")
    val target: Long? = null,
    @ColumnInfo(name = "trigger_type", defaultValue = "0")
    val type: Int? = null
)
