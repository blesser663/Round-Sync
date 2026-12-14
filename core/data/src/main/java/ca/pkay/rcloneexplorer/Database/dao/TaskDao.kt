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

    @Query("DELETE FROM task_table WHERE task_id = :id")
    fun delete(id: Long): Int

    @Query("DELETE FROM task_table")
    fun clear()
}
