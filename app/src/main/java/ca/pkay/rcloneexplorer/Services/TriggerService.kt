package ca.pkay.rcloneexplorer.Services

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BroadcastReceivers.TriggerReciever
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.notifications.AppErrorNotificationManager
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import java.util.Calendar

class TriggerService : Service {

    private var dbHandler: DatabaseHandler? = null
    private var context: Context? = null

    //Required for Servicecall
    constructor() : super()

    constructor(c: Context) : this() {
        dbHandler = DatabaseHandler(c)
        context = c
    }

    fun queueTrigger() {
        for (t in dbHandler!!.allTrigger) {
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

    @SuppressLint("ScheduleExactAlarm") // this is caught by the PermissionManager itself
    private fun queueSingleScheduleTrigger(trigger: Trigger) {
        if (trigger.isEnabled) {
            val calendar = Calendar.getInstance()
            calendar.timeInMillis = System.currentTimeMillis()

            val seconds = trigger.time
            calendar.set(Calendar.HOUR_OF_DAY, seconds / 60)
            calendar.set(Calendar.MINUTE, seconds % 60)

            var difference = calendar.timeInMillis - System.currentTimeMillis()
            //Properly schedule past events
            if (difference < 0) {
                difference = (24 * 60 * 60 * 1000) + difference
            }

            // If a triggered event schedules the next occurence, we need to make sure that it does not create an endless loop for 60 seconds.
            // If it is "now", do it in 24h
            if (Calendar.getInstance().get(Calendar.MINUTE) == seconds % 60) {
                difference = (24 * 60 * 60 * 1000).toLong()
            }

            val timeToTrigger = System.currentTimeMillis() + difference

            val am = context!!.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = getIntent(trigger.id)
            am.cancel(pi)

            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context!!)
            val allowWhileIdle = sharedPreferences.getBoolean(
                context!!.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
                false
            )

            if (PermissionManager(context!!).grantedAlarms()) {
                if (allowWhileIdle) {
                    am.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        timeToTrigger,
                        pi
                    )
                } else {
                    am.setExact(
                        AlarmManager.RTC_WAKEUP,
                        timeToTrigger,
                        pi
                    )
                }
            } else {
                AppErrorNotificationManager(context!!).showNotification()
            }
        }
    }

    private fun queueSingleIntervalTrigger(trigger: Trigger) {
        if (trigger.isEnabled) {

            val intervalMillis = trigger.time * 60 * 1000
            val timeToTrigger = System.currentTimeMillis()

            val am = context!!.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = getIntent(trigger.id)
            am.cancel(pi)
            am.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                timeToTrigger + intervalMillis,
                intervalMillis.toLong(),
                pi
            )
        }
    }

    fun cancelTrigger(triggerID: Long) {
        val am = context!!.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(getIntent(triggerID))
    }

    private fun startTask(trigger: Trigger) {
        val skipBecauseOfWeekday: Boolean
        //account for monday beeing 1 and sunday beeing 0. Therefor we need to offset by 2
        val day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 2

        //check for sundays. Calendar starts with sunday.
        if (day == -1) {
            skipBecauseOfWeekday = !trigger.isEnabledAtDay(6)
        } else {
            skipBecauseOfWeekday = !trigger.isEnabledAtDay(day)
        }

        if (skipBecauseOfWeekday) {
            return
        }

        //Intent i = SyncService.createInternalStartIntent(this, trigger.getWhatToTrigger());
        //context.startService(i);


        val sm = SyncManager(context!!)
        sm.queue(trigger)
    }

    private fun getIntent(triggerId: Long): PendingIntent {
        val i = Intent(context, TriggerReciever::class.java)
        i.action = TRIGGER_RECIEVE
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        i.putExtra(TRIGGER_ID, triggerId)

        // Todo: Beacause of the long to int cast, this may fail when the user has more than Integer.MAX tasks.
        return PendingIntent.getBroadcast(
            context,
            triggerId.toInt(),
            i,
            PendingIntent.FLAG_UPDATE_CURRENT xor PendingIntent.FLAG_IMMUTABLE
        )
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotification()
        val id = intent!!.getLongExtra(TRIGGER_ID, -1L)
        dbHandler = DatabaseHandler(baseContext)
        context = baseContext
        val t = dbHandler!!.getTrigger(id)

        // this can happen if the trigger was scheduled, but then deleted.
        if (t == null) {
            stopForeground(true)
            return Service.START_NOT_STICKY
        }

        startTask(t)
        queueSingleTrigger(t)
        stopForeground(true)
        return Service.START_NOT_STICKY
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    @Suppress("DEPRECATION")
    private fun createNotification() {
        createNotificationChannel()
        val notification: Notification
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getText(R.string.notification_triggerservice_title))
                .setContentText(getText(R.string.notification_triggerservice_description))
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .build()
        } else {
            val notificationBuilder = NotificationCompat.Builder(this)
                .setContentTitle(getText(R.string.notification_triggerservice_title))
                .setContentText(getText(R.string.notification_triggerservice_description))
                .setSmallIcon(R.drawable.ic_launcher_foreground)
            notification = notificationBuilder.build()
        }
        startForeground(SERVICE_NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_triggerservice_title),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = getString(R.string.notification_triggerservice_description)

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        @JvmField
        var TRIGGER_RECIEVE = "TRIGGER_RECIEVE"

        @JvmField
        var TRIGGER_ID = "TRIGGER_ID"

        @JvmField
        var CHANNEL_ID = "CHANNEL_ID"

        @JvmField
        var SERVICE_NOTIFICATION_ID = 42
    }
}
