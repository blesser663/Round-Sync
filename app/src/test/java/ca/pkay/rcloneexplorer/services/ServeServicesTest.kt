package ca.pkay.rcloneexplorer.services

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ServeServicesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun awaitTrue(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            check(System.nanoTime() < deadline) { "Timed out waiting for service state" }
            Thread.sleep(5)
        }
    }

    private fun setRclone(
        service: Any,
        executor: ProcessExecutor,
    ) {
        val field = service.javaClass.getDeclaredField("rclone")
        field.isAccessible = true
        field.set(service, Rclone(context, executor))
    }

    @Test
    fun streamingServiceMissingRemoteStopsItself() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(Intent(service, StreamingService::class.java), 0, 7)

            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).isForegroundStopped)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun streamingServiceNotificationContentIntentOpensMainActivity() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(Intent(service, StreamingService::class.java), 0, 9)

            val notification = shadowOf(service).lastForegroundNotification
            assertNotNull(notification)
            val savedIntent = shadowOf(notification.contentIntent).savedIntent
            assertTrue(shadowOf(notification.contentIntent).isActivity)
            assertEquals(MainActivity::class.java.name, savedIntent.component?.className)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun streamingServiceNotificationTextOverridesIntentWithLocalWebPage() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        try {
            val intent =
                Intent(service, StreamingService::class.java).apply {
                    putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                    putExtra(StreamingService.SERVE_PORT, 19090)
                }
            service.onStartCommand(intent, 0, 10)

            val notification = shadowOf(service).lastForegroundNotification
            assertNotNull(notification)
            val contentIntent = notification.contentIntent
            val savedIntent = shadowOf(contentIntent).savedIntent
            assertTrue(shadowOf(contentIntent).isActivity)
            assertEquals(Intent.ACTION_VIEW, savedIntent.action)
            assertEquals(Uri.parse("http://127.0.0.1:19090"), savedIntent.data)
            assertEquals(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
                savedIntent.flags and
                    (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun thumbnailServiceMissingRemoteStopsItself() {
        val controller = Robolectric.buildService(ThumbnailsLoadingService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(Intent(service, ThumbnailsLoadingService::class.java), 0, 8)

            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).isForegroundStopped)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun overlappingStreamingStartsReplaceProcessAndStopOnlyWhenLatestFinishes() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        val first = BlockingProcess()
        val second = BlockingProcess()
        val processes = ArrayDeque(listOf(first, second))
        val executor = ProcessExecutor { _, _ -> processes.removeFirst() }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(streamingIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(streamingIntent(service, remote), 0, 2)
            assertTrue(first.destroyed.await(5, TimeUnit.SECONDS))
            assertTrue(second.started.await(5, TimeUnit.SECONDS))
            assertFalse(shadowOf(service).isStoppedBySelf)

            second.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).isForegroundStopped)
            assertTrue(shadowOf(service).stopSelfId == 2)
        } finally {
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun latestStartWinsWhenEarlierSpawnFinishesAfterReplacement() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        val first = BlockingProcess()
        val second = BlockingProcess()
        val firstSpawnEntered = CountDownLatch(1)
        val releaseFirstSpawn = CountDownLatch(1)
        val calls = AtomicInteger()
        val executor =
            ProcessExecutor { _, _ ->
                when (calls.getAndIncrement()) {
                    0 -> {
                        firstSpawnEntered.countDown()
                        check(releaseFirstSpawn.await(5, TimeUnit.SECONDS))
                        first
                    }

                    else -> {
                        check(first.destroyed.count == 0L) {
                            "Replacement spawned before the stale serve process was destroyed"
                        }
                        second
                    }
                }
            }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(streamingIntent(service, remote), 0, 1)
            assertTrue(firstSpawnEntered.await(5, TimeUnit.SECONDS))

            service.onStartCommand(streamingIntent(service, remote), 0, 2)
            assertFalse(
                "Replacement spawned while the earlier spawn was still in flight",
                second.started.await(100, TimeUnit.MILLISECONDS),
            )
            assertEquals(1, calls.get())

            releaseFirstSpawn.countDown()
            assertTrue(first.destroyed.await(5, TimeUnit.SECONDS))
            assertTrue(second.started.await(5, TimeUnit.SECONDS))
            assertFalse(shadowOf(service).isStoppedBySelf)

            second.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).stopSelfId == 2)
        } finally {
            releaseFirstSpawn.countDown()
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun streamingStartRetriesWhenRetiredProcessOutlivesRetirementTimeout() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        service.processOwner = ServeProcessOwner(retiredWaitMillis = 30)
        val first = DelayedExitProcess()
        val second = BlockingProcess()
        val calls = AtomicInteger()
        val executor = ProcessExecutor { _, _ -> if (calls.getAndIncrement() == 0) first else second }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(streamingIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(streamingIntent(service, remote), 0, 2)
            assertTrue(first.destroyed.await(5, TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(shadowOf(service).isStoppedBySelf)
            assertFalse(second.started.await(150, TimeUnit.MILLISECONDS))
            assertFalse(shadowOf(service).isStoppedBySelf)

            first.allowExit.countDown()
            assertTrue(second.started.await(5, TimeUnit.SECONDS))
            assertFalse(shadowOf(service).isStoppedBySelf)

            second.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).stopSelfId == 2)
        } finally {
            first.allowExit.countDown()
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun streamingStartStopsCleanlyWhenRetiredProcessNeverExits() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        service.processOwner = ServeProcessOwner(retiredWaitMillis = 30, forceRetiredWaitMillis = 50)
        val first = NeverExitProcess()
        val second = BlockingProcess()
        val calls = AtomicInteger()
        val executor = ProcessExecutor { _, _ -> if (calls.getAndIncrement() == 0) first else second }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(streamingIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(streamingIntent(service, remote), 0, 2)
            awaitTrue { shadowOf(service).isStoppedBySelf }

            assertTrue(shadowOf(service).isForegroundStopped)
            assertEquals(2, shadowOf(service).stopSelfId)
            assertEquals(1, calls.get())
            assertFalse(second.started.await(100, TimeUnit.MILLISECONDS))
            assertTrue(first.destroys.get() >= 1)
            assertTrue(first.forceDestroys.get() >= 1)

            val nextSession = service.processOwner.beginSession()
            val pool = Executors.newSingleThreadExecutor()
            try {
                val future =
                    pool.submit<Boolean> {
                        service.processOwner.acquireSpawn(nextSession).also { acquired ->
                            if (acquired) service.processOwner.releaseSpawn(nextSession)
                        }
                    }
                assertTrue(future.get(5, TimeUnit.SECONDS))
            } finally {
                pool.shutdownNow()
            }
        } finally {
            first.release()
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun streamingTerminalRetirementStopsWithLatestStartIdAfterInvalidStart() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        service.processOwner = ServeProcessOwner(retiredWaitMillis = 20, forceRetiredWaitMillis = 30)
        val first = NeverExitProcess()
        val second = BlockingProcess()
        val calls = AtomicInteger()
        val executor = ProcessExecutor { _, _ -> if (calls.getAndIncrement() == 0) first else second }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(streamingIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))
            service.onStartCommand(streamingIntent(service, remote), 0, 2)
            assertTrue(first.forceDestroyed.await(5, TimeUnit.SECONDS))

            service.onStartCommand(null, 0, 3)

            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).isForegroundStopped)
            assertEquals(3, shadowOf(service).stopSelfId)
            assertEquals(1, calls.get())
            assertFalse(second.started.await(100, TimeUnit.MILLISECONDS))
        } finally {
            first.release()
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun replacementWaitsForPreviousProcessExitBeforeSpawning() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        val first = DelayedExitProcess()
        val second = BlockingProcess()
        val calls = AtomicInteger()
        val executor = ProcessExecutor { _, _ -> if (calls.getAndIncrement() == 0) first else second }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(streamingIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(streamingIntent(service, remote), 0, 2)
            assertTrue(first.destroyed.await(5, TimeUnit.SECONDS))
            assertFalse(
                "Replacement spawned before the previous serve process exited",
                second.started.await(100, TimeUnit.MILLISECONDS),
            )

            first.allowExit.countDown()
            assertTrue(second.started.await(5, TimeUnit.SECONDS))
            assertFalse(shadowOf(service).isStoppedBySelf)

            second.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).stopSelfId == 2)
        } finally {
            first.allowExit.countDown()
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun invalidStreamingStartDoesNotReplaceActiveServeProcess() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        val process = BlockingProcess()
        setRclone(service, ProcessExecutor { _, _ -> process })
        try {
            service.onStartCommand(streamingIntent(service, RemoteItem("drive", "drive")), 0, 1)
            assertTrue(process.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(Intent(service, StreamingService::class.java), 0, 2)

            assertFalse(process.destroyed.await(100, TimeUnit.MILLISECONDS))
            assertFalse(shadowOf(service).isStoppedBySelf)
            process.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
        } finally {
            process.destroy()
            controller.destroy()
        }
    }

    @Test
    fun nullStreamingStartDoesNotStopActiveServeProcess() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        val process = BlockingProcess()
        setRclone(service, ProcessExecutor { _, _ -> process })
        try {
            service.onStartCommand(streamingIntent(service, RemoteItem("drive", "drive")), 0, 1)
            assertTrue(process.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(null, 0, 2)
            shadowOf(Looper.getMainLooper()).idle()

            assertFalse(shadowOf(service).isStoppedBySelf)
            assertFalse(process.destroyed.await(100, TimeUnit.MILLISECONDS))

            process.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).stopSelfId == 2)
        } finally {
            process.destroy()
            controller.destroy()
        }
    }

    @Test
    fun nullThumbnailStartDoesNotStopActiveServeProcess() {
        val controller = Robolectric.buildService(ThumbnailsLoadingService::class.java).create()
        val service = controller.get()
        val process = BlockingProcess()
        setRclone(service, ProcessExecutor { _, _ -> process })
        try {
            service.onStartCommand(thumbnailIntent(service, RemoteItem("drive", "drive")), 0, 1)
            assertTrue(process.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(null, 0, 2)
            shadowOf(Looper.getMainLooper()).idle()

            assertFalse(shadowOf(service).isStoppedBySelf)
            assertFalse(process.destroyed.await(100, TimeUnit.MILLISECONDS))

            process.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).stopSelfId == 2)
        } finally {
            process.destroy()
            controller.destroy()
        }
    }

    @Test
    fun onDestroyDestroysActiveServeProcess() {
        val controller = Robolectric.buildService(StreamingService::class.java).create()
        val service = controller.get()
        val process = BlockingProcess()
        setRclone(service, ProcessExecutor { _, _ -> process })
        try {
            service.onStartCommand(streamingIntent(service, RemoteItem("drive", "drive")), 0, 1)
            assertTrue(process.started.await(5, TimeUnit.SECONDS))

            controller.destroy()

            assertTrue(process.destroyed.await(5, TimeUnit.SECONDS))
        } finally {
            process.destroy()
            controller.destroy()
        }
    }

    @Test
    fun overlappingThumbnailStartsReplaceProcessAndStopOnlyWhenLatestFinishes() {
        val controller = Robolectric.buildService(ThumbnailsLoadingService::class.java).create()
        val service = controller.get()
        val first = BlockingProcess()
        val second = BlockingProcess()
        val processes = ArrayDeque(listOf(first, second))
        setRclone(service, ProcessExecutor { _, _ -> processes.removeFirst() })
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(thumbnailIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(thumbnailIntent(service, remote), 0, 2)
            assertTrue(first.destroyed.await(5, TimeUnit.SECONDS))
            assertTrue(second.started.await(5, TimeUnit.SECONDS))
            assertFalse(shadowOf(service).isStoppedBySelf)

            second.destroy()
            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).isForegroundStopped)
            assertTrue(shadowOf(service).stopSelfId == 2)
        } finally {
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun thumbnailStartStopsCleanlyWhenRetiredProcessNeverExits() {
        val controller = Robolectric.buildService(ThumbnailsLoadingService::class.java).create()
        val service = controller.get()
        service.processOwner = ServeProcessOwner(retiredWaitMillis = 30, forceRetiredWaitMillis = 50)
        val first = NeverExitProcess()
        val second = BlockingProcess()
        val calls = AtomicInteger()
        val executor = ProcessExecutor { _, _ -> if (calls.getAndIncrement() == 0) first else second }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(thumbnailIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))

            service.onStartCommand(thumbnailIntent(service, remote), 0, 2)
            awaitTrue { shadowOf(service).isStoppedBySelf }

            assertTrue(shadowOf(service).isForegroundStopped)
            assertEquals(2, shadowOf(service).stopSelfId)
            assertEquals(1, calls.get())
            assertFalse(second.started.await(100, TimeUnit.MILLISECONDS))
            assertTrue(first.destroys.get() >= 1)
            assertTrue(first.forceDestroys.get() >= 1)
        } finally {
            first.release()
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    @Test
    fun thumbnailTerminalRetirementStopsWithLatestStartIdAfterInvalidStart() {
        val controller = Robolectric.buildService(ThumbnailsLoadingService::class.java).create()
        val service = controller.get()
        service.processOwner = ServeProcessOwner(retiredWaitMillis = 20, forceRetiredWaitMillis = 30)
        val first = NeverExitProcess()
        val second = BlockingProcess()
        val calls = AtomicInteger()
        val executor = ProcessExecutor { _, _ -> if (calls.getAndIncrement() == 0) first else second }
        setRclone(service, executor)
        val remote = RemoteItem("drive", "drive")
        try {
            service.onStartCommand(thumbnailIntent(service, remote), 0, 1)
            assertTrue(first.started.await(5, TimeUnit.SECONDS))
            service.onStartCommand(thumbnailIntent(service, remote), 0, 2)
            assertTrue(first.forceDestroyed.await(5, TimeUnit.SECONDS))

            service.onStartCommand(Intent(service, ThumbnailsLoadingService::class.java), 0, 3)

            awaitTrue { shadowOf(service).isStoppedBySelf }
            assertTrue(shadowOf(service).isForegroundStopped)
            assertEquals(3, shadowOf(service).stopSelfId)
            assertEquals(1, calls.get())
            assertFalse(second.started.await(100, TimeUnit.MILLISECONDS))
        } finally {
            first.release()
            first.destroy()
            second.destroy()
            controller.destroy()
        }
    }

    private fun thumbnailIntent(
        service: ThumbnailsLoadingService,
        remote: RemoteItem,
    ): Intent =
        Intent(service, ThumbnailsLoadingService::class.java).apply {
            putExtra(ThumbnailsLoadingService.REMOTE_ARG, remote)
            putExtra(ThumbnailsLoadingService.HIDDEN_PATH, "auth")
            putExtra(ThumbnailsLoadingService.SERVER_PORT, 18081)
        }

    private fun streamingIntent(
        service: StreamingService,
        remote: RemoteItem,
    ): Intent =
        Intent(service, StreamingService::class.java).apply {
            putExtra(StreamingService.SERVE_PATH_ARG, "//drive")
            putExtra(StreamingService.REMOTE_ARG, remote)
            putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_HTTP)
            putExtra(StreamingService.SERVE_PORT, 18080)
        }

    private class BlockingProcess : Process() {
        val started = CountDownLatch(1)
        val destroyed = CountDownLatch(1)
        private val stop = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))

        @Volatile private var exited = false

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            started.countDown()
            stop.await()
            exited = true
            return 0
        }

        override fun exitValue(): Int {
            if (exited) return 0
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroyed.countDown()
            exited = true
            stop.countDown()
        }
    }

    private class DelayedExitProcess : Process() {
        val started = CountDownLatch(1)
        val destroyed = CountDownLatch(1)
        val allowExit = CountDownLatch(1)
        private val stop = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))

        @Volatile private var exited = false

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            started.countDown()
            stop.await()
            allowExit.await()
            exited = true
            return 0
        }

        override fun exitValue(): Int {
            if (exited) return 0
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroyed.countDown()
            stop.countDown()
        }
    }

    private class NeverExitProcess : Process() {
        val started = CountDownLatch(1)
        val forceDestroyed = CountDownLatch(1)
        private val stop = CountDownLatch(1)
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        private val input = ByteArrayInputStream(ByteArray(0))

        fun release() {
            stop.countDown()
        }

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            started.countDown()
            try {
                stop.await()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            }
            return 0
        }

        override fun exitValue(): Int = throw IllegalThreadStateException()

        override fun destroy() {
            destroys.incrementAndGet()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            forceDestroyed.countDown()
            return this
        }
    }
}
