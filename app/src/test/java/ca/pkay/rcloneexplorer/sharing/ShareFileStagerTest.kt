package ca.pkay.rcloneexplorer.sharing

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
class ShareFileStagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var storage: RecordingShareStorage
    private lateinit var source: FakeShareContentSource
    private lateinit var registry: StagedFileRegistry
    private lateinit var stager: ShareFileStager

    @Before
    fun setUp() {
        storage = RecordingShareStorage(tempFolder.newFolder("staging"))
        source = FakeShareContentSource()
        registry = StagedFileRegistry(storage)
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
    fun copiesSanitizedFilesAndKeepsContent() =
        runBlocking {
            val firstUri = uri("one")
            val secondUri = uri("two")
            provideStream(firstUri, "folder/one.txt", "one")
            provideStream(secondUri, "two.txt", "two")

            val result = stager.copyToCache(listOf(firstUri, secondUri))

            assertTrue(result.success)
            assertEquals(listOf("one.txt", "two.txt"), result.files.map { it.name })
            assertEquals("one", File(result.files[0].path).readText())
            assertEquals("two", File(result.files[1].path).readText())
            assertEquals(result.files.map { it.path }.toSet(), storage.active)
            assertEquals(2, storage.createCount)
        }

    @Test
    fun duplicateSanitizedNamesFailBeforeCreatingFilesOrOpeningStreams() =
        runBlocking {
            val firstUri = uri("one")
            val secondUri = uri("two")
            source.names[firstUri.toString()] = "a/image.jpg"
            source.names[secondUri.toString()] = "b/image.jpg"

            val result = stager.copyToCache(listOf(firstUri, secondUri))

            assertFalse(result.success)
            assertTrue(result.files.isEmpty())
            assertEquals(0, storage.createCount)
            assertTrue(source.openedUris.isEmpty())
            assertTrue(storage.active.isEmpty())
        }

    @Test
    fun missingDisplayNameFailsBeforeCreatingAnyStagingFile() =
        runBlocking {
            val firstUri = uri("one")
            val secondUri = uri("two")
            provideStream(firstUri, "one.txt", "one")
            source.names[secondUri.toString()] = null

            val result = stager.copyToCache(listOf(firstUri, secondUri))

            assertFalse(result.success)
            assertEquals(0, storage.createCount)
            assertTrue(storage.active.isEmpty())
        }

    @Test
    fun failedCopyCleansAllStagedFilesAndMarksThemInactive() =
        runBlocking {
            val goodUri = uri("good")
            val badUri = uri("bad")
            provideStream(goodUri, "good.txt", "good")
            source.names[badUri.toString()] = "bad.txt"
            source.streams[badUri.toString()] = { null }

            val result = stager.copyToCache(listOf(goodUri, badUri))

            assertFalse(result.success)
            assertTrue(result.files.isEmpty())
            assertEquals(2, storage.createCount)
            assertEquals(2, storage.deletedOwned.size)
            assertTrue(storage.active.isEmpty())
            assertFalse(File(storage.deletedOwned.first()).exists())
        }

    @Test
    fun cancellationDuringCopyCleansStagedFilesAndRethrows() {
        val firstUri = uri("first")
        val secondUri = uri("second")
        provideStream(firstUri, "first.txt", "first")
        source.names[secondUri.toString()] = "second.txt"
        source.streams[secondUri.toString()] = { throw CancellationException("cancelled") }

        val failure =
            assertThrows(CancellationException::class.java) {
                runBlocking { stager.copyToCache(listOf(firstUri, secondUri)) }
            }

        assertEquals("cancelled", failure.message)
        assertEquals(2, storage.deletedOwned.size)
        assertTrue(storage.active.isEmpty())
    }
}
