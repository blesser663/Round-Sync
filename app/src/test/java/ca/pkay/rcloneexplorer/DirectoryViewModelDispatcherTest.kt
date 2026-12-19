package ca.pkay.rcloneexplorer

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DirectoryViewModelDispatcherTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val remote = RemoteItem("drive", "drive")

    private class CountingDispatcher(
        private val delegate: CoroutineDispatcher,
    ) : CoroutineDispatcher() {
        val dispatches = AtomicInteger()

        override fun dispatch(
            context: kotlin.coroutines.CoroutineContext,
            block: Runnable,
        ) {
            dispatches.incrementAndGet()
            delegate.dispatch(context, block)
        }
    }

    private class ImmediateProcess(
        private val output: String,
    ) : Process() {
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(output.toByteArray())

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = 0

        override fun destroy() = Unit
    }

    @Test
    fun listingRunsOnInjectedDispatcherAndReleasesCompletedRequestReferences() {
        val dispatcher = CountingDispatcher(Dispatchers.IO)
        val processThread = arrayOfNulls<Thread>(1)
        val json =
            """[{"Path":"report.txt","Name":"report.txt","Size":12,""" +
                """"ModTime":"2026-01-01T00:00:00Z","MimeType":"text/plain","IsDir":false}]"""
        val rclone =
            Rclone(
                context,
                ProcessExecutor { _, _ ->
                    processThread[0] = Thread.currentThread()
                    ImmediateProcess(json)
                },
            )
        val viewModel = DirectoryViewModel(ioDispatcher = dispatcher)

        viewModel.load(rclone, remote, "//drive", root = false, silent = true)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (viewModel.state.value?.loading != false) {
            check(System.nanoTime() < deadline) {
                "Timed out waiting for listing state: ${viewModel.state.value}"
            }
            Thread.sleep(5)
        }

        assertTrue(dispatcher.dispatches.get() > 0)
        val workerThread = requireNotNull(processThread[0])
        assertFalse(workerThread === Looper.getMainLooper().thread)
        val completed = viewModel.state.value
        assertEquals(listOf("report.txt"), completed?.items?.map { it.name })
        assertNull(readPrivateField(viewModel, "request"))
        assertNull(readPrivateField(viewModel, "running"))
    }

    @Test
    fun synchronousDispatcherDoesNotRetainCompletedJob() {
        val json =
            """[{"Path":"report.txt","Name":"report.txt","Size":12,""" +
                """"ModTime":"2026-01-01T00:00:00Z","MimeType":"text/plain","IsDir":false}]"""
        val rclone = Rclone(context, ProcessExecutor { _, _ -> ImmediateProcess(json) })
        val viewModel =
            DirectoryViewModel(ioDispatcher = UnconfinedTestDispatcher())

        viewModel.load(rclone, remote, "//drive", root = false, silent = true)

        val completed = viewModel.state.value
        assertEquals(false, completed?.loading)
        assertEquals(listOf("report.txt"), completed?.items?.map { it.name })
        assertNull(readPrivateField(viewModel, "request"))
        assertNull(readPrivateField(viewModel, "running"))
    }

    private fun readPrivateField(
        target: Any,
        name: String,
    ): Any? {
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(target)
    }
}
