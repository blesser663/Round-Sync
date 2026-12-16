package ca.pkay.rcloneexplorer.services

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import org.junit.Assert.assertFalse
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class ServeServicesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun awaitTrue(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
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

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            started.countDown()
            stop.await()
            return 0
        }

        override fun exitValue(): Int = 0

        override fun destroy() {
            destroyed.countDown()
            stop.countDown()
        }
    }
}
