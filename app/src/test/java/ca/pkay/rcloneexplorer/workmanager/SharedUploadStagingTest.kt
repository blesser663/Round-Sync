// Test class intentionally groups the shared-upload staging scenarios and their fakes.
@file:Suppress("LargeClass")

package ca.pkay.rcloneexplorer.workmanager

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.net.wifi.WifiManager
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
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedUploadStagingTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = application
    private var rcloneInstallation: TestRcloneInstallation? = null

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

    private class RecordingForegroundUpdater : ForegroundUpdater {
        override fun setForegroundAsync(
            context: Context,
            id: UUID,
            foregroundInfo: ForegroundInfo,
        ): ListenableFuture<Void> {
            NotificationManagerCompat
                .from(context)
                .notify(foregroundInfo.notificationId, foregroundInfo.notification)
            val future: SettableFuture<Void> = SettableFuture.create()
            future.set(null)
            return future
        }
    }

    private class UploadRecorder(
        private val started: CountDownLatch? = null,
        private val release: CountDownLatch? = null,
    ) {
        val spawns = AtomicInteger()
        val destinations = ConcurrentHashMap<String, String>()
        val sources = Collections.synchronizedList(ArrayList<String>())

        fun executor(): ProcessExecutor =
            ProcessExecutor { args, _ ->
                val command = args.toList()
                val copyIndex = command.indexOf("copy")
                if (copyIndex >= 0) {
                    started?.countDown()
                    release?.await(5, TimeUnit.SECONDS)
                    spawns.incrementAndGet()
                    val localPath = command[copyIndex + 1]
                    val target = command[copyIndex + 2]
                    sources.add(localPath)
                    destinations[target] = File(localPath).readText()
                }
                TestProcess()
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
        SharedUploadStaging.root(context)?.deleteRecursively()
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
        clearNotifications()
        SharedUploadStaging.root(context)?.deleteRecursively()
    }

    private fun stageUpload(
        name: String,
        content: String,
    ): File =
        requireNotNull(SharedUploadStaging.createStagingFile(context, name)).apply {
            writeText(content)
        }

    private fun installRclone(recorder: UploadRecorder) {
        rcloneInstallation =
            installTestRclone(application, Rclone(application, recorder.executor()))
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

    private fun worker(input: Data): EphemeralWorker {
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
                RecordingForegroundUpdater(),
            )
        return EphemeralWorker(context, parameters)
    }

    private fun completedFuture(): ListenableFuture<Void> {
        val future: SettableFuture<Void> = SettableFuture.create()
        future.set(null)
        return future
    }

    @Test
    fun stagingPathsAreUniqueAndCleanupRejectsUnownedFiles() {
        val first = requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg"))
        val second = requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg"))
        first.writeText("alpha")
        second.writeText("beta")

        assertTrue(first.absolutePath != second.absolutePath)
        assertTrue(first.parentFile != second.parentFile)
        assertEquals("image.jpg", first.name)
        assertEquals("image.jpg", second.name)
        assertTrue(SharedUploadStaging.isOwned(context, first))
        assertTrue(SharedUploadStaging.isOwned(context, second))

        val unowned =
            File(requireNotNull(context.externalCacheDir), "keep-me.txt").apply {
                writeText("keep")
            }
        try {
            assertFalse(SharedUploadStaging.isOwned(context, unowned))
            assertFalse(SharedUploadStaging.deleteOwned(context, unowned))
            assertTrue(unowned.exists())

            assertTrue(SharedUploadStaging.deleteOwned(context, first))
            assertFalse(first.exists())
            assertFalse(first.parentFile!!.exists())
            assertTrue(second.exists())
            assertEquals("beta", second.readText())
        } finally {
            unowned.delete()
        }
    }

    @Test
    fun sanitizeDisplayNameStripsTraversalAndControlCharacters() {
        assertEquals("image.jpg", SharedUploadStaging.sanitizeDisplayName("image.jpg"))
        assertEquals("passwd", SharedUploadStaging.sanitizeDisplayName("../../passwd"))
        assertFalse(SharedUploadStaging.sanitizeDisplayName("..").contains("/"))
        assertTrue(SharedUploadStaging.sanitizeDisplayName("\u0000\n").isNotBlank())
    }

    @Test
    fun workerUploadsStagedFileToIntendedNameAndDeletesOwnedStaging() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                    writeText("alpha")
                }
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    staged.absolutePath,
                    "//drive/dest",
                    "image.jpg",
                    sharedStaging = true,
                )

            val result = worker(input).doWork()

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(1, recorder.spawns.get())
            assertEquals(listOf(staged.absolutePath), recorder.sources.toList())
            assertEquals("alpha", recorder.destinations.values.single())
            assertTrue(
                recorder.destinations.keys
                    .single()
                    .contains("dest"),
            )
            assertFalse(staged.exists())
            assertFalse(staged.parentFile!!.exists())
        }

    @Test
    fun workerUploadUsesExplicitRootModeFromQueuedData() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                    writeText("alpha")
                }
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "sftp"),
                    staged.absolutePath,
                    "//drive",
                    "image.jpg",
                    sharedStaging = true,
                    startAtRoot = true,
                )
            assertTrue(
                input.getBoolean(EphemeralWorker.UPLOAD_TARGET_START_AT_ROOT, false),
            )

            val result = worker(input).doWork()

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(1, recorder.spawns.get())
            assertEquals("alpha", recorder.destinations.values.single())
            assertEquals("drive:/", recorder.destinations.keys.single())
            assertFalse(staged.exists())
        }

    @Test
    fun delayedEqualNamedUploadsToDifferentDestinationsKeepDistinctBytesAndCleanUp() =
        runBlocking {
            val started = CountDownLatch(2)
            val release = CountDownLatch(1)
            val recorder = UploadRecorder(started, release)
            installRclone(recorder)
            val first = stageUpload("image.jpg", "alpha")
            val second = stageUpload("image.jpg", "beta")
            val firstInput =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    first.absolutePath,
                    "//drive/destA",
                    "image.jpg",
                    sharedStaging = true,
                )
            val secondInput =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    second.absolutePath,
                    "//drive/destB",
                    "image.jpg",
                    sharedStaging = true,
                )

            val firstJob = async(Dispatchers.IO) { worker(firstInput).doWork() }
            val secondJob = async(Dispatchers.IO) { worker(secondInput).doWork() }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                assertTrue(first.exists())
                assertTrue(second.exists())
                assertEquals("alpha", first.readText())
                assertEquals("beta", second.readText())
                release.countDown()
                val firstResult = firstJob.await()
                val secondResult = secondJob.await()
                assertTrue(firstResult is ListenableWorker.Result.Success)
                assertTrue(secondResult is ListenableWorker.Result.Success)
            } finally {
                release.countDown()
            }

            val byDestA =
                recorder.destinations.entries
                    .single { it.key.contains("destA") }
                    .value
            val byDestB =
                recorder.destinations.entries
                    .single { it.key.contains("destB") }
                    .value
            assertEquals("alpha", byDestA)
            assertEquals("beta", byDestB)
            assertFalse(first.exists())
            assertFalse(second.exists())
            assertFalse(first.parentFile!!.exists())
            assertFalse(second.parentFile!!.exists())
        }

    @Test
    fun missingStagedFileFailsCleanlyWithoutStartingRclone() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                    writeText("alpha")
                }
            val parent = staged.parentFile!!
            assertTrue(staged.delete())
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    staged.absolutePath,
                    "//drive/dest",
                    "image.jpg",
                    sharedStaging = true,
                )

            val result = worker(input).doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, recorder.spawns.get())
            assertFalse(staged.exists())
            assertFalse(parent.exists())
        }

    @Test
    fun mismatchedStoredDestinationNameFailsCleanlyAndDeletesOwnedStaging() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "actual.jpg")).apply {
                    writeText("alpha")
                }
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    staged.absolutePath,
                    "//drive/dest",
                    "other.jpg",
                    sharedStaging = true,
                )

            val result = worker(input).doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, recorder.spawns.get())
            assertFalse(staged.exists())
        }

    @Test
    fun legacyUploadWithoutNameKeyStillWorksAndLeavesUnownedSourceFile() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val legacySource =
                File(requireNotNull(context.cacheDir), "legacy-source.txt").apply {
                    writeText("legacy")
                }
            try {
                val input =
                    Data
                        .Builder()
                        .putString(EphemeralWorker.EPHEMERAL_TYPE, Type.UPLOAD.name)
                        .putByteArray(EphemeralWorker.REMOTE, remoteBytes(RemoteItem("drive", "drive")))
                        .putString(EphemeralWorker.UPLOAD_FILE, legacySource.absolutePath)
                        .putString(EphemeralWorker.UPLOAD_TARGETPATH, "//drive/dest")
                        .build()

                val result = worker(input).doWork()

                assertTrue(result is ListenableWorker.Result.Success)
                assertEquals("legacy", recorder.destinations.values.single())
                assertTrue(legacySource.exists())
            } finally {
                legacySource.delete()
            }
        }

    @Test
    fun cleanupStaleDeletesOnlyOldInactiveStagingAndPreservesActiveAndUnownedEntries() {
        val now = System.currentTimeMillis()
        val staleThreshold = SharedUploadStaging.STALE_AFTER_MILLIS
        val oldTimestamp = now - staleThreshold - 60_000L
        val stale =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "stale.txt")).apply {
                writeText("stale")
                setLastModified(oldTimestamp)
            }
        val active =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "active.txt")).apply {
                writeText("active")
                setLastModified(oldTimestamp)
            }
        SharedUploadStaging.markInactive(context, stale)
        val cacheRoot = requireNotNull(context.externalCacheDir)
        val unownedCache =
            File(cacheRoot, "unrelated-cache.txt").apply {
                writeText("keep")
                setLastModified(oldTimestamp)
            }
        // Legacy versions had no ownership metadata, so an orphan directly in externalCacheDir
        // cannot be distinguished from other app cache files and must not be guessed.
        val legacyOrphan =
            File(cacheRoot, "legacy-orphan.txt").apply {
                writeText("keep")
                setLastModified(oldTimestamp)
            }
        val unknownDir =
            File(requireNotNull(SharedUploadStaging.root(context)), "not-a-staging-uuid")
                .apply {
                    mkdirs()
                }
        val unknownFile =
            File(unknownDir, "old.txt").apply {
                writeText("keep")
                setLastModified(oldTimestamp)
            }
        try {
            val deleted = SharedUploadStaging.cleanupStale(context, now, staleThreshold)

            assertEquals(2, deleted)
            assertFalse(stale.exists())
            assertFalse(stale.parentFile!!.exists())
            assertTrue(active.exists())
            assertEquals("active", active.readText())
            assertTrue(SharedUploadStaging.isActive(context, active))
            assertTrue(unownedCache.exists())
            assertTrue(legacyOrphan.exists())
            assertTrue(unknownFile.exists())
        } finally {
            SharedUploadStaging.markInactive(context, active)
            SharedUploadStaging.deleteOwned(context, active)
            SharedUploadStaging.deleteOwned(context, stale)
            unknownFile.delete()
            unknownDir.delete()
            unownedCache.delete()
            legacyOrphan.delete()
        }
    }

    @Test
    fun activeWorkerStagedFileIsNeverRemovedByStaleCleanup() =
        runBlocking {
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val recorder = UploadRecorder(started, release)
            installRclone(recorder)
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                    writeText("alpha")
                    setLastModified(
                        System.currentTimeMillis() -
                            SharedUploadStaging.STALE_AFTER_MILLIS -
                            60_000L,
                    )
                }
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    staged.absolutePath,
                    "//drive/dest",
                    "image.jpg",
                    sharedStaging = true,
                )
            val job = async(Dispatchers.IO) { worker(input).doWork() }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                assertEquals(0, SharedUploadStaging.cleanupStale(context))
                assertTrue(staged.exists())
                assertEquals("alpha", staged.readText())
            } finally {
                release.countDown()
            }

            assertTrue(job.await() is ListenableWorker.Result.Success)
            assertFalse(staged.exists())
            assertFalse(staged.parentFile!!.exists())
        }

    @Test
    fun explicitSharedStagingMarkerCleansLegacyExternalCacheUploadWithoutDeletingSibling() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val cacheRoot = requireNotNull(context.externalCacheDir)
            val suffix = System.nanoTime()
            val legacySource =
                File(cacheRoot, "legacy-shared-$suffix.txt").apply {
                    writeText("legacy")
                }
            val sibling =
                File(cacheRoot, "unrelated-cache-$suffix.txt").apply {
                    writeText("keep")
                }
            try {
                val input =
                    EphemeralTaskManager.uploadData(
                        RemoteItem("drive", "drive"),
                        legacySource.absolutePath,
                        "//drive/dest",
                        sharedStaging = true,
                    )

                val result = worker(input).doWork()

                assertTrue(result is ListenableWorker.Result.Success)
                assertEquals("legacy", recorder.destinations.values.single())
                assertFalse(legacySource.exists())
                assertTrue(sibling.exists())
            } finally {
                legacySource.delete()
                sibling.delete()
            }
        }

    @Test
    fun normalExplorerUploadFromExternalCachePreservesSourceFile() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val cacheRoot = requireNotNull(context.externalCacheDir)
            val suffix = System.nanoTime()
            val source =
                File(cacheRoot, "update-$suffix.apk").apply {
                    writeText("apk")
                }
            try {
                val input =
                    EphemeralTaskManager.uploadData(
                        RemoteItem("drive", "drive"),
                        source.absolutePath,
                        "//drive/dest",
                    )

                val result = worker(input).doWork()

                assertTrue(result is ListenableWorker.Result.Success)
                assertEquals("apk", recorder.destinations.values.single())
                assertTrue(source.exists())
                assertEquals("apk", source.readText())
            } finally {
                source.delete()
            }
        }

    @Test
    fun oldUnmarkedSharedStagingJobSkipsCleanupAndPreservesStagedFile() =
        runBlocking {
            val recorder = UploadRecorder()
            installRclone(recorder)
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "old-job.txt")).apply {
                    writeText("old")
                }
            val input =
                Data
                    .Builder()
                    .putString(EphemeralWorker.EPHEMERAL_TYPE, Type.UPLOAD.name)
                    .putByteArray(EphemeralWorker.REMOTE, remoteBytes(RemoteItem("drive", "drive")))
                    .putString(EphemeralWorker.UPLOAD_FILE, staged.absolutePath)
                    .putString(EphemeralWorker.UPLOAD_TARGETPATH, "//drive/dest")
                    .build()

            val result = worker(input).doWork()

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals("old", recorder.destinations.values.single())
            assertTrue(staged.exists())
            assertTrue(SharedUploadStaging.deleteOwned(context, staged))
        }

    @Test
    fun persistedActiveReferencePreservesOldStagedFileForRestoredSavedStateAcrossRestart() {
        val now = System.currentTimeMillis()
        val oldTimestamp = now - SharedUploadStaging.STALE_AFTER_MILLIS - 60_000L
        val staged =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "restored.txt")).apply {
                writeText("restored")
                setLastModified(oldTimestamp)
            }
        // Simulate process restart: drop the process-local marker, then restore the
        // ownership reference written when SharingActivity saved its state.
        SharedUploadStaging.markInactive(context, staged)
        SharedUploadStaging.markActive(context, staged)

        assertEquals(
            0,
            SharedUploadStaging.cleanupStale(context, now, SharedUploadStaging.STALE_AFTER_MILLIS),
        )
        assertTrue(staged.exists())
        assertEquals("restored", staged.readText())
        assertTrue(SharedUploadStaging.isActive(context, staged))

        SharedUploadStaging.deleteOwned(context, staged)
    }

    @Test
    fun expiredPersistedActiveReferenceAllowsStaleCleanup() {
        val now = System.currentTimeMillis()
        val oldTimestamp = now - SharedUploadStaging.STALE_AFTER_MILLIS - 60_000L
        val stale =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "expired.txt")).apply {
                writeText("expired")
                setLastModified(oldTimestamp)
            }
        SharedUploadStaging.markActive(context, stale)

        val futureNow = System.currentTimeMillis() + SharedUploadStaging.STALE_AFTER_MILLIS + 10_000L
        assertEquals(
            2,
            SharedUploadStaging
                .cleanupStale(context, futureNow, SharedUploadStaging.STALE_AFTER_MILLIS),
        )
        assertFalse(stale.exists())
        assertFalse(stale.parentFile!!.exists())
        assertFalse(SharedUploadStaging.isActive(context, stale))
    }

    @Test
    fun activeMarkerActivationConcurrentWithStaleCleanupPreservesFile() {
        val now = System.currentTimeMillis()
        val oldTimestamp = now - SharedUploadStaging.STALE_AFTER_MILLIS - 60_000L
        val staged =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "race.txt")).apply {
                writeText("race")
                setLastModified(oldTimestamp)
            }
        SharedUploadStaging.markInactive(context, staged)

        val cleanupEntered = CountDownLatch(1)
        val releaseCleanup = CountDownLatch(1)
        val activationDone = CountDownLatch(1)
        val cleanupResult = AtomicInteger(-1)
        val cleanupThread =
            Thread {
                cleanupResult.set(
                    SharedUploadStaging.cleanupStale(
                        context,
                        now,
                        SharedUploadStaging.STALE_AFTER_MILLIS,
                    ) {
                        cleanupEntered.countDown()
                        assertTrue(releaseCleanup.await(5, TimeUnit.SECONDS))
                    },
                )
            }
        cleanupThread.start()
        var activationThread: Thread? = null
        try {
            assertTrue(cleanupEntered.await(5, TimeUnit.SECONDS))
            activationThread =
                Thread {
                    SharedUploadStaging.markActive(context, staged)
                    activationDone.countDown()
                }
            activationThread.start()
            assertTrue(activationDone.await(5, TimeUnit.SECONDS))
            releaseCleanup.countDown()
            cleanupThread.join(5_000)
            activationThread.join(5_000)
        } finally {
            releaseCleanup.countDown()
            cleanupThread.join(5_000)
            activationThread?.join(5_000)
        }

        assertEquals(0, cleanupResult.get())
        assertTrue(staged.exists())
        assertTrue(SharedUploadStaging.isActive(context, staged))
        SharedUploadStaging.deleteOwned(context, staged)
    }

    @Test
    fun refusedSharedUploadLeavesStagedFileIntactForLiveOwner() =
        runBlocking {
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                )
            val ownerProcess = ControlledNativeProcess()
            val spawns = AtomicInteger()
            rcloneInstallation =
                installTestRclone(
                    application,
                    Rclone(
                        application,
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            TestProcess()
                        },
                    ),
                )
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                    writeText("alpha")
                }
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    staged.absolutePath,
                    "//drive/dest",
                    "image.jpg",
                    sharedStaging = true,
                )
            val ownerLease = requireNotNull(registry.acquire(ephemeralOwnershipKey(Type.UPLOAD, input)))
            assertTrue(ownerLease.attach(ownerProcess))
            try {
                val result =
                    worker(input)
                        .also { it.processOwnershipRegistry = registry }
                        .doWork()

                assertTrue(result is ListenableWorker.Result.Failure)
                assertEquals(0, spawns.get())
                assertTrue(staged.exists())
                assertEquals("alpha", staged.readText())
                assertTrue(SharedUploadStaging.isActive(context, staged))
            } finally {
                ownerProcess.markExited(0)
                ownerLease.recordCleanup(true)
                registry.clearForTests()
                SharedUploadStaging.deleteOwned(context, staged)
            }
        }

    @Test
    @Suppress("LongMethod")
    fun unresolvedSharedUploadRecoveryRefusalLeavesStagedFileIntactForLiveOwner() =
        runBlocking {
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                )
            val stubbornOwner = ControlledNativeProcess()
            val spawns = AtomicInteger()
            rcloneInstallation =
                installTestRclone(
                    application,
                    Rclone(
                        application,
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            TestProcess()
                        },
                    ),
                )
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                    writeText("beta")
                }
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    staged.absolutePath,
                    "//drive/dest",
                    "image.jpg",
                    sharedStaging = true,
                )
            val ownerLease = requireNotNull(registry.acquire(ephemeralOwnershipKey(Type.UPLOAD, input)))
            assertTrue(ownerLease.attach(stubbornOwner))
            ownerLease.recordCleanup(false)
            try {
                val result =
                    worker(input)
                        .also { it.processOwnershipRegistry = registry }
                        .doWork()

                assertTrue(result is ListenableWorker.Result.Failure)
                assertEquals(0, spawns.get())
                assertTrue(stubbornOwner.isProcessAlive())
                assertEquals(1, registry.unresolvedKeyCount())
                assertTrue(staged.exists())
                assertEquals("beta", staged.readText())
                assertTrue(SharedUploadStaging.isActive(context, staged))
            } finally {
                stubbornOwner.markExited(0)
                registry.clearForTests()
                SharedUploadStaging.deleteOwned(context, staged)
            }
        }

    @Test
    @Suppress("LongMethod")
    fun survivorProcessDefersSharedStagingCleanupUntilChildExits() =
        runBlocking {
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                )
            val stubborn = ControlledNativeProcess(blockErrorStream = true)
            rcloneInstallation =
                installTestRclone(
                    application,
                    Rclone(application, ProcessExecutor { _, _ -> stubborn }),
                )
            val staged =
                requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                    writeText("alpha")
                }
            val input =
                EphemeralTaskManager.uploadData(
                    RemoteItem("drive", "drive"),
                    staged.absolutePath,
                    "//drive/dest",
                    "image.jpg",
                    sharedStaging = true,
                )
            val worker =
                worker(input).also {
                    it.processOwnershipRegistry = registry
                }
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
                assertTrue(stubborn.errorReadStarted.await(5, TimeUnit.SECONDS))
                withTimeout(5_000) { job.cancelAndJoin() }

                assertTrue(thrown.get() is CancellationException)
                assertTrue(stubborn.isProcessAlive())
                assertTrue(staged.exists())
                assertTrue(SharedUploadStaging.isActive(context, staged))

                stubborn.markExited(0)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                val cleanupPending = {
                    staged.exists() ||
                        staged.parentFile!!.exists() ||
                        SharedUploadStaging.isActive(context, staged)
                }
                while (cleanupPending() && System.nanoTime() < deadline) {
                    delay(5)
                }
                assertFalse(staged.exists())
                assertFalse(staged.parentFile!!.exists())
                assertFalse(SharedUploadStaging.isActive(context, staged))
            } finally {
                job.cancel()
                stubborn.markExited(0)
                registry.clearForTests()
            }
        }

    private fun remoteBytes(remote: RemoteItem): ByteArray {
        val parcel = android.os.Parcel.obtain()
        return try {
            remote.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }
}
