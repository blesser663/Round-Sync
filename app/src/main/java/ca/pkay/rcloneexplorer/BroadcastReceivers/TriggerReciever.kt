package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import ca.pkay.rcloneexplorer.Services.TriggerService

class TriggerReciever : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TriggerService.TRIGGER_RECIEVE) return
        val triggerId = intent.getLongExtra(TriggerService.TRIGGER_ID, -1L)
        if (triggerId == -1L) return

        val service = Intent(context, TriggerService::class.java)
            .setAction(TriggerService.TRIGGER_RECIEVE)
            .putExtra(TriggerService.TRIGGER_ID, triggerId)
        ContextCompat.startForegroundService(context, service)
    }
}
