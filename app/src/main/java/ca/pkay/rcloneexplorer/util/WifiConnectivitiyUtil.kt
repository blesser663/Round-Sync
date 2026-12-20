package ca.pkay.rcloneexplorer.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager

class WifiConnectivitiyUtil {
    enum class Connection {
        NOT_AVAILABLE,

        /** Unmetered Wi-Fi transport. */
        CONNECTED,

        /** Metered Wi-Fi transport. */
        METERED,

        /** Any active transport other than Wi-Fi, such as cellular. */
        CELLULAR,
        DISCONNECTED,
    }

    companion object {
        /**
         * Check if wifi is connected. Also respects if wifi is metered.
         */
        @Deprecated("Use dataConnection() instead!")
        fun checkWifiOnAndConnected(mContext: Context): Boolean {
            val appContext = mContext.applicationContext
            val wifiMgr =
                appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager? ?: return false
            return if (wifiMgr.isWifiEnabled) {
                // Wi-Fi adapter is ON
                // WifiManager requires location access. This is not available, so we query the metered instead.
                val cm =
                    appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                (!cm.isActiveNetworkMetered)
            } else {
                FLog.e("SyncService.TAG", "Wifi not turned on.")
                false // Wi-Fi adapter is OFF
            }
        }

        fun dataConnection(mContext: Context): Connection {
            val connMgr =
                mContext.applicationContext.getSystemService(
                    Context.CONNECTIVITY_SERVICE,
                ) as ConnectivityManager
            val activeNetwork: Network? = connMgr.activeNetwork
            if (activeNetwork != null) {
                val capabilities = connMgr.getNetworkCapabilities(activeNetwork)
                capabilities ?: return Connection.DISCONNECTED

                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return Connection.CELLULAR
                }
                return if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                    Connection.CONNECTED
                } else {
                    Connection.METERED
                }
            }
            return Connection.NOT_AVAILABLE
        }
    }
}
