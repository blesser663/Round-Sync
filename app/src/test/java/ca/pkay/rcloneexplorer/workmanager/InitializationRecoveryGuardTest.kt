package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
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
            assertTrue(guard.matches(task()))
            assertTrue(InitializationRecoveryGuard(directory).matches(task()))

            val changed = task().apply { localPath = "local/changed" }
            assertFalse(guard.matches(changed))
            assertFalse(InitializationRecoveryGuard(directory).matches(task()))

            guard.remember(task())
            InitializationRecoveryGuard(directory).forget(77L)
            assertFalse(guard.matches(task()))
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
