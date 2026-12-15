package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskListScreenTest {
    private fun task(direction: Int) =
        Task(1).apply {
            title = "Backup"
            remoteId = "gdrive"
            remoteType = 3
            remotePath = "photos"
            localPath = "/sdcard/photos"
            this.direction = direction
        }

    @Test
    fun localToRemoteShowsLocalPathFirstAndRemoteSecond() {
        val row = taskRowUi(task(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE))
        assertEquals("Backup", row.title)
        assertEquals(R.string.sync, row.directionLabelRes)
        assertEquals(R.string.task_item_label_from, row.fromLabelRes)
        assertNull(row.fromId)
        assertEquals("/sdcard/photos", row.fromPath)
        assertEquals(R.string.task_item_label_to, row.toLabelRes)
        assertEquals("gdrive:", row.toId)
        assertEquals("photos", row.toPath)
    }

    @Test
    fun copyRemoteToLocalUsesCopyLabelAndRemoteFirst() {
        val row = taskRowUi(task(SyncDirectionObject.COPY_REMOTE_TO_LOCAL))
        assertEquals(R.string.copy, row.directionLabelRes)
        assertEquals("gdrive:", row.fromId)
        assertEquals("photos", row.fromPath)
        assertNull(row.toId)
        assertEquals("/sdcard/photos", row.toPath)
    }

    @Test
    fun bisyncUsesPathLabelsAndBisyncDirection() {
        for (
        direction in
        listOf(
            SyncDirectionObject.SYNC_BIDIRECTIONAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
        )
        ) {
            val row = taskRowUi(task(direction))
            assertEquals(R.string.bisync, row.directionLabelRes)
            assertEquals(R.string.task_item_label_from_bisync, row.fromLabelRes)
            assertEquals("gdrive:", row.fromId)
            assertEquals("photos", row.fromPath)
            assertEquals(R.string.task_item_label_to_bisync, row.toLabelRes)
            assertNull(row.toId)
            assertEquals("/sdcard/photos", row.toPath)
        }
    }

    @Test
    fun localCopyUsesCopyDirectionAndLocalFirst() {
        val row = taskRowUi(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE))
        assertEquals(R.string.copy, row.directionLabelRes)
        assertNull(row.fromId)
        assertEquals("/sdcard/photos", row.fromPath)
        assertEquals("gdrive:", row.toId)
        assertEquals("photos", row.toPath)
    }
}
