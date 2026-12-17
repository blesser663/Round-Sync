package ca.pkay.rcloneexplorer.workmanager

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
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
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EphemeralWorkerGenerationTest {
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

    private class RecordingForegroundUpdater(
        private val onForeground: () -> Unit = {},
    ) : ForegroundUpdater {
        override fun setForegroundAsync(
            context: Context,
            id: UUID,
            foregroundInfo: ForegroundInfo,
        ): ListenableFuture<Void> {
            onForeground()
            val future: SettableFuture<Void> = SettableFuture.create()
            future.set(null)
            return future
        }
    }

    @Before
    fun setUp() {
        ConfigurationGeneration.resetForTest(context)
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
            File(context.cacheDir, "ephemeral-generation-source.txt").apply {
                writeText("source")
            }
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
        sourceFile?.delete()
        sourceFile = null
        EphemeralTaskManager(context).cancel()
        clearNotifications()
        ConfigurationGeneration.resetForTest(context)
    }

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

    private fun clearNotifications() {
        NotificationManagerCompat.from(context).cancelAll()
    }

    private fun notificationManagerShadow() =
        shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)

    private fun remoteBytes(remote: RemoteItem): ByteArray {
        val parcel = Parcel.obtain()
        return try {
            remote.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }

    private fun uploadInput(generation: Long?): Data =
        Data
            .Builder()
            .putString(EphemeralWorker.EPHEMERAL_TYPE, Type.UPLOAD.name)
            .putByteArray(EphemeralWorker.REMOTE, remoteBytes(RemoteItem("drive", "drive")))
            .putString(EphemeralWorker.UPLOAD_FILE, requireNotNull(sourceFile).absolutePath)
            .putString(EphemeralWorker.UPLOAD_TARGETPATH, "//drive/dest")
            .apply {
                if (generation != null) {
                    putLong(EphemeralWorker.CONFIG_GENERATION, generation)
                }
            }.build()

    private fun worker(
        input: Data,
        foregroundUpdater: ForegroundUpdater = RecordingForegroundUpdater(),
    ): EphemeralWorker {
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

    private fun installRclone(spawns: AtomicInteger) {
        val rclone =
            Rclone(
                application,
                ProcessExecutor { _, _ ->
                    spawns.incrementAndGet()
                    TestProcess()
                },
            )
        rcloneInstallation = installTestRclone(application, rclone)
    }

    @Test
    fun staleQueuedEphemeralTransferIsRejectedWithoutSpawningProcess() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val spawns = AtomicInteger()
            installRclone(spawns)

            val result = worker(uploadInput(generation = 0L)).doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertTrue(
                notificationManagerShadow().allNotifications.any {
                    it.extras
                        .getCharSequence(Notification.EXTRA_TEXT)
                        ?.toString() == context.getString(R.string.operation_failed_cancelled)
                },
            )
        }

    @Test
    fun legacyQueuedEphemeralInputWithoutGenerationIsRejectedAfterImport() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val spawns = AtomicInteger()
            installRclone(spawns)

            val result = worker(uploadInput(generation = null)).doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
        }

    @Test
    fun legacyQueuedEphemeralInputWithoutGenerationRunsBeforeFirstImport() =
        runBlocking {
            val spawns = AtomicInteger()
            installRclone(spawns)

            val result = worker(uploadInput(generation = null)).doWork()

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(1, spawns.get())
        }

    @Test
    fun currentGenerationEphemeralTransferRuns() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val spawns = AtomicInteger()
            installRclone(spawns)

            val result = worker(uploadInput(generation = 1L)).doWork()

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(1, spawns.get())
        }

    @Test
    fun configurationChangeBetweenValidationAndSpawnRejectsEphemeralTransfer() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val spawns = AtomicInteger()
            installRclone(spawns)
            val updater =
                RecordingForegroundUpdater {
                    ConfigurationGeneration.advance(context)
                }

            val result = worker(uploadInput(generation = 1L), updater).doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertEquals(2L, ConfigurationGeneration.current(context))
        }

    private fun workSpecInput(info: androidx.work.WorkInfo): Data =
        runBlocking(Dispatchers.IO) {
            val workManager = WorkManager.getInstance(context)
            val database = workManager.javaClass.getMethod("getWorkDatabase").invoke(workManager)
            val dao = database.javaClass.getMethod("workSpecDao").invoke(database)
            val spec =
                dao.javaClass
                    .getMethod("getWorkSpec", String::class.java)
                    .invoke(dao, info.id.toString())
            spec.javaClass.getField("input").get(spec) as Data
        }

    @Test
    fun queuedEphemeralWorkCapturesCurrentConfigurationGeneration() {
        ConfigurationGeneration.advance(context)
        ConfigurationGeneration.advance(context)
        val tag =
            EphemeralTaskManager.queueUpload(
                context,
                RemoteItem("drive", "drive"),
                requireNotNull(sourceFile).absolutePath,
                "//drive/dest",
                "ephemeral-generation-source.txt",
            )
        val infos =
            WorkManager
                .getInstance(context)
                .getWorkInfosByTag(tag)
                .get(5, TimeUnit.SECONDS)
        val input = workSpecInput(infos.single())
        assertNotNull(input)
        assertEquals(2L, input.getLong(EphemeralWorker.CONFIG_GENERATION, -1L))
    }
}
