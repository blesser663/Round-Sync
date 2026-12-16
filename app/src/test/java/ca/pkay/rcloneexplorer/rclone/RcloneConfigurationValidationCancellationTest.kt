@file:Suppress("LargeClass")

package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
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
                assertTrue(validationProcess.streamsClosed.await(5, TimeUnit.SECONDS))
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
                assertTrue(validationProcess.streamsClosed.await(5, TimeUnit.SECONDS))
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
                assertTrue(validationProcess.streamsClosed.await(5, TimeUnit.SECONDS))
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
    fun cancellingBlockedSingleFileCopyReleasesTransactionAndDeletesPartialStaging() =
        runBlocking {
            val stream = BlockingInputStream()
            val uri = blockingContentUri(stream, "conf")
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> error("Validation must not run after cancellation") },
                )
            val job = launch(Dispatchers.Default) { rclone.copyConfigFile(uri) }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.interrupted.get())
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertEquals(oldConfig, configFile.readText())
                assertTrue(importTemps().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(
                    "available",
                    withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
                )
            } finally {
                stream.release()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun cancellingBlockedZipCopyReleasesTransactionAndDeletesArchive() =
        runBlocking {
            val stream = BlockingInputStream()
            val uri = blockingContentUri(stream, "zip")
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> error("Validation must not run after cancellation") },
                )
            val job = launch(Dispatchers.Default) { rclone.copyConfigFileFromZip(uri) }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.interrupted.get())
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertEquals(oldConfig, configFile.readText())
                assertTrue(importTemps().isEmpty())
                assertTrue(zipTemps().isEmpty())
                assertTrue(archiveTemps().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(
                    "available",
                    withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
                )
            } finally {
                stream.release()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun extractZipEntryCancellableClosesArchiveAndStreamWhenCancelledDuringInterruptIgnoringRead() =
        runBlocking {
            val source = File(context.cacheDir, "extract-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-target-${System.nanoTime()}.tmp")
            source.writeBytes(zipWithConfig(newConfig))
            val stream = InterruptIgnoringInputStream()
            val zipClosed = CountDownLatch(1)
            val configuration =
                Rclone(context, ProcessExecutor { _, _ -> error("Validation must not run") }).configuration
            val job =
                launch(Dispatchers.Default) {
                    configuration.extractZipEntryCancellable(
                        source,
                        "rclone.conf",
                        target,
                        hooks = ZipExtractionHooks(openZipFile = { BlockingZipFile(it, stream, zipClosed) }),
                    )
                }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                assertTrue(target.exists())
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
            } finally {
                stream.close()
                target.delete()
                source.delete()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun extractZipEntryCancellableClosesCrcStreamArchiveAndTargetOnCancellationDuringVerify() =
        runBlocking {
            val source = File(context.cacheDir, "extract-crc-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-crc-target-${System.nanoTime()}.tmp")
            source.writeBytes(zipWithConfig(newConfig))
            val stream = InterruptIgnoringInputStream()
            val zipClosed = CountDownLatch(1)
            val configuration =
                Rclone(context, ProcessExecutor { _, _ -> error("Validation must not run") }).configuration
            val job =
                launch(Dispatchers.Default) {
                    configuration.extractZipEntryCancellable(
                        source,
                        "rclone.conf",
                        target,
                        hooks =
                            ZipExtractionHooks(
                                openZipFile = { CloseTrackingZipFile(it, zipClosed) },
                                openCrcStream = { stream },
                            ),
                    )
                }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                assertTrue(target.exists())
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
            } finally {
                stream.close()
                target.delete()
                source.delete()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun extractZipEntryCancellableClosesStreamOpenedAfterCancellationWindow() =
        runBlocking {
            val source = File(context.cacheDir, "extract-window-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-window-target-${System.nanoTime()}.tmp")
            source.writeBytes(zipWithConfig(newConfig))
            val stream = InterruptIgnoringInputStream()
            val opened = CountDownLatch(1)
            val release = CountDownLatch(1)
            val zipClosed = CountDownLatch(1)
            val configuration =
                Rclone(context, ProcessExecutor { _, _ -> error("Validation must not run") }).configuration
            val job =
                launch(Dispatchers.Default) {
                    configuration.extractZipEntryCancellable(
                        source,
                        "rclone.conf",
                        target,
                        hooks =
                            ZipExtractionHooks(
                                openZipFile = { PausingZipFile(it, stream, opened, release, zipClosed) },
                            ),
                    )
                }
            try {
                assertTrue(opened.await(5, TimeUnit.SECONDS))
                job.cancel()
                release.countDown()
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
            } finally {
                release.countDown()
                stream.close()
                target.delete()
                source.delete()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun extractZipEntryCancellableClosesCrcStreamOpenedAfterCancellationWindow() =
        runBlocking {
            val source = File(context.cacheDir, "extract-crc-window-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-crc-window-target-${System.nanoTime()}.tmp")
            source.writeBytes(zipWithConfig(newConfig))
            val stream = InterruptIgnoringInputStream()
            val opened = CountDownLatch(1)
            val release = CountDownLatch(1)
            val zipClosed = CountDownLatch(1)
            val configuration =
                Rclone(context, ProcessExecutor { _, _ -> error("Validation must not run") }).configuration
            val job =
                launch(Dispatchers.Default) {
                    configuration.extractZipEntryCancellable(
                        source,
                        "rclone.conf",
                        target,
                        hooks =
                            ZipExtractionHooks(
                                openZipFile = { CloseTrackingZipFile(it, zipClosed) },
                                openCrcStream = {
                                    opened.countDown()
                                    awaitIgnoringInterrupt(release)
                                    stream
                                },
                            ),
                    )
                }
            try {
                assertTrue(opened.await(5, TimeUnit.SECONDS))
                assertTrue(target.exists())
                job.cancel()
                release.countDown()
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
            } finally {
                release.countDown()
                stream.close()
                target.delete()
                source.delete()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun extractZipEntryCancellableDeletesTargetWhenCancelledAfterVerifyBeforeReturn() =
        runBlocking {
            val source = File(context.cacheDir, "extract-post-verify-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-post-verify-target-${System.nanoTime()}.tmp")
            source.writeBytes(zipWithConfig(newConfig))
            val verified = CountDownLatch(1)
            val release = CountDownLatch(1)
            val zipClosed = CountDownLatch(1)
            val configuration =
                Rclone(context, ProcessExecutor { _, _ -> error("Validation must not run") }).configuration
            val job =
                launch(Dispatchers.Default) {
                    configuration.extractZipEntryCancellable(
                        source,
                        "rclone.conf",
                        target,
                        hooks =
                            ZipExtractionHooks(
                                openZipFile = { CloseTrackingZipFile(it, zipClosed) },
                                beforeReturn = {
                                    verified.countDown()
                                    awaitIgnoringInterrupt(release)
                                },
                            ),
                    )
                }
            try {
                assertTrue(verified.await(5, TimeUnit.SECONDS))
                assertTrue(target.exists())
                job.cancel()
                release.countDown()
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertFalse(target.exists())
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
            } finally {
                release.countDown()
                target.delete()
                source.delete()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun extractZipEntryCancellablePreservesFailureWhenZipCloseThrowsError() =
        runBlocking {
            val source = File(context.cacheDir, "extract-close-failure-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-close-failure-target-${System.nanoTime()}.tmp")
            source.writeBytes(zipWithConfig(newConfig))
            val closeFailure = AssertionError("zip close failure")
            val zipClosed = CountDownLatch(1)
            val configuration =
                Rclone(context, ProcessExecutor { _, _ -> error("Validation must not run") }).configuration
            val thrown =
                try {
                    configuration.extractZipEntryCancellable(
                        source,
                        "rclone.conf",
                        target,
                        hooks =
                            ZipExtractionHooks(
                                openZipFile = { FailingZipFile(it, closeFailure, zipClosed) },
                            ),
                    )
                    null
                } catch (e: IOException) {
                    e
                }
            try {
                assertTrue(thrown != null)
                assertTrue(
                    thrown!!.suppressed.any { it is AssertionError && it.message == closeFailure.message },
                )
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
            } finally {
                target.delete()
                source.delete()
            }
        }

    @Test
    fun extractZipEntryCancellablePreservesCancellationWhenZipCloseThrowsError() =
        runBlocking {
            val source = File(context.cacheDir, "extract-close-cancel-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-close-cancel-target-${System.nanoTime()}.tmp")
            source.writeBytes(zipWithConfig(newConfig))
            val stream = InterruptIgnoringInputStream()
            val closeFailure = AssertionError("zip close failure")
            val zipClosed = CountDownLatch(1)
            val cancellation = CompletableDeferred<CancellationException>()
            val configuration =
                Rclone(context, ProcessExecutor { _, _ -> error("Validation must not run") }).configuration
            val job =
                launch(Dispatchers.Default) {
                    try {
                        configuration.extractZipEntryCancellable(
                            source,
                            "rclone.conf",
                            target,
                            hooks =
                                ZipExtractionHooks(
                                    openZipFile = {
                                        BlockingZipFile(it, stream, zipClosed, closeFailure)
                                    },
                                ),
                        )
                        error("Expected cancellation")
                    } catch (e: CancellationException) {
                        cancellation.complete(e)
                        throw e
                    }
                }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
                val thrown = withTimeout(2_000) { cancellation.await() }
                assertTrue(
                    thrown.suppressed.any { it is AssertionError && it.message == closeFailure.message },
                )
            } finally {
                stream.close()
                target.delete()
                source.delete()
                withTimeoutOrNull(5_000) { job.cancelAndJoin() }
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

    private fun awaitIgnoringInterrupt(latch: CountDownLatch) {
        while (true) {
            try {
                latch.await()
                return
            } catch (_: InterruptedException) {
                // Keep waiting until the test releases the latch.
            }
        }
    }

    private fun blockingProcess(): ControllableProcess = ControllableProcess()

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

    private fun blockingContentUri(
        stream: InputStream,
        suffix: String,
    ): Uri {
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.validation/${System.nanoTime()}.$suffix")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { stream }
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

    private fun archiveTemps(): List<File> =
        context.cacheDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone-import-") }
            .orEmpty()

    private fun deleteTransientFiles() {
        (importTemps() + zipTemps() + validationLogs()).forEach { it.delete() }
        context.cacheDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone-import-") }
            ?.forEach { it.delete() }
    }

    private class ControllableProcess(
        private val waitAction: ((ControllableProcess) -> Int)? = null,
    ) : Process() {
        val waitStarted = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)
        val streamsClosed = CountDownLatch(1)
        private val lock = Object()
        private val stdin = TrackedOutputStream()
        private val stdout = LiveInputStream()
        private val stderr = LiveInputStream()

        override fun waitFor(): Int {
            waitStarted.countDown()
            waitAction?.let { return it(this) }
            synchronized(lock) {
                while (!destroyed.get()) {
                    try {
                        lock.wait()
                    } catch (_: InterruptedException) {
                        // A live process remains blocked in waitFor until destroy() terminates it.
                    }
                }
            }
            return 1
        }

        override fun destroy() {
            if (destroyed.compareAndSet(false, true)) {
                synchronized(lock) { lock.notifyAll() }
                stdin.closeFromProcess()
                stdout.closeFromProcess()
                stderr.closeFromProcess()
                streamsClosed.countDown()
            }
        }

        override fun destroyForcibly(): Process {
            destroy()
            return this
        }

        override fun isAlive(): Boolean = !destroyed.get()

        override fun exitValue(): Int {
            if (!destroyed.get()) {
                throw IllegalThreadStateException("process is still running")
            }
            return 1
        }

        override fun getOutputStream(): OutputStream {
            waitStarted.countDown()
            return stdin
        }

        override fun getInputStream(): InputStream {
            waitStarted.countDown()
            return stdout
        }

        override fun getErrorStream(): InputStream {
            waitStarted.countDown()
            return stderr
        }
    }

    private class LiveInputStream : InputStream() {
        private val lock = Object()
        private var closed = false

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            synchronized(lock) {
                while (!closed) {
                    try {
                        lock.wait()
                    } catch (_: InterruptedException) {
                        // Pipe reaches EOF only when destroy() closes it.
                    }
                }
            }
            return -1
        }

        override fun close() {
            closeFromProcess()
        }

        fun closeFromProcess() {
            synchronized(lock) {
                closed = true
                lock.notifyAll()
            }
        }
    }

    private class TrackedOutputStream : OutputStream() {
        private val lock = Object()
        private var closed = false

        override fun write(value: Int) {
            synchronized(lock) {
                if (closed) throw IOException("Stream closed")
            }
        }

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ) {
            synchronized(lock) {
                if (closed) throw IOException("Stream closed")
            }
        }

        override fun close() {
            closeFromProcess()
        }

        fun closeFromProcess() {
            synchronized(lock) {
                closed = true
            }
        }
    }

    private class BlockingInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
        val closed = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            readStarted.countDown()
            return try {
                release.await()
                -1
            } catch (e: InterruptedException) {
                interrupted.set(true)
                throw IOException("read interrupted", e)
            }
        }

        override fun close() {
            closed.countDown()
        }

        fun release() {
            release.countDown()
        }
    }

    private class InterruptIgnoringInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        val closed = CountDownLatch(1)
        private val lock = Object()
        private var released = false

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            readStarted.countDown()
            synchronized(lock) {
                while (!released) {
                    try {
                        lock.wait()
                    } catch (_: InterruptedException) {
                        // Deliberately ignore interruption; only close() unblocks this read.
                    }
                }
            }
            return -1
        }

        override fun close() {
            synchronized(lock) {
                released = true
                lock.notifyAll()
            }
            closed.countDown()
        }
    }

    private class BlockingZipFile(
        file: File,
        private val blockedStream: InputStream,
        private val closedLatch: CountDownLatch,
        private val closeFailure: Throwable? = null,
    ) : ZipFile(file) {
        override fun getInputStream(entry: ZipEntry): InputStream =
            if (entry.name == "rclone.conf") blockedStream else super.getInputStream(entry)

        override fun close() {
            try {
                super.close()
            } finally {
                closedLatch.countDown()
            }
            closeFailure?.let { throw it }
        }
    }

    private class CloseTrackingZipFile(
        file: File,
        private val closedLatch: CountDownLatch,
    ) : ZipFile(file) {
        override fun close() {
            try {
                super.close()
            } finally {
                closedLatch.countDown()
            }
        }
    }

    private class PausingZipFile(
        file: File,
        private val stream: InputStream,
        private val opened: CountDownLatch,
        private val release: CountDownLatch,
        private val closedLatch: CountDownLatch,
    ) : ZipFile(file) {
        override fun getInputStream(entry: ZipEntry): InputStream {
            if (entry.name != "rclone.conf") return super.getInputStream(entry)
            opened.countDown()
            while (true) {
                try {
                    release.await()
                    break
                } catch (_: InterruptedException) {
                    // Ignore interruption until the test releases the paused open.
                }
            }
            return stream
        }

        override fun close() {
            try {
                super.close()
            } finally {
                closedLatch.countDown()
            }
        }
    }

    private class FailingZipFile(
        file: File,
        private val closeFailure: Throwable,
        private val closedLatch: CountDownLatch,
    ) : ZipFile(file) {
        override fun getEntry(name: String): ZipEntry? = throw IOException("injected entry failure")

        override fun close() {
            try {
                super.close()
            } finally {
                closedLatch.countDown()
            }
            throw closeFailure
        }
    }
}
