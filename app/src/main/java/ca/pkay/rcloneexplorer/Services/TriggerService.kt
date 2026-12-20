package ca.pkay.rcloneexplorer.Services

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.BroadcastReceivers.TriggerReciever
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.TriggerScheduler
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.workmanager.TriggerWorker
import ca.pkay.rcloneexplorer.workmanager.reconcilePendingConfigurationIfNeededLocked
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal enum class TriggerWorkKind {
    SCHEDULE,
    INTERVAL,
    ;

    companion object {
        fun forTrigger(trigger: Trigger): TriggerWorkKind =
            if (trigger.type == Trigger.TRIGGER_TYPE_INTERVAL) INTERVAL else SCHEDULE
    }
}

/** WorkManager boundary used by [TriggerService], testable with a fake queue. */
internal interface TriggerWorkQueue {
    fun enqueueUniqueWork(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    )

    fun enqueueUniquePeriodicWork(
        name: String,
        policy: ExistingPeriodicWorkPolicy,
        request: PeriodicWorkRequest,
    )

    fun cancelUniqueWork(name: String)

    fun cancelAllTriggerWork()

    suspend fun runningWorkKind(triggerId: Long): TriggerWorkKind?
}

private class WorkManagerTriggerWorkQueue(
    context: Context,
) : TriggerWorkQueue {
    private val workManager = WorkManager.getInstance(context)

    override fun enqueueUniqueWork(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    ) {
        workManager.enqueueUniqueWork(name, policy, request)
    }

    override fun enqueueUniquePeriodicWork(
        name: String,
        policy: ExistingPeriodicWorkPolicy,
        request: PeriodicWorkRequest,
    ) {
        workManager.enqueueUniquePeriodicWork(name, policy, request)
    }

    override fun cancelUniqueWork(name: String) {
        workManager.cancelUniqueWork(name)
    }

    override fun cancelAllTriggerWork() {
        workManager.cancelAllWorkByTag(TriggerScheduling.workerTag())
    }

    override suspend fun runningWorkKind(triggerId: Long): TriggerWorkKind? {
        val schedule =
            workManager
                .getWorkInfosForUniqueWorkFlow(
                    TriggerScheduling.scheduleName(triggerId),
                ).first()
        val interval =
            workManager
                .getWorkInfosForUniqueWorkFlow(
                    TriggerScheduling.intervalName(triggerId),
                ).first()
        return when {
            schedule.any { it.state == WorkInfo.State.RUNNING } -> TriggerWorkKind.SCHEDULE

            interval.any { it.state == WorkInfo.State.RUNNING } -> TriggerWorkKind.INTERVAL

            // A stale request that was cancelled by an edit may still already be
            // executing while the newly queued kind is only enqueued.
            schedule.any { it.state == WorkInfo.State.CANCELLED } &&
                interval.isNotEmpty() &&
                interval.all { it.state == WorkInfo.State.ENQUEUED } -> TriggerWorkKind.SCHEDULE

            interval.any { it.state == WorkInfo.State.CANCELLED } &&
                schedule.isNotEmpty() &&
                schedule.all { it.state == WorkInfo.State.ENQUEUED } -> TriggerWorkKind.INTERVAL

            else -> null
        }
    }
}

/** WorkManager scheduler for sync triggers. */
internal class TriggerService(
    c: Context,
    private val repository: DataRepository = LocalDataRepository(c.applicationContext),
    private val scheduleTask: (ca.pkay.rcloneexplorer.Items.Task) -> Unit = { task ->
        ca.pkay.rcloneexplorer.workmanager
            .SyncManager(c.applicationContext)
            .queueScheduled(task)
    },
    private val workQueue: TriggerWorkQueue =
        WorkManagerTriggerWorkQueue(c.applicationContext),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : TriggerScheduler {
    private val context = c.applicationContext

    suspend fun deliver(
        id: Long,
        requestedGeneration: Long? = null,
    ) = ConfigurationGenerationGate.withLock {
        recoverPendingAndReconcileLocked()
        if (!ConfigurationGeneration.isCurrent(context, requestedGeneration)) {
            return@withLock
        }
        val trigger = repository.getTrigger(id)
        if (trigger == null || !trigger.isEnabled) {
            cancelTrigger(id)
            return@withLock
        }
        try {
            executeTrigger(trigger)
        } finally {
            withContext(NonCancellable) {
                val current = repository.getTrigger(id)
                if (current == null || !current.isEnabled) {
                    cancelTrigger(id)
                } else {
                    queueSingleTriggerLocked(current)
                }
            }
        }
    }

    private val runCoordinator =
        TriggerRunCoordinator(
            repository = repository,
            executeTrigger = ::executeTrigger,
            // Replace instead of append so a run finishing after an edit cannot
            // leave a duplicate next occurrence behind the work the editor queued.
            reschedule = { trigger ->
                enqueueScheduleTrigger(trigger, ExistingWorkPolicy.REPLACE)
            },
            cancel = ::cancelTrigger,
            cancelStale = ::cancelWorkKind,
        )

    /** Entry point for trigger workers. Daily triggers queue their next occurrence. */
    suspend fun runTriggerWork(
        id: Long,
        deliveredKind: TriggerWorkKind? = null,
    ) = ConfigurationGenerationGate.withLock {
        recoverPendingAndReconcileLocked()
        runTriggerWorkLocked(id, deliveredKind)
    }

    /** Variant for callers that already hold [ConfigurationGenerationGate]. */
    internal suspend fun runTriggerWorkLocked(
        id: Long,
        deliveredKind: TriggerWorkKind? = null,
    ) {
        val kind = deliveredKind ?: workQueue.runningWorkKind(id)
        runCoordinator.run(id, kind)
    }

    override suspend fun queueTrigger() =
        ConfigurationGenerationGate.withLock {
            if (recoverPendingAndReconcileLocked()) {
                return@withLock
            }
            for (t in repository.allTriggers()) {
                queueSingleTriggerLocked(t)
            }
        }

    /**
     * Replaces all previously scheduled trigger work after a configuration
     * import. Work from removed triggers is cancelled, disabled triggers stay
     * cancelled, and enabled triggers from the imported database are scheduled
     * with the new generation.
     */
    suspend fun reconcileAfterImport(previousTriggerIds: Collection<Long> = emptyList()) =
        ConfigurationGenerationGate.withLock {
            if (!reconcilePendingWorkLocked(previousTriggerIds)) {
                reconcileAfterImportLocked(previousTriggerIds)
            }
        }

    /** Variant for callers that already hold [ConfigurationGenerationGate]. */
    internal suspend fun reconcileAfterImportLocked(previousTriggerIds: Collection<Long>) {
        workQueue.cancelAllTriggerWork()
        previousTriggerIds.forEach(::cancelTrigger)
        for (t in repository.allTriggers()) {
            queueSingleTriggerReplacing(t)
        }
    }

    private fun queueSingleTriggerReplacing(trigger: Trigger) {
        if (!trigger.isEnabled) {
            cancelTrigger(trigger.id)
            return
        }
        if (trigger.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            enqueueScheduleTrigger(trigger, ExistingWorkPolicy.REPLACE)
        } else {
            queueSingleIntervalTrigger(trigger, ExistingPeriodicWorkPolicy.REPLACE)
        }
    }

    override suspend fun queueSingleTrigger(trigger: Trigger) =
        ConfigurationGenerationGate.withLock {
            recoverPendingAndReconcileLocked()
            // Reload inside the gate so a caller that captured a trigger before
            // an import cannot re-enqueue stale schedule data after the database
            // was replaced (including when an ID was removed or reused).
            val current = repository.getTrigger(trigger.id)
            if (current == null) {
                cancelTrigger(trigger.id)
            } else {
                queueSingleTriggerLocked(current)
            }
        }

    /**
     * Recovers a crash-interrupted import under the generation gate and rebuilds
     * trigger schedules from the now-current database before callers act on the
     * recovered generation. Also completes a reconciliation left pending by an
     * earlier import that failed before schedules were rebuilt. The durable
     * marker is cleared only after reconciliation succeeds.
     */
    private suspend fun recoverPendingAndReconcileLocked(): Boolean = reconcilePendingWorkLocked()

    /** Variant for callers that already hold [ConfigurationGenerationGate]. */
    internal suspend fun reconcilePendingWorkLocked(previousTriggerIds: Collection<Long> = emptyList()): Boolean =
        reconcilePendingConfigurationIfNeededLocked(context) {
            reconcileAfterImportLocked(previousTriggerIds)
        }

    private fun queueSingleTriggerLocked(trigger: Trigger) {
        if (!trigger.isEnabled) {
            cancelTrigger(trigger.id)
            return
        }
        if (trigger.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            queueSingleScheduleTrigger(trigger)
        } else {
            queueSingleIntervalTrigger(trigger)
        }
    }

    private fun queueSingleScheduleTrigger(trigger: Trigger) {
        if (!trigger.isEnabled) {
            cancelTrigger(trigger.id)
            return
        }
        enqueueScheduleTrigger(trigger, ExistingWorkPolicy.REPLACE)
    }

    private fun enqueueScheduleTrigger(
        trigger: Trigger,
        policy: ExistingWorkPolicy,
    ) {
        if (!trigger.isEnabled) return
        cancelLegacyAlarm(trigger.id)
        // Only one kind of schedule may be active for a trigger.
        workQueue.cancelUniqueWork(intervalName(trigger.id))
        val delay =
            TriggerScheduling.nextDailyDelayMillis(
                trigger.time,
                nowMillis(),
            )
        val request =
            OneTimeWorkRequestBuilder<TriggerWorker>()
                .setInputData(workData(trigger.id, TriggerWorkKind.SCHEDULE))
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .addTag(triggerTag(trigger.id))
                .addTag(TriggerScheduling.workerTag())
                .build()
        workQueue.enqueueUniqueWork(
            scheduleName(trigger.id),
            policy,
            request,
        )
    }

    private fun queueSingleIntervalTrigger(
        trigger: Trigger,
        policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE,
    ) {
        if (!trigger.isEnabled) {
            cancelTrigger(trigger.id)
            return
        }
        cancelLegacyAlarm(trigger.id)
        // Switching from daily to interval must remove the stale one-time run.
        workQueue.cancelUniqueWork(scheduleName(trigger.id))
        val interval = TriggerScheduling.intervalMillis(trigger.time)
        val request =
            PeriodicWorkRequestBuilder<TriggerWorker>(interval, TimeUnit.MILLISECONDS)
                .setInputData(workData(trigger.id, TriggerWorkKind.INTERVAL))
                .setInitialDelay(interval, TimeUnit.MILLISECONDS)
                .addTag(triggerTag(trigger.id))
                .addTag(TriggerScheduling.workerTag())
                .build()
        workQueue.enqueueUniquePeriodicWork(
            intervalName(trigger.id),
            policy,
            request,
        )
    }

    override suspend fun cancelTriggerIfStillDetached(triggerId: Long) =
        ConfigurationGenerationGate.withLock {
            recoverPendingAndReconcileLocked()
            val trigger = repository.getTrigger(triggerId)
            if (trigger == null ||
                !trigger.isEnabled ||
                repository.getTask(trigger.triggerTarget) == null
            ) {
                cancelTrigger(triggerId)
            }
        }

    override fun cancelTrigger(triggerId: Long) {
        TriggerScheduling.namesToCancel(triggerId).forEach(workQueue::cancelUniqueWork)
        cancelLegacyAlarm(triggerId)
    }

    private fun cancelWorkKind(
        triggerId: Long,
        kind: TriggerWorkKind,
    ) {
        when (kind) {
            TriggerWorkKind.SCHEDULE -> {
                workQueue.cancelUniqueWork(scheduleName(triggerId))
                cancelLegacyAlarm(triggerId)
            }

            TriggerWorkKind.INTERVAL -> {
                workQueue.cancelUniqueWork(intervalName(triggerId))
            }
        }
    }

    private suspend fun executeTrigger(trigger: Trigger) {
        val task = repository.getTask(trigger.triggerTarget)
        if (task == null) {
            val current = repository.getTrigger(trigger.id)
            if (current != null &&
                current.triggerTarget == trigger.triggerTarget &&
                repository.getTask(current.triggerTarget) == null
            ) {
                repository.updateTrigger(
                    current.duplicate().apply { isEnabled = false },
                )
            }
            return
        }
        if (!TriggerScheduling.shouldRunOnDay(trigger.type, trigger.getWeekdays())) {
            return
        }
        scheduleTask(task)
    }

    private fun workData(
        triggerId: Long,
        kind: TriggerWorkKind,
    ) = Data
        .Builder()
        .putLong(TriggerWorker.TRIGGER_ID, triggerId)
        .putString(WORK_KIND, kind.name)
        .putLong(TriggerWorker.CONFIG_GENERATION, ConfigurationGeneration.current(context))
        .build()

    private fun triggerTag(triggerId: Long) = TriggerScheduling.triggerTag(triggerId)

    private fun scheduleName(triggerId: Long) = TriggerScheduling.scheduleName(triggerId)

    private fun intervalName(triggerId: Long) = TriggerScheduling.intervalName(triggerId)

    /** Cancel alarms created by earlier app versions. */
    private fun cancelLegacyAlarm(triggerId: Long) {
        val intent =
            Intent(context, TriggerReciever::class.java).apply {
                action = TRIGGER_RECIEVE
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(TRIGGER_ID, triggerId)
            }
        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                triggerId.toInt(),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            ) ?: return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    companion object {
        const val TRIGGER_RECIEVE = "TRIGGER_RECIEVE"
        const val TRIGGER_ID = "TRIGGER_ID"
        const val WORK_KIND = "TRIGGER_WORK_KIND"
    }
}

/**
 * Executes a trigger work item and always schedules the next occurrence if the
 * trigger still exists and is enabled. Disabled or deleted triggers cancel any
 * remaining scheduled work instead of rescheduling.
 */
internal class TriggerRunCoordinator(
    private val repository: DataRepository,
    private val executeTrigger: suspend (Trigger) -> Unit,
    private val reschedule: (Trigger) -> Unit,
    private val cancel: (Long) -> Unit,
    private val cancelStale: (Long, TriggerWorkKind) -> Unit = { id, _ -> cancel(id) },
) {
    suspend fun run(
        id: Long,
        deliveredKind: TriggerWorkKind? = null,
    ) {
        val trigger = repository.getTrigger(id)
        if (trigger == null || !trigger.isEnabled) {
            cancel(id)
            return
        }
        val currentKind = TriggerWorkKind.forTrigger(trigger)
        if (deliveredKind != null && deliveredKind != currentKind) {
            // A stale request from the previous schedule kind must not execute
            // or disturb the newly queued kind.
            cancelStale(id, deliveredKind)
            return
        }
        try {
            executeTrigger(trigger)
        } finally {
            withContext(NonCancellable) {
                val current = repository.getTrigger(id)
                if (current == null || !current.isEnabled) {
                    cancel(id)
                } else {
                    val kind = TriggerWorkKind.forTrigger(current)
                    if (deliveredKind != null && deliveredKind != kind) {
                        cancelStale(id, deliveredKind)
                    }
                    if (kind == TriggerWorkKind.SCHEDULE) {
                        reschedule(current)
                    }
                }
            }
        }
    }
}
