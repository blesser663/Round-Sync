package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.appContainer

class TriggerReciever : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TriggerService.TRIGGER_RECIEVE) return
        val triggerId = intent.getLongExtra(TriggerService.TRIGGER_ID, -1L)
        if (triggerId == -1L) return

        schedule(context) { deliver(triggerId) }
    }
}

private val delivery = Executors.newSingleThreadExecutor()

internal fun BroadcastReceiver.schedule(context: Context, action: suspend TriggerService.() -> Unit) {
    val pending = goAsync()
    delivery.execute {
        try {
            runBlocking { context.applicationContext.appContainer.triggerService.action() }
        } finally {
            pending.finish()
        }
    }
}
