package ca.pkay.rcloneexplorer.workmanager

import androidx.work.Data

/**
 * Persisted follow-up ancestry for chained sync workers. The chain travels in
 * WorkManager input data so a repeated task is rejected even after process
 * death, while fresh manual, scheduled and trigger requests start a new chain.
 */
internal object SyncFollowupChain {
    const val KEY = SyncWorker.FOLLOWUP_CHAIN
    const val MAX_DEPTH = 256

    fun decode(data: Data): List<Long> =
        data.getLongArray(KEY)?.toList().orEmpty()

    fun contains(
        chain: List<Long>,
        taskId: Long,
    ): Boolean = taskId in chain

    /**
     * Returns the chain to attach to a request for the follow-up target of
     * [currentTaskId], or null when the chain is too deep to persist safely.
     */
    fun next(
        chain: List<Long>,
        currentTaskId: Long,
    ): List<Long>? {
        if (chain.size >= MAX_DEPTH) return null
        return chain + currentTaskId
    }
}
