package ca.pkay.rcloneexplorer.shell

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ConfigTransferControllerHostActivity : AppCompatActivity() {
    lateinit var controller: ConfigTransferController

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        val app = application as RoundSyncApplication
        controller =
            ConfigTransferController(
                activity = this,
                rcloneProvider = { app.container.rclone },
                onSetLockedConfigVisible = {},
                onCancelRemoteRefresh = {},
                onRenderEmptyPinnedRemotes = {},
                onRefreshPinnedRemotes = {},
                onStartRemotesFragment = {},
            )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ConfigTransferControllerTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(application.filesDir, "rclone.conf")
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        application.deleteDatabase(AppDatabase.NAME)
        configFile.delete()
        ShadowToast.reset()
        val rclone =
            Rclone(
                application,
                ProcessExecutor { _, _ -> TestProcess(exitCode = 0) },
            )
        rcloneInstallation = installTestRclone(application, rclone)
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
        AppDatabase.clearInstanceForTest()
        application.deleteDatabase(AppDatabase.NAME)
        configFile.delete()
        ShadowToast.reset()
    }

    private fun awaitCondition(
        description: String,
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() >= deadline) {
                throw AssertionError("Timed out waiting for $description")
            }
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private class BlockingOutputStream : OutputStream() {
        val writeStarted = CountDownLatch(1)
        val closed = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun write(b: Int) = blockingWrite()

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) = blockingWrite()

        private fun blockingWrite() {
            writeStarted.countDown()
            var released = false
            while (!released) {
                try {
                    release.await()
                    released = true
                } catch (_: InterruptedException) {
                    // Model a stream that ignores interruption until it is closed.
                }
            }
        }

        override fun close() {
            release.countDown()
            closed.countDown()
        }
    }

    @Test(timeout = 20_000)
    fun cancellingExportDoesNotShowErrorToast() {
        configFile.writeText("[drive]\ntype = local\n")
        val stream = BlockingOutputStream()
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.export/${System.nanoTime()}.zip")
        shadowOf(application.contentResolver).registerOutputStreamSupplier(uri) { stream }
        val activityController = Robolectric.buildActivity(ConfigTransferControllerHostActivity::class.java).setup()
        val activity = activityController.get()
        try {
            activity.controller.exportConfigFile()
            val started = shadowOf(activity).nextStartedActivityForResult
            assertNotNull("Export did not launch create-document picker", started)

            shadowOf(activity).receiveResult(
                started.intent,
                Activity.RESULT_OK,
                Intent().setData(uri),
            )
            assertTrue("Export never reached output stream", stream.writeStarted.await(5, TimeUnit.SECONDS))
            val exportScope = activity.lifecycleScope

            exportScope.cancel()

            awaitCondition("cancellation to close output stream") { stream.closed.count == 0L }
            awaitCondition("cancelled export coroutine to finish") {
                exportScope.coroutineContext[Job]?.isCompleted == true
            }
            assertNull("Cancelled export must not show an error toast", ShadowToast.getLatestToast())
        } finally {
            runCatching { activityController.pause().stop().destroy() }
            stream.close()
        }
    }
}
