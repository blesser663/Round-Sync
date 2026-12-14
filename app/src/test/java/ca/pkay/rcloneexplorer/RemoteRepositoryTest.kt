package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteRepositoryTest {
    @Test fun snapshotDoesNotReenterGetter() {
        var reads = 0
        val source = mutableListOf(RemoteItem("first", "local"))
        val repository = RemoteRepository { reads++; source }
        val snapshot = repository.refresh()
        source.clear()
        assertEquals(1, snapshot.size)
        assertEquals(listOf("first"), snapshot.map { it.name })
        assertEquals(1, reads)
        assertEquals(0, repository.refresh().size)
        assertEquals(2, reads)
    }
}
