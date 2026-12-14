package ca.pkay.rcloneexplorer

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Repository boundary for the local task, trigger and filter database. */
internal class LocalDataRepository(context: Context) {
    private val appContext = context.applicationContext
    private val database = DatabaseHandler(appContext)

    suspend fun allTasks(): List<Task> = io { database.allTasks.toList() }

    suspend fun getTask(id: Long): Task? = io { database.getTask(id) }

    suspend fun createTask(task: Task, withId: Boolean = false): Task =
        io { database.createTask(task, withId) }

    suspend fun updateTask(task: Task) = io { database.updateTask(task) }

    suspend fun deleteTask(id: Long): Int = io { database.deleteTask(id) }

    suspend fun allTriggers(): List<Trigger> = io { database.allTrigger.toList() }

    suspend fun getTrigger(id: Long): Trigger? = io { database.getTrigger(id) }

    suspend fun createTrigger(trigger: Trigger, withId: Boolean = false): Trigger =
        io { database.createTrigger(trigger, withId) }

    suspend fun updateTrigger(trigger: Trigger) = io { database.updateTrigger(trigger) }

    suspend fun deleteTrigger(id: Long): Int = io { database.deleteTrigger(id) }

    suspend fun allFilters(): List<Filter> = io { database.allFilters.toList() }

    suspend fun getFilter(id: Long): Filter? = io { database.getFilter(id) }

    suspend fun createFilter(filter: Filter, withId: Boolean = false): Filter =
        io { database.createFilter(filter, withId) }

    suspend fun updateFilter(filter: Filter) = io { database.updateFilter(filter) }

    suspend fun deleteFilter(id: Long): Int = io { database.deleteFilter(id) }

    suspend fun taskAndTriggerSnapshot(): Pair<Boolean, List<Trigger>> = io {
        database.allTasks.isNotEmpty() to database.allTrigger.toList()
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}
