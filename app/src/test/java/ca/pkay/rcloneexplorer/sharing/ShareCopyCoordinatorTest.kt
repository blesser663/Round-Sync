package ca.pkay.rcloneexplorer.sharing

import android.net.Uri
import ca.pkay.rcloneexplorer.Items.RemoteItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class ShareCopyCoordinatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var storage: RecordingShareStorage
    private lateinit var source: FakeShareContentSource
    private lateinit var registry: StagedFileRegistry
    private lateinit var session: SharingSession
    private lateinit var stager: ShareFileStager

    @Before
    fun setUp() {
        storage = RecordingShareStorage(tempFolder.newFolder("staging"))
        source = FakeShareContentSource()
        registry = StagedFileRegistry(storage)
        session = SharingSession()
        stager = ShareFileStager(source, storage, registry)
    }

    private fun uri(name: String): Uri = Uri.parse("content://share/$name")

    private fun provideStream(
        uri: Uri,
        displayName: String,
        content: String,
    ) {
        source.names[uri.toString()] = displayName
        source.streams[uri.toString()] = { ByteArrayInputStream(content.toByteArray()) }
    }

    private fun gatedStream(
        entered: CountDownLatch,
        release: CountDownLatch,
        closed: CountDownLatch,
    ): InputStream =
        object : InputStream() {
            private var returned = false

            override fun read(): Int {
                if (!returned) {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    returned = true
                    return 'x'.code
                }
                return -1
            }

            override fun close() {
                closed.countDown()
            }
        }

    @Test
    fun successfulCopyPublishesStagedFilesToSession() =
        runTest {
            val uri = uri("photo")
            provideStream(uri, "folder/photo.jpg", "payload")
            var cancelCalls = 0
            var failureCalls = 0
            val coordinator =
                ShareCopyCoordinator(
                    scope = this,
                    session = session,
                    stagedFiles = registry,
                    stager = stager,
                    operations =
                        ShareCopyOperations(
                            cancelInFlightUpload = { cancelCalls++ },
                            onCopyFailed = { _, _ -> failureCalls++ },
                        ),
                    ioDispatcher = UnconfinedTestDispatcher(testScheduler),
                )

            coordinator.copyUris(listOf(uri))
            runCurrent()

            assertTrue(session.isDataReady)
            assertEquals(1, session.uploadList.size)
            val staged = File(session.uploadList.single())
            assertEquals("photo.jpg", staged.name)
            assertEquals("payload", staged.readText())
            assertEquals(0, cancelCalls)
            assertEquals(0, failureCalls)
        }

    @Test
    fun failedCopyCancelsUploadClearsPendingDestinationAndFinishesFailure() =
        runTest {
            val remote = RemoteItem("drive", "local")
            session.setPendingUpload(remote, "/folder", true)
            val uri = uri("fail")
            source.names[uri.toString()] = "fail.txt"
            source.streams[uri.toString()] = { null }
            var cancelCalls = 0
            var failureCalls = 0
            var receivedFailure: ShareFailure? = null
            var failedFileName: String? = null
            val coordinator =
                ShareCopyCoordinator(
                    scope = this,
                    session = session,
                    stagedFiles = registry,
                    stager = stager,
                    operations =
                        ShareCopyOperations(
                            cancelInFlightUpload = { cancelCalls++ },
                            onCopyFailed = { failure, name ->
                                failureCalls++
                                receivedFailure = failure
                                failedFileName = name
                            },
                        ),
                    ioDispatcher = UnconfinedTestDispatcher(testScheduler),
                )

            coordinator.copyUris(listOf(uri))
            runCurrent()

            assertEquals(1, cancelCalls)
            assertEquals(1, failureCalls)
            assertEquals(ShareFailure.CopyFailed, receivedFailure)
            assertEquals("fail.txt", failedFileName)
            assertTrue(session.isDataReady)
            assertTrue(session.uploadList.isEmpty())
            assertNull(session.pendingUploadRemote)
            assertNull(session.pendingUploadPath)
            assertFalse(session.pendingUploadRootMode)
            assertTrue(storage.active.isEmpty())
            assertEquals(1, storage.deletedOwned.size)
        }

    @Test
    fun cancellationDuringCopyCleansStagedFilesWithoutFailureCallback() =
        runTest {
            val first = uri("first")
            val second = uri("second")
            provideStream(first, "first.txt", "first")
            source.names[second.toString()] = "second.txt"
            source.streams[second.toString()] = { throw CancellationException("cancelled") }
            var failureCalls = 0
            val coordinator =
                ShareCopyCoordinator(
                    scope = this,
                    session = session,
                    stagedFiles = registry,
                    stager = stager,
                    operations =
                        ShareCopyOperations(
                            cancelInFlightUpload = {},
                            onCopyFailed = { _, _ -> failureCalls++ },
                        ),
                    ioDispatcher = UnconfinedTestDispatcher(testScheduler),
                )

            coordinator.copyUris(listOf(first, second))
            runCurrent()

            assertFalse(session.isDataReady)
            assertTrue(session.uploadList.isEmpty())
            assertEquals(0, failureCalls)
            assertEquals(2, storage.deletedOwned.size)
            assertTrue(storage.active.isEmpty())
        }

    @Test
    @Suppress("LongMethod")
    fun cancellingSupersededCopyCleansOnlyItsFilesAndKeepsNewerCopy() =
        runTest {
            val oldUri = uri("old")
            val newUri = uri("new")
            source.names[oldUri.toString()] = "old.txt"
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val closed = CountDownLatch(1)
            source.streams[oldUri.toString()] = { gatedStream(entered, release, closed) }
            provideStream(newUri, "new.txt", "newer")
            var failureCalls = 0
            val coordinator =
                ShareCopyCoordinator(
                    scope = this,
                    session = session,
                    stagedFiles = registry,
                    stager = stager,
                    operations =
                        ShareCopyOperations(
                            cancelInFlightUpload = {},
                            onCopyFailed = { _, _ -> failureCalls++ },
                        ),
                    ioDispatcher = Dispatchers.IO,
                )

            try {
                coordinator.copyUris(listOf(oldUri))
                runCurrent()
                assertTrue("Old copy should reach its blocking stream", entered.await(5, TimeUnit.SECONDS))
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (storage.active.isEmpty() && System.nanoTime() < deadline) {
                    runCurrent()
                    Thread.sleep(5)
                }
                val oldPath = storage.active.single()
                val oldFile = File(oldPath)
                assertTrue(oldFile.exists())

                coordinator.copyUris(listOf(newUri))
                runCurrent()
                val copyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (session.uploadList.size != 1 && System.nanoTime() < copyDeadline) {
                    runCurrent()
                    Thread.sleep(5)
                }
                assertTrue(session.isDataReady)
                val newPath = session.uploadList.single()
                val newFile = File(newPath)
                assertEquals("newer", newFile.readText())
                assertTrue(newPath != oldPath)

                release.countDown()
                assertTrue(closed.await(5, TimeUnit.SECONDS))
                val cleanupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (oldFile.exists() && System.nanoTime() < cleanupDeadline) {
                    runCurrent()
                    Thread.sleep(5)
                }
                runCurrent()

                assertFalse("Superseded copy file should be cleaned", oldFile.exists())
                assertTrue("Newer copy file must survive stale cleanup", newFile.exists())
                assertEquals("newer", newFile.readText())
                assertEquals(listOf(newPath), session.uploadList)
                assertTrue(session.isDataReady)
                assertEquals(0, failureCalls)
                assertTrue(storage.active.contains(newPath))
                assertFalse(storage.active.contains(oldPath))
            } finally {
                release.countDown()
            }
        }
}
