package ca.pkay.rcloneexplorer.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.localbroadcastmanager.content.LocalBroadcastManager

/** Pure broadcast-to-event mapping preserving remote/path filtering. */
@Suppress("ReturnCount")
internal fun explorerBroadcastEvent(
    remoteName: String?,
    broadcastRemote: String?,
    primaryPath: String?,
    secondaryPath: String?,
): ExplorerEvent.ContentChanged? {
    if (remoteName == null || remoteName != broadcastRemote) return null
    val paths = listOfNotNull(primaryPath, secondaryPath)
    if (paths.isEmpty()) return null
    return ExplorerEvent.ContentChanged(paths = paths, remoteName = remoteName)
}

/** Owns LocalBroadcastManager registration for explorer background-service content changes. */
@Suppress("LongParameterList")
internal class ExplorerBroadcastRegistration(
    context: Context,
    private val action: String,
    private val remoteExtra: String,
    private val pathExtra: String,
    private val path2Extra: String,
    private val remoteNameProvider: () -> String?,
    private val onEvent: (ExplorerEvent) -> Unit,
) {
    private val appContext = context.applicationContext
    private var registered = false
    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val event =
                    explorerBroadcastEvent(
                        remoteName = remoteNameProvider(),
                        broadcastRemote = intent.getStringExtra(remoteExtra),
                        primaryPath = intent.getStringExtra(pathExtra),
                        secondaryPath = intent.getStringExtra(path2Extra),
                    ) ?: return
                onEvent(event)
            }
        }

    fun register() {
        if (registered) return
        val filter = IntentFilter().apply { addAction(action) }
        LocalBroadcastManager.getInstance(appContext).registerReceiver(receiver, filter)
        registered = true
    }

    fun unregister() {
        if (!registered) return
        LocalBroadcastManager.getInstance(appContext).unregisterReceiver(receiver)
        registered = false
    }
}
