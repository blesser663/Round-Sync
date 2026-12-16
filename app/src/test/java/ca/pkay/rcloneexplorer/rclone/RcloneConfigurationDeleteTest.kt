package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationDeleteTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun rclone(executor: ProcessExecutor) = Rclone(context, executor)

    @Test
    fun deleteRemoteFailsWhenRcloneExitsNonZero() {
        val commands = mutableListOf<List<String>>()
        val rclone =
            rclone(
                ProcessExecutor { args, _ ->
                    commands += args.toList()
                    DeleteProcess(exitCode = 1, errorText = "couldn't find remote")
                },
            )

        val thrown =
            try {
                runBlocking { rclone.deleteRemote("alpha") }
                null
            } catch (e: Exception) {
                e
            }

        assertNotNull("non-zero rclone exit must fail remote deletion", thrown)
        val failure = thrown as RcloneRemoteDeleteException
        assertEquals("alpha", failure.remoteName)
        assertEquals(1, failure.exitCode)
        assertTrue(commands.any { it.contains("delete") && it.contains("alpha") })
    }

    @Test
    fun deleteRemoteFailsWhenRcloneCannotStart() {
        val rclone =
            rclone(
                ProcessExecutor { _, _ ->
                    throw IOException("unable to start rclone")
                },
            )

        val thrown =
            try {
                runBlocking { rclone.deleteRemote("alpha") }
                null
            } catch (e: Exception) {
                e
            }

        assertNotNull("I/O failure must fail remote deletion", thrown)
        assertTrue(thrown is RcloneRemoteDeleteException)
        assertTrue((thrown as RcloneRemoteDeleteException).cause is IOException)
    }

    @Test
    fun deleteRemoteFailsWhenInterrupted() {
        val rclone =
            rclone(
                ProcessExecutor { _, _ ->
                    throw InterruptedException("interrupted while deleting")
                },
            )

        val thrown =
            try {
                runBlocking { rclone.deleteRemote("alpha") }
                null
            } catch (e: Exception) {
                e
            }

        assertNotNull("interruption must fail remote deletion", thrown)
        assertTrue(thrown is RcloneRemoteDeleteException)
        assertTrue((thrown as RcloneRemoteDeleteException).cause is InterruptedException)
    }

    @Test
    fun deleteRemoteSucceedsWhenRcloneExitsZero() {
        val commands = mutableListOf<List<String>>()
        val rclone =
            rclone(
                ProcessExecutor { args, _ ->
                    commands += args.toList()
                    DeleteProcess(exitCode = 0)
                },
            )

        runBlocking { rclone.deleteRemote("alpha") }

        assertEquals(1, commands.size)
        assertTrue(commands.single().contains("delete"))
        assertEquals("alpha", commands.single().last())
    }

    private class DeleteProcess(
        private val exitCode: Int,
        private val errorText: String = "",
    ) : Process() {
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(errorText.toByteArray())

        override fun waitFor(): Int = exitCode

        override fun exitValue(): Int = exitCode

        override fun destroy() = Unit
    }
}
