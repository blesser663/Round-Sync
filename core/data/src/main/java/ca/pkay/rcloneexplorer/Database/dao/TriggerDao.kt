package ca.pkay.rcloneexplorer.Database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import ca.pkay.rcloneexplorer.Database.entity.TriggerEntity

@Dao
interface TriggerDao {
    @Query("SELECT * FROM trigger_table ORDER BY trigger_id ASC")
    fun all(): List<TriggerEntity>

    @Query("SELECT * FROM trigger_table WHERE trigger_id = :id")
    fun get(id: Long): TriggerEntity?

    @Insert
    fun insert(entity: TriggerEntity): Long

    @Update
    fun update(entity: TriggerEntity): Int

    @Query("UPDATE trigger_table SET trigger_enabled = :enabled WHERE trigger_id = :id")
    fun updateEnabled(
        id: Long,
        enabled: Int,
    ): Int

    @Query(
        "UPDATE trigger_table SET trigger_enabled = 0, trigger_target = :neutralTarget " +
            "WHERE trigger_target = :targetId",
    )
    fun detachFromTarget(
        targetId: Long,
        neutralTarget: Long,
    ): Int

    @Query("DELETE FROM trigger_table WHERE trigger_id = :id")
    fun delete(id: Long): Int

    @Query("DELETE FROM trigger_table")
    fun clear()
}
