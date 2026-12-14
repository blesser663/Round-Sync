package ca.pkay.rcloneexplorer.Services

import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.annotation.MainThread
import ca.pkay.rcloneexplorer.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Accepts automation requests. WorkManager owns the actual transfers. */
class SyncService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val starts = SyncServiceStarts { startId -> stopSelf(startId) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        serviceScope.launch {
            starts.handle(startId) { handleIntent(intent) }
        }
        return START_NOT_STICKY
    }

    private suspend fun handleIntent(intent: Intent?) {
        if (intent?.action != "START_TASK" || !intent.hasExtra("task")) return
        val taskId = intent.getIntExtra("task", -1).toLong()
        withContext(Dispatchers.IO) {
            val container = application.appContainer
            val task = container.dataRepository.getTask(taskId) ?: return@withContext
            container.syncManager.queue(task)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

/** Android only honors stopSelf for the latest start ID. Requests can finish in any order. */
internal class SyncServiceStarts(
    private val stop: (Int) -> Unit,
) {
    private var pending = 0
    private var latestStartId = 0

    @MainThread
    suspend fun handle(
        startId: Int,
        request: suspend () -> Unit,
    ) {
        latestStartId = startId
        pending++
        try {
            request()
        } finally {
            pending--
            if (pending == 0) stop(latestStartId)
        }
    }
}
