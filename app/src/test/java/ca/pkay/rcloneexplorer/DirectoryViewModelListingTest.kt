package ca.pkay.rcloneexplorer

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DirectoryViewModelListingTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val remote = RemoteItem("drive", "drive")

    private class MissingExternalStorageContext(
        base: Context,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File? = null
    }

    private fun listingJson(name: String): String =
        """[{"Path":"$name","Name":"$name","Size":12,"ModTime":"2026-01-01T00:00:00Z",""" +
            """"MimeType":"text/plain","IsDir":false}]"""

    private fun rclone(processFactory: (Array<String>) -> ControlledProcess): Rclone =
        Rclone(context, ProcessExecutor { args, _ -> processFactory(args) })

    private fun activeListingJob(viewModel: DirectoryViewModel): Job {
        val field = DirectoryViewModel::class.java.getDeclaredField("running")
        field.isAccessible = true
        return field.get(viewModel) as Job
    }

    private fun completionLatch(job: Job): CountDownLatch {
        val completed = CountDownLatch(1)
        job.invokeOnCompletion { completed.countDown() }
        return completed
    }

    private fun awaitState(
        viewModel: DirectoryViewModel,
        predicate: (DirectoryViewModel.Listing?) -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!predicate(viewModel.state.value)) {
            check(System.nanoTime() < deadline) { "Timed out waiting for listing state: ${viewModel.state.value}" }
            Thread.sleep(5)
        }
    }

    @Test
    fun loadPublishesPendingStateThenCompletesWithParsedItems() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val process = ControlledProcess(listingJson("report.txt"), release, entered)
        val viewModel = DirectoryViewModel()
        val rclone = rclone { process }

        viewModel.load(rclone, remote, "//drive", root = false, silent = true)

        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val pending = viewModel.state.value
        assertEquals("drive", pending?.remote)
        assertEquals("//drive", pending?.path)
        assertTrue(pending?.loading == true)
        assertTrue(pending?.silent == true)
        assertNull(pending?.items)

        release.countDown()
        awaitState(viewModel) { it?.loading == false }

        val completed = viewModel.state.value
        assertEquals(listOf("report.txt"), completed?.items?.map { it.name })
        assertTrue(completed?.silent == true)
    }

    @Test
    fun failedListingClearsLoadingAndPublishesNullItems() {
        val process = ControlledProcess("", exitCode = 1)
        val viewModel = DirectoryViewModel()

        viewModel.load(rclone { process }, remote, "//drive/missing", root = false, silent = false)

        awaitState(viewModel) { it?.loading == false }
        val result = viewModel.state.value
        assertEquals("//drive/missing", result?.path)
        assertNull(result?.items)
        assertFalse(result?.silent == true)
    }

    @Test
    fun unavailableManagedLocalStoragePublishesErrorWithoutLaunchingProcess() {
        val spawns = AtomicInteger()
        val storageContext = MissingExternalStorageContext(context)
        val rclone =
            Rclone(
                storageContext,
                ProcessExecutor { _, _ ->
                    spawns.incrementAndGet()
                    ControlledProcess("[]")
                },
            )
        val viewModel = DirectoryViewModel()

        viewModel.load(rclone, RemoteItem("local", "local"), "//local", root = false, silent = false)

        awaitState(viewModel) { it?.loading == false }
        val result = viewModel.state.value
        assertEquals("//local", result?.path)
        assertNull(result?.items)
        assertEquals(DirectoryListingError.LOCAL_STORAGE_UNAVAILABLE, result?.error)
        assertEquals(0, spawns.get())
    }

    @Test
    fun newerLoadCancelsInFlightRequestAndItsDestroyedProcessCannotPublish() {
        val firstEntered = CountDownLatch(1)
        val firstRelease = CountDownLatch(1)
        val first = ControlledProcess(listingJson("stale.txt"), firstRelease, firstEntered)
        val second = ControlledProcess(listingJson("fresh.txt"))
        var calls = 0
        val viewModel = DirectoryViewModel()
        val rclone = rclone { if (calls++ == 0) first else second }

        viewModel.load(rclone, remote, "//drive", root = false, silent = false)
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS))
        val firstCompleted = completionLatch(activeListingJob(viewModel))

        viewModel.load(rclone, remote, "//drive/fresh", root = false, silent = false)
        awaitState(viewModel) { it?.path == "//drive/fresh" && it.loading == false }

        assertTrue(first.destroyed.await(5, TimeUnit.SECONDS))
        // Wait for the canceled listing coroutine to finish resuming on Main before the
        // dispatcher rule resets Dispatchers.Main.
        assertTrue(firstCompleted.await(5, TimeUnit.SECONDS))
        val result = viewModel.state.value
        assertEquals("//drive/fresh", result?.path)
        assertEquals(listOf("fresh.txt"), result?.items?.map { it.name })
    }

    @Test
    fun cancelClearsPublishedStateAndDestroysActiveProcess() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val process = ControlledProcess(listingJson("late.txt"), release, entered)
        val viewModel = DirectoryViewModel()

        viewModel.load(rclone { process }, remote, "//drive", root = false, silent = false)
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val canceledCompleted = completionLatch(activeListingJob(viewModel))

        viewModel.cancel()

        assertNull(viewModel.state.value)
        assertTrue(process.destroyed.await(5, TimeUnit.SECONDS))
        assertTrue(canceledCompleted.await(5, TimeUnit.SECONDS))
        assertNull(viewModel.state.value)
    }

    private class ControlledProcess(
        stdout: String,
        release: CountDownLatch? = null,
        private val started: CountDownLatch? = null,
        private val exitCode: Int = 0,
    ) : Process() {
        private val stdoutBytes = stdout.toByteArray()
        private val releaseLatch = release
        private val stopLatch = CountDownLatch(1)
        val destroyed = CountDownLatch(1)

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(stdoutBytes)

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int {
            started?.countDown()
            if (releaseLatch != null) {
                while (releaseLatch.count > 0L && stopLatch.count > 0L) {
                    Thread.sleep(5)
                }
            }
            return exitCode
        }

        override fun exitValue(): Int = exitCode

        override fun destroy() {
            destroyed.countDown()
            stopLatch.countDown()
        }
    }
}
