package ca.pkay.rcloneexplorer.Database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "task_table",
    foreignKeys = [
        ForeignKey(
            entity = FilterEntity::class,
            parentColumns = ["filter_id"],
            childColumns = ["task_filter_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["task_filter_id"])],
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "task_id")
    val id: Long = 0,
    @ColumnInfo(name = "task_title")
    val title: String? = null,
    @ColumnInfo(name = "task_remote_id")
    val remoteId: String? = null,
    @ColumnInfo(name = "task_remote_type")
    val remoteType: Int? = null,
    @ColumnInfo(name = "task_remote_path")
    val remotePath: String? = null,
    @ColumnInfo(name = "task_local_path")
    val localPath: String? = null,
    @ColumnInfo(name = "task_direction")
    val direction: Int? = null,
    @ColumnInfo(name = "task_use_md5sum")
    val md5sum: Int? = null,
    @ColumnInfo(name = "task_use_only_wifi")
    val wifiOnly: Int? = null,
    @ColumnInfo(name = "task_filter_id")
    val filterId: Long? = null,
    @ColumnInfo(name = "task_delete_excluded")
    val deleteExcluded: Int? = null,
    @ColumnInfo(name = "task_onFailFollowupTask")
    val onFailFollowup: Long? = null,
    @ColumnInfo(name = "task_onSuccessFollowupTask")
    val onSuccessFollowup: Long? = null,
    @ColumnInfo(name = "task_remote_root_mode")
    val remoteRootMode: Int? = null,
)
