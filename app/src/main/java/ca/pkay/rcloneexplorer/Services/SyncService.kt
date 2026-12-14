package ca.pkay.rcloneexplorer.Services

import android.app.Service
import android.content.Intent
import android.os.IBinder
import ca.pkay.rcloneexplorer.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * This service is only meant to provide other apps
 * the ability to start a task.
 * Do not actually implement any sync changes, they only belong in the SyncManager/Worker!
 */
class SyncService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            serviceScope.launch {
                try {
                    handleIntent(intent)
                } finally {
                    stopSelf(startId)
                }
            }
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private suspend fun handleIntent(intent: Intent) {
        val action = intent.action
        val taskId = intent.getIntExtra("task", -1)
        if (action == "START_TASK") {
            val tasks = application.appContainer.dataRepository.allTasks()
            for (task in tasks) {
                if (task.id == taskId.toLong()) {
                    application.appContainer.syncManager.queue(task)
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
