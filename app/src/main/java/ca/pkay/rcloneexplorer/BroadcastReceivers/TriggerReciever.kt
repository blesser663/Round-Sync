package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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

internal fun BroadcastReceiver.schedule(context: Context, action: suspend TriggerService.() -> Unit) {
    val pending = goAsync()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val job = scope.launch {
        try {
            context.applicationContext.appContainer.triggerService.action()
        } finally {
            pending.finish()
        }
    }
    job.invokeOnCompletion { scope.cancel() }
}
