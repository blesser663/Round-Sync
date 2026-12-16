package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneMakeDirectoryDispatcherTest {
    private class RecordingContext(
        base: Context,
    ) : ContextWrapper(base) {
        private val recording = AtomicBoolean(false)
        val externalFilesDirThreads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())
        val filesDirThreads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())
        val cacheDirThreads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())

        fun startRecording() {
            recording.set(true)
        }

        override fun getExternalFilesDir(type: String?): File? {
            if (recording.get()) externalFilesDirThreads += Thread.currentThread()
            return super.getExternalFilesDir(type)
        }

        override fun getFilesDir(): File {
            if (recording.get()) filesDirThreads += Thread.currentThread()
            return super.getFilesDir()
        }

        override fun getCacheDir(): File {
            if (recording.get()) cacheDirThreads += Thread.currentThread()
            return super.getCacheDir()
        }
    }

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() >= deadline) error("Timed out waiting for condition")
            Thread.sleep(5)
        }
    }

    @Test
    fun makeDirectoryCancellableRunsSetupAndDiagnosticLoggingOffMain() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val context = RecordingContext(base)
        val rclone =
            Rclone(
                context,
                ProcessExecutor { _, _ -> TestProcess(exitCode = 1, errorText = "mkdir failed") },
            )
        context.startRecording()
        val result = AtomicReference<Boolean?>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            scope.launch {
                result.set(
                    rclone.makeDirectoryCancellable(
                        RemoteItem("drive", "local"),
                        "new",
                    ),
                )
            }
            awaitCondition { result.get() != null }

            assertEquals(false, result.get())
            val mainThread = Looper.getMainLooper().thread
            assertTrue(context.externalFilesDirThreads.isNotEmpty())
            assertTrue(context.filesDirThreads.isNotEmpty())
            assertTrue(context.cacheDirThreads.isNotEmpty())
            assertFalse(mainThread in context.externalFilesDirThreads)
            assertFalse(mainThread in context.filesDirThreads)
            assertFalse(mainThread in context.cacheDirThreads)
        } finally {
            scope.cancel()
        }
    }
}
