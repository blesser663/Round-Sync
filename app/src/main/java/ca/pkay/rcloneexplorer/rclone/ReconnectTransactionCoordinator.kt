package ca.pkay.rcloneexplorer.rclone

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Serializes reconnect attempts with configuration transactions while keeping state transitions
 * free of user callbacks. [reconnectLock] is only held for state transitions and is never held
 * across suspension or [block]. The block runs in a coroutine tied to the attempt's job;
 * superseding cancels that job and destroys the process before waiting for the transaction lock,
 * and cancelling an attempt before its block coroutine starts prevents the block from running.
 */
internal class ReconnectTransactionCoordinator(
    private val startProcess: (RemoteItem) -> Process?,
) {
    private class ReconnectAttempt(
        val generation: Long,
        val process: Process,
        val job: Job,
    )

    private val reconnectLock = Any()
    private var reconnectGeneration = 0L
    private var activeReconnect: ReconnectAttempt? = null

    suspend fun <T> reconnectRemote(
        remoteItem: RemoteItem,
        onTransactionWait: (() -> Unit)?,
        block: suspend (Process) -> T,
    ): T? =
        withContext(Dispatchers.IO) {
            val parentContext = currentCoroutineContext()
            parentContext.ensureActive()
            val generation = supersedeActiveReconnect(parentContext)
            val attemptJob = Job(parentContext[Job])
            try {
                ConfigFileCoordinator.withTransaction(onWait = onTransactionWait) {
                    val transactionContext = currentCoroutineContext()
                    transactionContext.ensureActive()
                    executeReconnectTransaction(
                        remoteItem = remoteItem,
                        generation = generation,
                        transactionContext = transactionContext,
                        attemptJob = attemptJob,
                        block = block,
                    )
                }
            } finally {
                withContext(NonCancellable) {
                    attemptJob.cancelAndJoin()
                }
            }
        }

    private fun supersedeActiveReconnect(context: CoroutineContext): Long {
        val generation: Long
        var superseded: ReconnectAttempt?
        synchronized(reconnectLock) {
            context.ensureActive()
            generation = ++reconnectGeneration
            superseded = activeReconnect
            activeReconnect = null
        }
        superseded?.let { previous ->
            previous.job.cancel()
            previous.process.destroy()
        }
        context.ensureActive()
        return generation
    }

    private suspend fun <T> executeReconnectTransaction(
        remoteItem: RemoteItem,
        generation: Long,
        transactionContext: CoroutineContext,
        attemptJob: Job,
        block: suspend (Process) -> T,
    ): T? {
        val process =
            if (isCurrentReconnect(generation)) {
                startProcess(remoteItem)
            } else {
                null
            }
        if (process == null) {
            return null
        }
        val attempt = ReconnectAttempt(generation, process, attemptJob)
        return if (registerAttempt(attempt, transactionContext)) {
            try {
                executeRegisteredAttempt(generation, attempt, process, transactionContext, block)
            } finally {
                clearActiveAttempt(attempt)
                process.destroy()
            }
        } else {
            process.destroy()
            transactionContext.ensureActive()
            null
        }
    }

    private fun registerAttempt(
        attempt: ReconnectAttempt,
        context: CoroutineContext,
    ): Boolean =
        synchronized(reconnectLock) {
            if (
                attempt.generation != reconnectGeneration ||
                !context.isActive ||
                !attempt.job.isActive
            ) {
                false
            } else {
                activeReconnect = attempt
                true
            }
        }

    private suspend fun <T> executeRegisteredAttempt(
        generation: Long,
        attempt: ReconnectAttempt,
        process: Process,
        transactionContext: CoroutineContext,
        block: suspend (Process) -> T,
    ): T? {
        val deferred =
            CoroutineScope(transactionContext + attempt.job)
                .async<T?>(start = CoroutineStart.LAZY) {
                    if (!isAttemptCurrent(attempt, transactionContext)) {
                        transactionContext.ensureActive()
                        return@async null
                    }
                    block(process)
                }
        if (!isAttemptCurrent(attempt, transactionContext)) {
            deferred.cancel()
            transactionContext.ensureActive()
            return null
        }
        return awaitAttempt(generation, deferred)
    }

    private fun isAttemptCurrent(
        attempt: ReconnectAttempt,
        context: CoroutineContext,
    ): Boolean {
        if (!context.isActive || !attempt.job.isActive) {
            return false
        }
        return synchronized(reconnectLock) {
            attempt.generation == reconnectGeneration && activeReconnect === attempt
        }
    }

    private suspend fun <T> awaitAttempt(
        generation: Long,
        deferred: Deferred<T?>,
    ): T? {
        val result =
            try {
                deferred.start()
                deferred.await()
            } catch (e: CancellationException) {
                if (!isCurrentReconnect(generation)) {
                    null
                } else {
                    throw e
                }
            }
        return if (isCurrentReconnect(generation)) {
            result
        } else {
            null
        }
    }

    private fun clearActiveAttempt(attempt: ReconnectAttempt) {
        synchronized(reconnectLock) {
            if (activeReconnect === attempt) {
                activeReconnect = null
            }
        }
    }

    private fun isCurrentReconnect(generation: Long): Boolean =
        synchronized(reconnectLock) { reconnectGeneration == generation }
}
