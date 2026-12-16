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
        starts.started(startId)
        serviceScope.launch {
            try {
                handleIntent(intent)
            } finally {
                starts.finished()
            }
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
    private val lock = Any()
    private var pending = 0
    private var latestStartId = 0

    /** Registers a start synchronously before asynchronous work is launched. */
    fun started(startId: Int) {
        synchronized(lock) {
            latestStartId = startId
            pending++
        }
    }

    /** Marks a registered start complete and stops only after the last active start finishes. */
    fun finished() {
        val stopId =
            synchronized(lock) {
                pending--
                if (pending == 0) latestStartId else null
            }
        if (stopId != null) stop(stopId)
    }

    /**
     * Returns the latest start ID only while no start is pending. Callers on the main thread
     * re-check this after posting so a late finish can never stop a newer service start.
     */
    fun latestStopIdIfIdle(): Int? =
        synchronized(lock) {
            if (pending == 0) latestStartId else null
        }

    /**
     * Returns the latest start ID even while starts are still pending. Callers on the main thread
     * re-check session ownership before stopping so Android accepts the request.
     */
    fun latestStopId(): Int? =
        synchronized(lock) {
            latestStartId.takeIf { it > 0 }
        }

    suspend fun handle(
        startId: Int,
        request: suspend () -> Unit,
    ) {
        started(startId)
        try {
            request()
        } finally {
            finished()
        }
    }
}
