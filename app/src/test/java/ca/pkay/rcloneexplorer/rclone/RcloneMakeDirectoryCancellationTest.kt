package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class RcloneMakeDirectoryCancellationTest {
    @Test
    fun cancellingMakeDirectoryDestroysChildAndPropagatesCancellation() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val started = CountDownLatch(1)
            val destroyed = CountDownLatch(1)
            val destroyCount = AtomicInteger()
            val child =
                object : Process() {
                    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

                    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

                    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

                    override fun waitFor(): Int {
                        started.countDown()
                        Thread.sleep(60_000)
                        return 0
                    }

                    override fun exitValue(): Int = 0

                    override fun destroy() {
                        destroyCount.incrementAndGet()
                        destroyed.countDown()
                    }
                }
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> child },
                )
            var thrown: Throwable? = null
            var returned = false
            val job =
                launch(Dispatchers.Default) {
                    try {
                        rclone.makeDirectoryCancellable(RemoteItem("drive", "drive"), "new")
                        returned = true
                    } catch (e: Throwable) {
                        thrown = e
                    }
                }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            job.cancel()
            withTimeout(5_000) { job.join() }

            assertTrue("destroy was not called", destroyed.await(5, TimeUnit.SECONDS))
            assertTrue("child was not destroyed", destroyCount.get() > 0)
            assertTrue("makeDirectoryCancellable returned instead of throwing", !returned)
            assertTrue(
                "Expected CancellationException but got $thrown",
                thrown is CancellationException,
            )
        }
}
