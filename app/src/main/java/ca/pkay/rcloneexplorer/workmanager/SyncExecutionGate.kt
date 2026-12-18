package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Serializes concurrent work for the same persistent task without chaining
 * WorkManager requests together. A failed or cancelled run releases the lock so
 * later queued runs still execute.
 */
internal object SyncExecutionGate {
    private class TaskLock {
        val mutex = Mutex()
        var users = 0
    }

    private val locks = ConcurrentHashMap<Long, TaskLock>()

    internal fun activeLockCount(): Int = locks.size

    suspend fun <T> withTaskLock(
        taskID: Long,
        block: suspend () -> T,
    ): T {
        val lock =
            locks.compute(taskID) { _, existing ->
                val selected = existing ?: TaskLock()
                selected.users++
                selected
            }!!
        try {
            return lock.mutex.withLock { block() }
        } finally {
            locks.compute(taskID) { _, existing ->
                if (existing !== lock) {
                    return@compute existing
                }
                lock.users--
                if (lock.users == 0) null else lock
            }
        }
    }
}
