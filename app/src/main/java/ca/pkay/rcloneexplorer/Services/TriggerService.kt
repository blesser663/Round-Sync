package ca.pkay.rcloneexplorer.Services

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.BroadcastReceivers.TriggerReciever
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.TriggerScheduler
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.workmanager.TriggerWorker
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** WorkManager scheduler for sync triggers. */
internal class TriggerService(
    c: Context,
    private val repository: DataRepository = LocalDataRepository(c.applicationContext),
    private val scheduleTask: (ca.pkay.rcloneexplorer.Items.Task) -> Unit = { task ->
        ca.pkay.rcloneexplorer.workmanager
            .SyncManager(c.applicationContext)
            .queueScheduled(task)
    },
) : TriggerScheduler {
    private val context = c.applicationContext
    private val workManager = WorkManager.getInstance(context)

    suspend fun deliver(id: Long) {
        val trigger = repository.getTrigger(id) ?: return
        if (!trigger.isEnabled) return
        try {
            executeTrigger(trigger)
        } finally {
            withContext(NonCancellable) {
                val current = repository.getTrigger(id)
                if (current == null || !current.isEnabled) {
                    cancelTrigger(id)
                } else {
                    queueSingleTrigger(current)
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
        )

    /** Entry point for trigger workers. Daily triggers queue their next occurrence. */
    suspend fun runTriggerWork(id: Long) {
        runCoordinator.run(id)
    }

    override suspend fun queueTrigger() {
        for (t in repository.allTriggers()) {
            queueSingleTrigger(t)
        }
    }

    fun queueSingleTrigger(trigger: Trigger) {
        if (trigger.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            queueSingleScheduleTrigger(trigger)
        } else {
            queueSingleIntervalTrigger(trigger)
        }
    }

    private fun queueSingleScheduleTrigger(trigger: Trigger) {
        enqueueScheduleTrigger(trigger, ExistingWorkPolicy.REPLACE)
    }

    private fun enqueueScheduleTrigger(
        trigger: Trigger,
        policy: ExistingWorkPolicy,
    ) {
        if (!trigger.isEnabled) return
        cancelLegacyAlarm(trigger.id)
        val delay =
            TriggerScheduling.nextDailyDelayMillis(
                trigger.time,
                System.currentTimeMillis(),
            )
        val request =
            OneTimeWorkRequestBuilder<TriggerWorker>()
                .setInputData(workData(trigger.id))
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .addTag(triggerTag(trigger.id))
                .build()
        workManager.enqueueUniqueWork(
            scheduleName(trigger.id),
            policy,
            request,
        )
    }

    private fun queueSingleIntervalTrigger(trigger: Trigger) {
        if (!trigger.isEnabled) return
        cancelLegacyAlarm(trigger.id)
        val interval = TriggerScheduling.intervalMillis(trigger.time)
        val request =
            PeriodicWorkRequestBuilder<TriggerWorker>(interval, TimeUnit.MILLISECONDS)
                .setInputData(workData(trigger.id))
                .setInitialDelay(interval, TimeUnit.MILLISECONDS)
                .addTag(triggerTag(trigger.id))
                .build()
        workManager.enqueueUniquePeriodicWork(
            intervalName(trigger.id),
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    override fun cancelTrigger(triggerId: Long) {
        TriggerScheduling.namesToCancel(triggerId).forEach(workManager::cancelUniqueWork)
        cancelLegacyAlarm(triggerId)
    }

    private suspend fun executeTrigger(trigger: Trigger) {
        if (!TriggerScheduling.isEnabledOn(trigger.getWeekdays())) {
            return
        }
        val task = repository.getTask(trigger.triggerTarget) ?: return
        scheduleTask(task)
    }

    private fun workData(triggerId: Long) = Data.Builder().putLong(TriggerWorker.TRIGGER_ID, triggerId).build()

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
) {
    suspend fun run(id: Long) {
        val trigger = repository.getTrigger(id)
        if (trigger == null || !trigger.isEnabled) {
            cancel(id)
            return
        }
        try {
            executeTrigger(trigger)
        } finally {
            withContext(NonCancellable) {
                val current = repository.getTrigger(id)
                if (current == null || !current.isEnabled) {
                    cancel(id)
                } else if (current.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
                    reschedule(current)
                }
            }
        }
    }
}
