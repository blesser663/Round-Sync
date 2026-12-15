package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RcloneConfiguration
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneConfigUpdateTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun configUpdateUsesUpdateTaskWithoutDoubleObscure() {
        val captured = AtomicReference<Array<String>>()
        val configuration = configurationCapturing(captured)
        val options = mutableListOf("drive", "scope", "drive")

        val process = configuration.configUpdate(options)

        assertNotNull(process)
        process?.waitFor()
        assertFalse(options.contains("--obscure"))
        val command = captured.get()
        assertEquals("update", command[command.indexOf("config") + 1])
        assertFalse(command.contains("create"))
    }

    @Test
    fun configCreateStillUsesCreateTaskWithObscure() {
        val captured = AtomicReference<Array<String>>()
        val configuration = configurationCapturing(captured)
        val options = mutableListOf("drive", "scope", "drive")

        val process = configuration.configCreate(options)

        assertNotNull(process)
        process?.waitFor()
        assertEquals("--obscure", options.last())
        val command = captured.get()
        assertEquals("create", command[command.indexOf("config") + 1])
        assertFalse(command.contains("update"))
    }

    private fun configurationCapturing(captured: AtomicReference<Array<String>>): RcloneConfiguration {
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { args, _ ->
                    captured.set(args)
                    ProcessBuilder("sh", "-c", "exit 0").start()
                },
            )
        return RcloneConfiguration(context, runner)
    }
}
