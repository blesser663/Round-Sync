package ca.pkay.rcloneexplorer.sharing

import android.net.Uri
import ca.pkay.rcloneexplorer.Items.RemoteItem
import kotlinx.coroutines.CancellationException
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
                            onCopyFailed = { failureCalls++ },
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
            val coordinator =
                ShareCopyCoordinator(
                    scope = this,
                    session = session,
                    stagedFiles = registry,
                    stager = stager,
                    operations =
                        ShareCopyOperations(
                            cancelInFlightUpload = { cancelCalls++ },
                            onCopyFailed = { failureCalls++ },
                        ),
                    ioDispatcher = UnconfinedTestDispatcher(testScheduler),
                )

            coordinator.copyUris(listOf(uri))
            runCurrent()

            assertEquals(1, cancelCalls)
            assertEquals(1, failureCalls)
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
                            onCopyFailed = { failureCalls++ },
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
}
