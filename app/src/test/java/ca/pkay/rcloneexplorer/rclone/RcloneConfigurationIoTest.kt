package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationIoTest {
    private val base: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun validateConfigCancellableRunsOnInjectedDispatcherAndCleansRawLog() {
        val path = File(base.cacheDir, "validation-io-${System.nanoTime()}.conf")
        path.writeText("[drive]\ntype = local\n")
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "config-validation-io") }
        val dispatcher = executor.asCoroutineDispatcher()
        val processThread = AtomicReference<String>()
        try {
            val runner =
                RcloneProcessRunner(
                    base,
                    ProcessExecutor { args, _ ->
                        processThread.set(Thread.currentThread().name)
                        val logIndex = args.indexOf("--log-file")
                        val logFile = if (logIndex >= 0) File(args[logIndex + 1]) else null
                        val script =
                            if (logFile == null) {
                                "printf '%s' 'permission denied /secret/rclone.conf password=secret' >&2; exit 1"
                            } else {
                                "printf '%s' 'CRITICAL: permission denied /secret/rclone.conf password=secret' " +
                                    "> '${shellQuote(logFile.absolutePath)}'; " +
                                    "printf '%s' 'permission denied /secret/rclone.conf password=secret' >&2; exit 1"
                            }
                        ProcessBuilder("sh", "-c", script).start()
                    },
                )
            val configuration = RcloneConfiguration(base, runner, ioDispatcher = dispatcher)
            val callerThread = Thread.currentThread().name

            val result = runBlocking { configuration.validateConfigCancellable(path.absolutePath) }

            assertEquals(ConfigValidation.EXECUTION_ERROR, result)
            assertTrue(processThread.get().startsWith("config-validation-io"))
            assertNotEquals(callerThread, processThread.get())
            assertTrue(validationLogs().isEmpty())
        } finally {
            path.delete()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun searchExternalConfigRunsOnInjectedDispatcherAndReturnsValidatedFile() {
        val externalDir = File(base.cacheDir, "external-config-${System.nanoTime()}").apply { mkdirs() }
        val expected = File(externalDir, "rclone.conf").apply { writeText("[drive]\ntype = local\n") }
        val context = ExternalFilesContext(base, externalDir)
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "config-search-io") }
        val dispatcher = executor.asCoroutineDispatcher()
        val processThread = AtomicReference<String>()
        try {
            val runner =
                RcloneProcessRunner(
                    context,
                    ProcessExecutor { _, _ ->
                        processThread.set(Thread.currentThread().name)
                        ProcessBuilder("sh", "-c", "exit 0").start()
                    },
                )
            val configuration = RcloneConfiguration(context, runner, ioDispatcher = dispatcher)
            val callerThread = Thread.currentThread().name

            val uri = runBlocking { configuration.searchExternalConfigCancellable() }

            assertEquals(Uri.fromFile(expected), uri)
            assertTrue(processThread.get().startsWith("config-search-io"))
            assertNotEquals(callerThread, processThread.get())
            assertTrue(context.externalDirThreads.isNotEmpty())
            assertFalse(Thread.currentThread() in context.externalDirThreads)
            assertTrue(validationLogs().isEmpty())
        } finally {
            externalDir.deleteRecursively()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun searchExternalConfigMapsValidationLaunchFailureToNoConfig() {
        val externalDir = File(base.cacheDir, "external-config-${System.nanoTime()}").apply { mkdirs() }
        File(externalDir, "rclone.conf").writeText("[drive]\ntype = local\n")
        val context = ExternalFilesContext(base, externalDir)
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "config-search-failure-io") }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val runner =
                RcloneProcessRunner(
                    context,
                    ProcessExecutor { _, _ -> throw IOException("unable to spawn rclone") },
                )
            val configuration = RcloneConfiguration(context, runner, ioDispatcher = dispatcher)

            assertNull(runBlocking { configuration.searchExternalConfigCancellable() })
            assertTrue(validationLogs().isEmpty())
        } finally {
            externalDir.deleteRecursively()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    private fun validationLogs(): List<File> =
        base.cacheDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone-config-check-") }
            .orEmpty()

    private fun shellQuote(value: String): String = value.replace("'", "'\\''")

    private class ExternalFilesContext(
        base: Context,
        private val externalDir: File,
    ) : ContextWrapper(base) {
        val externalDirThreads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())

        override fun getExternalFilesDirs(type: String?): Array<File?> {
            externalDirThreads += Thread.currentThread()
            return arrayOf(externalDir)
        }
    }
}
