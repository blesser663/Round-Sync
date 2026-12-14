package ca.pkay.rcloneexplorer

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Repository boundary for the local task and trigger database. */
internal class LocalDataRepository(context: Context) {
    private val appContext = context.applicationContext
    private val database = DatabaseHandler(appContext)

    suspend fun allTasks(): List<Task> = withContext(Dispatchers.IO) {
        database.allTasks.toList()
    }

    suspend fun allTriggers(): List<Trigger> = withContext(Dispatchers.IO) {
        database.allTrigger.toList()
    }

    suspend fun taskAndTriggerSnapshot(): Pair<Boolean, List<Trigger>> = withContext(Dispatchers.IO) {
        database.allTasks.isNotEmpty() to database.allTrigger.toList()
    }
}
