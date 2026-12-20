package ca.pkay.rcloneexplorer.Database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import ca.pkay.rcloneexplorer.Database.entity.FilterEntity

@Dao
interface FilterDao {
    @Query("SELECT * FROM filter_table ORDER BY filter_id ASC")
    fun all(): List<FilterEntity>

    @Query("SELECT * FROM filter_table WHERE filter_id = :id")
    fun get(id: Long): FilterEntity?

    @Insert
    fun insert(entity: FilterEntity): Long

    @Update
    fun update(entity: FilterEntity): Int

    @Query("DELETE FROM filter_table WHERE filter_id = :id")
    fun delete(id: Long): Int

    @Query("DELETE FROM filter_table")
    fun clear()
}
