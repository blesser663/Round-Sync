package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationValidationCancellationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val oldConfig = "[old]\ntype = local\n"
    private val newConfig = "[new]\ntype = local\n"

    @Before
    fun setUp() {
        configFile.writeText(oldConfig)
        deleteTransientFiles()
    }

    @After
    fun tearDown() {
        configFile.delete()
        deleteTransientFiles()
    }

    @Test
    fun cancellingCopyConfigValidationDestroysProcessPromptlyAndReleasesTransaction() =
        runBlocking {
            val validationProcess = blockingProcess()
            val commands = Collections.synchronizedList(mutableListOf<List<String>>())
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        commands += args.toList()
                        validationProcess
                    },
                )
            val uri = contentUri(newConfig.toByteArray(Charsets.UTF_8), "conf")
            val job = launch(Dispatchers.Default) { rclone.copyConfigFile(uri) }
            try {
                assertTrue(validationProcess.waitStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(validationProcess.destroyed.get())
                assertTrue(commands.any { it.contains("listremotes") })
                assertEquals(oldConfig, configFile.readText())
                assertTrue(importTemps().isEmpty())
                assertTrue(validationLogs().isEmpty())
                val transactionAvailable =
                    withTimeout(2_000) {
                        ConfigFileCoordinator.withTransaction { "available" }
                    }
                assertEquals("available", transactionAvailable)
            } finally {
                validationProcess.destroy()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun cancellingZipCopyValidationDestroysProcessPromptlyAndCleansStagingAndLogs() =
        runBlocking {
            val validationProcess = blockingProcess()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> validationProcess },
                )
            val uri = contentUri(zipWithConfig(newConfig), "zip")
            val job = launch(Dispatchers.Default) { rclone.copyConfigFileFromZip(uri) }
            try {
                assertTrue(validationProcess.waitStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(validationProcess.destroyed.get())
                assertEquals(oldConfig, configFile.readText())
                assertTrue(importTemps().isEmpty())
                assertTrue(zipTemps().isEmpty())
                assertTrue(validationLogs().isEmpty())
                val transactionAvailable =
                    withTimeout(2_000) {
                        ConfigFileCoordinator.withTransaction { "available" }
                    }
                assertEquals("available", transactionAvailable)
            } finally {
                validationProcess.destroy()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun cancellingValidationUnderTransactionReleasesLockForWaitingReconnect() =
        runBlocking {
            val validationProcess = blockingProcess()
            val reconnectProcess = ControllableProcess { 0 }
            val commands = Collections.synchronizedList(mutableListOf<List<String>>())
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        val command = args.toList()
                        commands += command
                        if (command.contains("reconnect")) {
                            reconnectProcess
                        } else {
                            validationProcess
                        }
                    },
                )
            val uri = contentUri(newConfig.toByteArray(Charsets.UTF_8), "conf")
            val validationJob = launch(Dispatchers.Default) { rclone.copyConfigFile(uri) }
            var reconnectJob: Deferred<Int?>? = null
            try {
                assertTrue(validationProcess.waitStarted.await(5, TimeUnit.SECONDS))
                val reconnectWaiting = CountDownLatch(1)
                reconnectJob =
                    async(Dispatchers.Default) {
                        rclone.remoteCatalog.reconnectRemote(
                            RemoteItem("drive", "drive"),
                            onTransactionWait = { reconnectWaiting.countDown() },
                        ) { started ->
                            runInterruptible { started.waitFor() }
                        }
                    }
                assertTrue(reconnectWaiting.await(5, TimeUnit.SECONDS))
                assertFalse(
                    "Reconnect must wait while validation holds the config transaction",
                    reconnectJob!!.isCompleted,
                )

                withTimeout(2_000) { validationJob.cancelAndJoin() }

                assertTrue(validationJob.isCancelled)
                assertTrue(validationProcess.destroyed.get())
                assertEquals(oldConfig, configFile.readText())
                assertTrue(importTemps().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(1, commands.count { it.contains("listremotes") })
                assertEquals(0, withTimeout(2_000) { reconnectJob!!.await() })
            } finally {
                validationProcess.destroy()
                withTimeoutOrNull(5_000) { validationJob.cancelAndJoin() }
                withTimeoutOrNull(5_000) { reconnectJob?.cancelAndJoin() }
            }
        }

    @Test
    fun cancellingCopyConfigWaitingForReconnectSkipsValidationAndReleasesWaiter() =
        runBlocking {
            val reconnectProcess = blockingProcess()
            val commands = Collections.synchronizedList(mutableListOf<List<String>>())
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        val command = args.toList()
                        commands += command
                        if (command.contains("reconnect")) {
                            reconnectProcess
                        } else {
                            error("Validation must not run after cancellation")
                        }
                    },
                )
            val reconnectJob =
                launch(Dispatchers.Default) {
                    rclone.remoteCatalog.reconnectRemote(RemoteItem("drive", "drive")) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }
            try {
                assertTrue(reconnectProcess.waitStarted.await(5, TimeUnit.SECONDS))
                val waiterEntered = CountDownLatch(1)
                val uri = contentUri(newConfig.toByteArray(Charsets.UTF_8), "conf")
                val validationJob =
                    launch(Dispatchers.Default) {
                        ConfigFileCoordinator.withTransaction(
                            onWait = { waiterEntered.countDown() },
                        ) {
                            rclone.copyConfigFile(uri)
                        }
                    }
                assertTrue(waiterEntered.await(5, TimeUnit.SECONDS))

                withTimeout(2_000) { validationJob.cancelAndJoin() }

                assertTrue(validationJob.isCancelled)
                assertEquals(1, commands.count { it.contains("reconnect") })
                assertTrue(commands.none { it.contains("listremotes") })
                assertEquals(oldConfig, configFile.readText())
                assertTrue(importTemps().isEmpty())
                assertTrue(validationLogs().isEmpty())
            } finally {
                reconnectProcess.destroy()
                withTimeoutOrNull(5_000) { reconnectJob.cancelAndJoin() }
            }
        }

    @Test
    fun validationInterruptionMapsToExecutionErrorAndCleansLog() =
        runBlocking {
            val executor = Executors.newSingleThreadExecutor()
            val dispatcher = executor.asCoroutineDispatcher()
            val path = File(context.cacheDir, "interrupted-${System.nanoTime()}.conf")
            path.writeText(newConfig)
            try {
                val runner =
                    RcloneProcessRunner(
                        context,
                        ProcessExecutor { _, _ -> throw InterruptedException("interrupted validation") },
                    )
                val configuration = RcloneConfiguration(context, runner)
                val (result, interrupted) =
                    withContext(dispatcher) {
                        val validation = configuration.validateConfigCancellable(path.absolutePath)
                        validation to Thread.currentThread().isInterrupted
                    }

                assertEquals(ConfigValidation.EXECUTION_ERROR, result)
                assertTrue(interrupted)
                assertTrue(validationLogs().isEmpty())
            } finally {
                path.delete()
                dispatcher.close()
                executor.shutdownNow()
            }
        }

    private fun blockingProcess(): ControllableProcess =
        ControllableProcess { process ->
            while (!process.destroyed.get()) {
                try {
                    Thread.sleep(10)
                } catch (_: InterruptedException) {
                    Thread.interrupted()
                }
            }
            1
        }

    private fun contentUri(
        bytes: ByteArray,
        suffix: String,
    ): Uri {
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.validation/${System.nanoTime()}.$suffix")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            ByteArrayInputStream(bytes)
        }
        return uri
    }

    private fun zipWithConfig(config: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("rclone.conf"))
            zip.write(config.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun importTemps(): List<File> =
        context.filesDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone.conf-import-") }
            .orEmpty()

    private fun zipTemps(): List<File> =
        context.filesDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone.conf-zip-") }
            .orEmpty()

    private fun validationLogs(): List<File> =
        context.cacheDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone-config-check-") }
            .orEmpty()

    private fun deleteTransientFiles() {
        (importTemps() + zipTemps() + validationLogs()).forEach { it.delete() }
        context.cacheDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone-import-") }
            ?.forEach { it.delete() }
    }

    private class ControllableProcess(
        private val waitAction: (ControllableProcess) -> Int = { 0 },
    ) : Process() {
        val waitStarted = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)

        override fun waitFor(): Int {
            waitStarted.countDown()
            return waitAction(this)
        }

        override fun destroy() {
            destroyed.set(true)
        }

        override fun exitValue(): Int = 0

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
