package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationZipExtractionCancellationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val newConfig = "[new]\ntype = local\n"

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
    fun extractZipEntryCancellableThrowsZipCloseErrorWhenNoPrimaryFailure() =
        runBlocking {
            val source = File(context.cacheDir, "extract-close-only-source-${System.nanoTime()}.zip")
            val target = File(context.cacheDir, "extract-close-only-target-${System.nanoTime()}.tmp")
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
                                openZipFile = { CloseFailingZipFile(it, closeFailure, zipClosed) },
                            ),
                    )
                    null
                } catch (e: Throwable) {
                    e
                }
            try {
                assertTrue(thrown is AssertionError)
                assertEquals(closeFailure.message, (thrown as AssertionError).message)
                assertTrue(zipClosed.await(5, TimeUnit.SECONDS))
                assertEquals(newConfig, target.readText())
            } finally {
                target.delete()
                source.delete()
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

    private fun zipWithConfig(config: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("rclone.conf"))
            zip.write(config.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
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

    private class CloseFailingZipFile(
        file: File,
        private val closeFailure: Throwable,
        private val closedLatch: CountDownLatch,
    ) : ZipFile(file) {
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
