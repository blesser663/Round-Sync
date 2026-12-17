package ca.pkay.rcloneexplorer.workmanager

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.net.wifi.WifiManager
import android.os.Parcel
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.ProgressUpdater
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.futures.SettableFuture
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EphemeralWorkerCancellationTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = application
    private var rcloneInstallation: TestRcloneInstallation? = null
    private var sourceFile: File? = null

    private class DirectTaskExecutor : TaskExecutor {
        private val direct = Executor { command -> command.run() }
        private val serial =
            object : SerialExecutor {
                override fun execute(command: Runnable) {
                    command.run()
                }

                override fun hasPendingTasks(): Boolean = false
            }

        override fun getMainThreadExecutor(): Executor = direct

        override fun getSerialTaskExecutor(): SerialExecutor = serial
    }

    private class BlockingProcess : Process() {
        val readStarted = CountDownLatch(1)
        val destroys = AtomicInteger()
        private val destroyed = CountDownLatch(1)
        private val output = ByteArrayOutputStream()
        private val empty = ByteArrayInputStream(ByteArray(0))
        private val error =
            object : InputStream() {
                override fun read(): Int = waitForDestroy()

                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = waitForDestroy()

                private fun waitForDestroy(): Int {
                    readStarted.countDown()
                    try {
                        destroyed.await()
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw IOException("interrupted")
                    }
                    return -1
                }
            }

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = empty

        override fun getErrorStream(): InputStream = error

        override fun waitFor(): Int {
            try {
                destroyed.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            return 0
        }

        override fun exitValue(): Int = 0

        override fun destroy() {
            destroys.incrementAndGet()
            destroyed.countDown()
        }
    }

    private class RecordingForegroundUpdater(
        private val context: Context,
    ) : ForegroundUpdater {
        val generated = AtomicReference<ForegroundInfo?>()

        override fun setForegroundAsync(
            context: Context,
            id: UUID,
            foregroundInfo: ForegroundInfo,
        ): ListenableFuture<Void> {
            generated.set(foregroundInfo)
            NotificationManagerCompat
                .from(this.context)
                .notify(foregroundInfo.notificationId, foregroundInfo.notification)
            val future: SettableFuture<Void> = SettableFuture.create()
            future.set(null)
            return future
        }
    }

    @Before
    fun setUp() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        connectWifi()
        try {
            WorkManager.initialize(
                context,
                Configuration.Builder().setExecutor { command -> command.run() }.build(),
            )
        } catch (_: IllegalStateException) {
            // WorkManager is a process singleton and may already be initialized.
        }
        clearNotifications()
        sourceFile =
            File(context.cacheDir, "ephemeral-cancellation-source.txt").apply {
                writeText("source")
            }
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
        sourceFile?.delete()
        sourceFile = null
        clearNotifications()
    }

    @Test
    fun coroutineCancellationPropagatesAndRunsCleanupAndNotifications() =
        runBlocking {
            val process = BlockingProcess()
            val rclone = Rclone(application, ProcessExecutor { _, _ -> process })
            rcloneInstallation = installTestRclone(application, rclone)
            val foregroundUpdater = RecordingForegroundUpdater(context)
            val worker = worker(foregroundUpdater)
            val thrown = AtomicReference<Throwable?>()
            val job =
                launch(Dispatchers.IO) {
                    try {
                        worker.doWork()
                    } catch (error: CancellationException) {
                        thrown.set(error)
                        throw error
                    }
                }

            try {
                assertTrue(
                    "Transfer did not start reading process output",
                    process.readStarted.await(5, TimeUnit.SECONDS),
                )
                assertTrue(connectivityReceiverRegistered())
                withTimeout(5_000) { job.cancelAndJoin() }
            } finally {
                job.cancel()
                process.destroy()
            }

            assertTrue(thrown.get() is CancellationException)
            assertTrue(job.isCancelled)
            assertTrue(process.destroys.get() > 0)
            assertFalse(connectivityReceiverRegistered())

            val foreground = foregroundUpdater.generated.get()
            assertNotNull(foreground)
            val notifications = notificationManagerShadow()
            assertNull(notifications.getNotification(foreground!!.notificationId))
            val cancelled = notifications.allNotifications.singleOrNull()
            assertNotNull(cancelled)
            assertEquals(
                context.getString(R.string.worker_upload_cancelled),
                cancelled!!.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            )
            assertEquals(
                context.getString(R.string.operation_failed_cancelled),
                cancelled.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            )
        }

    @Test
    @Suppress("LongMethod")
    fun stubbornResidualBlocksConflictingTransferWithVisibleFailureAndRecovers() =
        runBlocking {
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                )
            val stubborn = ControlledNativeProcess(blockErrorStream = true)
            val normal = ControlledNativeProcess(initiallyExited = true, exitCode = 0)
            val current = AtomicReference<Process>(stubborn)
            val spawns = AtomicInteger()
            val rclone =
                Rclone(
                    application,
                    ProcessExecutor { _, _ ->
                        spawns.incrementAndGet()
                        current.get()
                    },
                )
            rcloneInstallation = installTestRclone(application, rclone)
            val foregroundUpdater = RecordingForegroundUpdater(context)
            val firstWorker =
                worker(foregroundUpdater).also {
                    it.processOwnershipRegistry = registry
                }
            val thrown = AtomicReference<Throwable?>()
            val job =
                launch(Dispatchers.IO) {
                    try {
                        firstWorker.doWork()
                    } catch (error: CancellationException) {
                        thrown.set(error)
                        throw error
                    }
                }
            try {
                assertTrue(stubborn.errorReadStarted.await(5, TimeUnit.SECONDS))
                val cancelStarted = System.nanoTime()
                withTimeout(5_000) { job.cancelAndJoin() }
                val cancelElapsedNanos = System.nanoTime() - cancelStarted

                assertTrue(thrown.get() is CancellationException)
                assertTrue(cancelElapsedNanos < TimeUnit.SECONDS.toNanos(2))
                assertTrue(stubborn.isProcessAlive())
                assertEquals(1, spawns.get())
                assertEquals(1, registry.unresolvedKeyCount())
                assertTrue(firstWorker.hasRetainedProcessReference)

                val secondWorker =
                    worker(foregroundUpdater).also {
                        it.processOwnershipRegistry = registry
                    }
                clearNotifications()
                assertTrue(notificationManagerShadow().allNotifications.isEmpty())
                val secondStarted = System.nanoTime()
                val secondResult = secondWorker.doWork()
                val secondElapsedNanos = System.nanoTime() - secondStarted

                assertTrue(secondResult is ListenableWorker.Result.Failure)
                assertTrue(secondElapsedNanos < TimeUnit.SECONDS.toNanos(2))
                assertEquals(1, spawns.get())
                assertEquals(1, registry.unresolvedKeyCount())
                val secondNotifications = notificationManagerShadow().allNotifications
                assertTrue(
                    secondNotifications.any {
                        it.extras
                            .getCharSequence(Notification.EXTRA_TEXT)
                            ?.toString()
                            ?.contains("previous rclone process is still running") == true
                    },
                )

                stubborn.markExited(0)
                awaitCondition { registry.activeKeyCount() == 0 }
                assertEquals(0, registry.unresolvedKeyCount())

                current.set(normal)
                val thirdWorker =
                    worker(foregroundUpdater).also {
                        it.processOwnershipRegistry = registry
                    }
                val thirdResult = thirdWorker.doWork()
                assertTrue(thirdResult is ListenableWorker.Result.Success)
                assertEquals(2, spawns.get())
                assertEquals(0, registry.activeKeyCount())
            } finally {
                job.cancel()
                stubborn.markExited(0)
                registry.clearForTests()
            }
        }

    private suspend fun awaitCondition(
        timeoutMillis: Long = 2_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            if (System.nanoTime() >= deadline) {
                throw AssertionError("Condition was not met within $timeoutMillis ms")
            }
            delay(5)
        }
    }

    private fun connectivityReceiverRegistered(): Boolean =
        shadowOf(application).registeredReceivers.any {
            it.intentFilter.hasAction(WifiManager.SUPPLICANT_CONNECTION_CHANGE_ACTION)
        }

    private fun clearNotifications() {
        NotificationManagerCompat.from(context).cancelAll()
    }

    private fun notificationManagerShadow() =
        shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)

    private fun connectWifi() {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowConnectivityManager = Shadows.shadowOf(connectivityManager)
        val networkInfo =
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_WIFI,
                0,
                true,
                NetworkInfo.State.CONNECTED,
            )
        shadowConnectivityManager.setActiveNetworkInfo(networkInfo)
        val activeNetwork = connectivityManager.activeNetwork!!
        val capabilities = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowConnectivityManager.setNetworkCapabilities(activeNetwork, capabilities)
    }

    private fun worker(foregroundUpdater: ForegroundUpdater): EphemeralWorker {
        val remote = RemoteItem("drive", "drive")
        val input =
            Data
                .Builder()
                .putString(EphemeralWorker.EPHEMERAL_TYPE, Type.UPLOAD.name)
                .putByteArray(EphemeralWorker.REMOTE, remoteBytes(remote))
                .putString(EphemeralWorker.UPLOAD_FILE, requireNotNull(sourceFile).absolutePath)
                .putString(EphemeralWorker.UPLOAD_TARGETPATH, "//drive")
                .build()
        val parameters =
            WorkerParameters(
                UUID.randomUUID(),
                input,
                emptyList(),
                WorkerParameters.RuntimeExtras(),
                0,
                0,
                Executor { command -> command.run() },
                DirectTaskExecutor(),
                WorkerFactory.getDefaultWorkerFactory(),
                object : ProgressUpdater {
                    override fun updateProgress(
                        context: Context,
                        id: UUID,
                        data: Data,
                    ): ListenableFuture<Void> = completedFuture()
                },
                foregroundUpdater,
            )
        return EphemeralWorker(context, parameters)
    }

    private fun completedFuture(): ListenableFuture<Void> {
        val future: SettableFuture<Void> = SettableFuture.create()
        future.set(null)
        return future
    }

    private fun remoteBytes(remote: RemoteItem): ByteArray {
        val parcel = Parcel.obtain()
        return try {
            remote.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }
}
