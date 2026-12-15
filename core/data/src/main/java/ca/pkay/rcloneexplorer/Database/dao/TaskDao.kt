package ca.pkay.rcloneexplorer.Database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import ca.pkay.rcloneexplorer.Database.entity.TaskEntity

@Dao
interface TaskDao {
    @Query("SELECT * FROM task_table ORDER BY task_id ASC")
    fun all(): List<TaskEntity>

    @Query("SELECT * FROM task_table WHERE task_id = :id")
    fun get(id: Long): TaskEntity?

    @Insert
    fun insert(entity: TaskEntity): Long

    @Update
    fun update(entity: TaskEntity)

    /**
     * Atomically transitions the direction only when the row still matches the
     * expected direction and synchronization identity. `IS` keeps nullable
     * filter bindings null-safe; columns are normalized like the entity mapper.
     */
    @Suppress("LongParameterList")
    @Query(
        "UPDATE task_table SET task_direction = :newDirection " +
            "WHERE task_id = :id AND COALESCE(task_direction, 0) = :expectedDirection " +
            "AND COALESCE(task_remote_id, '') = :expectedRemoteId " +
            "AND COALESCE(task_remote_type, 0) = :expectedRemoteType " +
            "AND COALESCE(task_remote_path, '') = :expectedRemotePath " +
            "AND COALESCE(task_local_path, '') = :expectedLocalPath " +
            "AND COALESCE(task_use_md5sum, 0) = :expectedMd5sum " +
            "AND task_filter_id IS :expectedFilterId " +
            "AND COALESCE(task_delete_excluded, 0) = :expectedDeleteExcluded",
    )
    fun updateDirectionIfCurrent(
        id: Long,
        expectedDirection: Int,
        newDirection: Int,
        expectedRemoteId: String,
        expectedRemoteType: Int,
        expectedRemotePath: String,
        expectedLocalPath: String,
        expectedMd5sum: Int,
        expectedFilterId: Long?,
        expectedDeleteExcluded: Int,
    ): Int

    /**
     * Updates editor-owned fields without touching `task_direction`, so a
     * concurrent initial-to-incremental transition is preserved.
     */
    @Suppress("LongParameterList")
    @Query(
        "UPDATE task_table SET " +
            "task_title = :title, " +
            "task_remote_id = :remoteId, " +
            "task_remote_type = :remoteType, " +
            "task_remote_path = :remotePath, " +
            "task_local_path = :localPath, " +
            "task_use_md5sum = :md5sum, " +
            "task_use_only_wifi = :wifiOnly, " +
            "task_filter_id = :filterId, " +
            "task_delete_excluded = :deleteExcluded, " +
            "task_onFailFollowupTask = :onFailFollowup, " +
            "task_onSuccessFollowupTask = :onSuccessFollowup " +
            "WHERE task_id = :id",
    )
    fun updatePreservingDirection(
        id: Long,
        title: String?,
        remoteId: String?,
        remoteType: Int?,
        remotePath: String?,
        localPath: String?,
        md5sum: Int?,
        wifiOnly: Int?,
        filterId: Long?,
        deleteExcluded: Int?,
        onFailFollowup: Long?,
        onSuccessFollowup: Long?,
    ): Int

    @Query("DELETE FROM task_table WHERE task_id = :id")
    fun delete(id: Long): Int

    @Query("DELETE FROM task_table")
    fun clear()
}
