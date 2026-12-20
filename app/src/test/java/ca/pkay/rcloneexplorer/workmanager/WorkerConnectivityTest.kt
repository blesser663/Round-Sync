package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil.Connection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkerConnectivityTest {
    @Test
    fun meteredConnectionsOnlyBlockWifiOnlyWorkers() {
        assertEquals(ConnectionFailure.NO_UNMETERED, WorkerConnectivity.evaluate(Connection.METERED, true))
        assertNull(WorkerConnectivity.evaluate(Connection.METERED, false))
        assertNull(WorkerConnectivity.evaluate(Connection.CONNECTED, true))
        assertNull(WorkerConnectivity.evaluate(Connection.CONNECTED, false))
    }

    @Test
    fun cellularDataIsOnlyBlockedForWifiOnlyWorkers() {
        assertEquals(ConnectionFailure.NO_UNMETERED, WorkerConnectivity.evaluate(Connection.CELLULAR, true))
        assertNull(WorkerConnectivity.evaluate(Connection.CELLULAR, false))
    }

    @Test
    fun disconnectedAndUnavailableConnectionsBlockAllWorkers() {
        for (connection in listOf(Connection.DISCONNECTED, Connection.NOT_AVAILABLE)) {
            assertEquals(ConnectionFailure.NO_CONNECTION, WorkerConnectivity.evaluate(connection, false))
            assertEquals(ConnectionFailure.NO_CONNECTION, WorkerConnectivity.evaluate(connection, true))
        }
    }

    @Test
    fun localOnlyTransfersIgnoreConnectivityAndWifiPreference() {
        for (connection in Connection.values()) {
            assertNull(WorkerConnectivity.evaluate(connection, wifiOnly = false, requiresNetwork = false))
            assertNull(WorkerConnectivity.evaluate(connection, wifiOnly = true, requiresNetwork = false))
        }
    }

    @Test
    fun localAndSafRemotesDoNotRequireNetwork() {
        assertEquals(false, WorkerConnectivity.requiresNetwork(ca.pkay.rcloneexplorer.Items.RemoteItem.LOCAL))
        assertEquals(false, WorkerConnectivity.requiresNetwork(ca.pkay.rcloneexplorer.Items.RemoteItem.SAFW))
        assertEquals(true, WorkerConnectivity.requiresNetwork(ca.pkay.rcloneexplorer.Items.RemoteItem.GOOGLE_DRIVE))
    }
}
