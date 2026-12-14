package ca.pkay.rcloneexplorer.Database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "filter_table")
data class FilterEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "filter_id")
    val id: Long = 0,
    @ColumnInfo(name = "filter_title")
    val title: String? = null,
    @ColumnInfo(name = "filter_filters")
    val filters: String? = null
)
