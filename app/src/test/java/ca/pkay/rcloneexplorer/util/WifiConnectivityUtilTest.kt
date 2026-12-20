package ca.pkay.rcloneexplorer.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WifiConnectivityUtilTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun setTransport(
        networkType: Int,
        transport: Int,
        unmetered: Boolean,
    ) {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadow = Shadows.shadowOf(connectivityManager)
        val networkInfo =
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                networkType,
                0,
                true,
                NetworkInfo.State.CONNECTED,
            )
        shadow.setActiveNetworkInfo(networkInfo)
        val activeNetwork = connectivityManager.activeNetwork!!
        val capabilities =
            ShadowNetworkCapabilities.newInstance().also {
                Shadows.shadowOf(it).addTransportType(transport)
                if (unmetered) {
                    Shadows.shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                }
            }
        shadow.setNetworkCapabilities(activeNetwork, capabilities)
    }

    @Test
    fun unmeteredWifiIsConnected() {
        setTransport(
            ConnectivityManager.TYPE_WIFI,
            NetworkCapabilities.TRANSPORT_WIFI,
            unmetered = true,
        )
        assertEquals(WifiConnectivitiyUtil.Connection.CONNECTED, WifiConnectivitiyUtil.dataConnection(context))
    }

    @Test
    fun meteredWifiIsMeteredRatherThanCellular() {
        setTransport(
            ConnectivityManager.TYPE_WIFI,
            NetworkCapabilities.TRANSPORT_WIFI,
            unmetered = false,
        )
        assertEquals(WifiConnectivitiyUtil.Connection.METERED, WifiConnectivitiyUtil.dataConnection(context))
    }

    @Test
    fun unmeteredCellularIsNotTreatedAsWifi() {
        setTransport(
            ConnectivityManager.TYPE_MOBILE,
            NetworkCapabilities.TRANSPORT_CELLULAR,
            unmetered = true,
        )
        assertEquals(WifiConnectivitiyUtil.Connection.CELLULAR, WifiConnectivitiyUtil.dataConnection(context))
    }

    @Test
    fun missingNetworkCapabilitiesIsDisconnected() {
        setTransport(
            ConnectivityManager.TYPE_WIFI,
            NetworkCapabilities.TRANSPORT_WIFI,
            unmetered = true,
        )
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadow = Shadows.shadowOf(connectivityManager)
        shadow.setNetworkCapabilities(connectivityManager.activeNetwork!!, null)
        assertEquals(
            WifiConnectivitiyUtil.Connection.DISCONNECTED,
            WifiConnectivitiyUtil.dataConnection(context),
        )
    }
}
