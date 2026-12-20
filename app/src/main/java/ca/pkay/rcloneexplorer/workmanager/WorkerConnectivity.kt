package ca.pkay.rcloneexplorer.workmanager

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil

/** Connectivity precondition outcomes shared by sync and ephemeral workers. */
internal enum class ConnectionFailure {
    NO_UNMETERED,
    NO_CONNECTION,
}

internal object WorkerConnectivity {
    /**
     * Local and SAF remotes stay inside the device, so their transfers must not be blocked
     * when the device is offline or only has a metered/cellular connection.
     */
    fun requiresNetwork(remoteType: Int): Boolean = remoteType != RemoteItem.LOCAL && remoteType != RemoteItem.SAFW

    fun requiresNetwork(remote: RemoteItem?): Boolean {
        if (remote == null) return true
        return requiresNetwork(remote.type) && !remote.isPathAlias
    }

    /**
     * Wi-Fi-only means an unmetered Wi-Fi transport. Metered Wi-Fi and mobile data are both
     * rejected, while non-network local copies bypass the connectivity precondition entirely.
     */
    fun evaluate(
        connection: WifiConnectivitiyUtil.Connection,
        wifiOnly: Boolean,
        requiresNetwork: Boolean = true,
    ): ConnectionFailure? =
        when {
            !requiresNetwork -> {
                null
            }

            connection === WifiConnectivitiyUtil.Connection.DISCONNECTED ||
                connection === WifiConnectivitiyUtil.Connection.NOT_AVAILABLE -> {
                ConnectionFailure.NO_CONNECTION
            }

            wifiOnly &&
                (
                    connection === WifiConnectivitiyUtil.Connection.METERED ||
                        connection === WifiConnectivitiyUtil.Connection.CELLULAR
                ) -> {
                ConnectionFailure.NO_UNMETERED
            }

            else -> {
                null
            }
        }
}

/** Owns the worker connectivity broadcast receiver registration lifecycle. */
internal class ConnectivityChangeReceiver(
    private val context: Context,
    private val onWifiChanged: () -> Unit,
) {
    private var registered = false

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                onWifiChanged()
            }
        }

    fun register() {
        if (registered) return
        val intentFilter = IntentFilter()
        intentFilter.addAction(WifiManager.SUPPLICANT_CONNECTION_CHANGE_ACTION)
        ContextCompat.registerReceiver(
            context,
            receiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
    }

    fun unregister() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }
}
