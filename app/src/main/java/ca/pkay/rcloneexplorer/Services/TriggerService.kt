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
import ca.pkay.rcloneexplorer.LocalDataRepository
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.TriggerWorker
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** WorkManager scheduler for sync triggers. */
class TriggerService(c: Context) {
    private val context = c.applicationContext
    private val repository = LocalDataRepository(context)
    private val workManager = WorkManager.getInstance(context)

    suspend fun deliver(id: Long) {
        val trigger = repository.getTrigger(id) ?: return
        if (!trigger.isEnabled) return
        try {
            executeTrigger(trigger)
        } finally {
            queueSingleTrigger(trigger)
        }
    }

    /** Entry point for trigger workers. Daily triggers queue their next occurrence. */
    suspend fun runTriggerWork(id: Long) {
        val trigger = repository.getTrigger(id)
        if (trigger == null || !trigger.isEnabled) {
            cancelTrigger(id)
            return
        }
        executeTrigger(trigger)
        if (trigger.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            enqueueScheduleTrigger(trigger, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
    }

    suspend fun queueTrigger() {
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

    private fun enqueueScheduleTrigger(trigger: Trigger, policy: ExistingWorkPolicy) {
        if (!trigger.isEnabled) return
        cancelLegacyAlarm(trigger.id)
        val delay = TriggerScheduling.nextDailyDelayMillis(
            trigger.time,
            System.currentTimeMillis()
        )
        val request = OneTimeWorkRequestBuilder<TriggerWorker>()
            .setInputData(workData(trigger.id))
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .addTag(triggerTag(trigger.id))
            .build()
        workManager.enqueueUniqueWork(
            scheduleName(trigger.id),
            policy,
            request
        )
    }

    private fun queueSingleIntervalTrigger(trigger: Trigger) {
        if (!trigger.isEnabled) return
        cancelLegacyAlarm(trigger.id)
        val interval = TriggerScheduling.intervalMillis(trigger.time)
        val request = PeriodicWorkRequestBuilder<TriggerWorker>(interval, TimeUnit.MILLISECONDS)
            .setInputData(workData(trigger.id))
            .setInitialDelay(interval, TimeUnit.MILLISECONDS)
            .addTag(triggerTag(trigger.id))
            .build()
        workManager.enqueueUniquePeriodicWork(
            intervalName(trigger.id),
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun cancelTrigger(triggerID: Long) {
        workManager.cancelUniqueWork(scheduleName(triggerID))
        workManager.cancelUniqueWork(intervalName(triggerID))
        cancelLegacyAlarm(triggerID)
    }

    private suspend fun executeTrigger(trigger: Trigger) {
        val skipBecauseOfWeekday: Boolean
        // account for monday being 1 and sunday being 0. Therefore we need to offset by 2
        val day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 2

        // check for sundays. Calendar starts with sunday.
        if (day == -1) {
            skipBecauseOfWeekday = !trigger.isEnabledAtDay(6)
        } else {
            skipBecauseOfWeekday = !trigger.isEnabledAtDay(day)
        }

        if (skipBecauseOfWeekday) {
            return
        }

        val task = repository.getTask(trigger.triggerTarget) ?: return
        SyncManager(context).queueScheduled(task)
    }

    private fun workData(triggerId: Long) =
        Data.Builder().putLong(TriggerWorker.TRIGGER_ID, triggerId).build()

    private fun triggerTag(triggerId: Long) = "trigger-$triggerId"
    private fun scheduleName(triggerId: Long) = "trigger-schedule-$triggerId"
    private fun intervalName(triggerId: Long) = "trigger-interval-$triggerId"

    /** Cancel alarms created by earlier app versions. */
    private fun cancelLegacyAlarm(triggerId: Long) {
        val intent = Intent(context, TriggerReciever::class.java).apply {
            action = TRIGGER_RECIEVE
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(TRIGGER_ID, triggerId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            triggerId.toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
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
