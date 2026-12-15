package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class InitializationRecoveryGuardTest {
    private fun task(): Task =
        Task(77L).apply {
            remoteId = "drive"
            remoteType = 3
            remotePath = "remote/photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
        }

    @Test
    fun fileBackedGuardSurvivesNewInstancesAndForgetsResolvedTask() {
        val directory = Files.createTempDirectory("initialization-guard").toFile()
        try {
            val guard = InitializationRecoveryGuard(directory)
            guard.remember(task())
            assertEquals(InitializationRecoveryGuard.Match.MATCH, guard.matches(task()))
            assertEquals(
                InitializationRecoveryGuard.Match.MATCH,
                InitializationRecoveryGuard(directory).matches(task()),
            )

            val changed = task().apply { localPath = "local/changed" }
            assertEquals(InitializationRecoveryGuard.Match.NO_MATCH, guard.matches(changed))
            assertEquals(
                InitializationRecoveryGuard.Match.NO_MATCH,
                InitializationRecoveryGuard(directory).matches(task()),
            )

            guard.remember(task())
            InitializationRecoveryGuard(directory).forget(77L)
            assertEquals(InitializationRecoveryGuard.Match.NO_MATCH, guard.matches(task()))
        } finally {
            InitializationRecoveryGuard().forget(77L)
            directory.deleteRecursively()
        }
    }

    @Test
    fun unreadableMarkerFailsClosedInsteadOfBeingTreatedAsAbsent() {
        val directory = Files.createTempDirectory("initialization-guard-read-error").toFile()
        try {
            val marker = java.io.File(directory, "pending_initialization_77")
            assertTrue(marker.mkdirs())
            java.io.File(marker, "keep").writeText("x")
            val guard = InitializationRecoveryGuard(directory)
            assertEquals(InitializationRecoveryGuard.Match.READ_ERROR, guard.matches(task()))
            assertTrue(marker.isDirectory)
        } finally {
            InitializationRecoveryGuard().forget(77L)
            directory.deleteRecursively()
        }
    }

    @Test
    fun persistFailureIsReportedAndDoesNotDeleteObstruction() {
        val directory = Files.createTempDirectory("initialization-guard-fail").toFile()
        try {
            val obstruction = java.io.File(directory, "pending_initialization_77")
            assertTrue(obstruction.mkdirs())
            java.io.File(obstruction, "keep").writeText("x")
            val guard = InitializationRecoveryGuard(directory)
            assertFalse(guard.remember(task()))
            assertTrue(obstruction.isDirectory)
        } finally {
            InitializationRecoveryGuard().forget(77L)
            directory.deleteRecursively()
        }
    }
}
