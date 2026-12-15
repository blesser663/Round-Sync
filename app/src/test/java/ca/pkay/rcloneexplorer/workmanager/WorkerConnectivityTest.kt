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
    fun disconnectedAndUnavailableConnectionsBlockAllWorkers() {
        for (connection in listOf(Connection.DISCONNECTED, Connection.NOT_AVAILABLE)) {
            assertEquals(ConnectionFailure.NO_CONNECTION, WorkerConnectivity.evaluate(connection, false))
            assertEquals(ConnectionFailure.NO_CONNECTION, WorkerConnectivity.evaluate(connection, true))
        }
    }
}
