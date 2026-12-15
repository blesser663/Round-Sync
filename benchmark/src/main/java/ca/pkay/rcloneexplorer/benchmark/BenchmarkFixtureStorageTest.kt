package ca.pkay.rcloneexplorer.benchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BenchmarkFixtureStorageTest {
    @Test
    fun cleanupDeletesOnlyOwnedFixtureAndPreservesSiblings() =
        withTestParent { parent ->
            val directoryName = BenchmarkFixtureStorage.directoryName("cleanup-test")
            val fileNames = listOf("scroll-000.txt", "scroll-001.txt")
            val owned = BenchmarkFixtureStorage.createOwnedFixture(parent, directoryName, fileNames)
            val siblingFile = File(parent, "unrelated-sibling.txt").apply { writeText("keep") }
            val unrelatedDirectory =
                File(parent, "0-roundsync-scroll-fixture-existing-user-data").apply { mkdir() }
            val unrelatedFile = File(unrelatedDirectory, "user-note.txt").apply { writeText("mine") }

            val marker = File(owned, BenchmarkFixtureStorage.MARKER_FILE_NAME)
            assertTrue(marker.isFile)
            assertTrue(
                BenchmarkFixtureStorage.isOwnedMarker(directoryName, marker.readText()),
            )
            assertNotEquals(
                BenchmarkFixtureStorage.newDirectoryName(),
                BenchmarkFixtureStorage.newDirectoryName(),
            )

            assertTrue(BenchmarkFixtureStorage.removeOwnedFixture(parent, directoryName, fileNames))

            assertFalse(owned.exists())
            assertEquals("keep", siblingFile.readText())
            assertEquals("mine", unrelatedFile.readText())
            assertTrue(unrelatedDirectory.isDirectory)
        }

    @Test
    fun cleanupRefusesUnownedMismatchedAndUnexpectedDirectories() =
        withTestParent { parent ->
            val fileNames = listOf("scroll-000.txt")
            val unownedName = BenchmarkFixtureStorage.directoryName("no-marker")
            val unownedDirectory = File(parent, unownedName).apply { mkdir() }
            val userFile = File(unownedDirectory, "user-data.txt").apply { writeText("keep") }
            assertThrows(IllegalStateException::class.java) {
                BenchmarkFixtureStorage.removeOwnedFixture(parent, unownedName, fileNames)
            }
            assertEquals("keep", userFile.readText())

            val mismatchedName = BenchmarkFixtureStorage.directoryName("mismatched-marker")
            val mismatchedDirectory = File(parent, mismatchedName).apply { mkdir() }
            val mismatchedMarker =
                File(mismatchedDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).apply {
                    writeText("roundsync-benchmark-scroll-fixture:some-other-directory")
                }
            val mismatchedData =
                File(mismatchedDirectory, "user-data.txt").apply {
                    writeText("keep")
                }
            assertThrows(IllegalStateException::class.java) {
                BenchmarkFixtureStorage.removeOwnedFixture(parent, mismatchedName, fileNames)
            }
            assertTrue(mismatchedMarker.isFile)
            assertEquals("keep", mismatchedData.readText())

            val unexpectedName = BenchmarkFixtureStorage.directoryName("unexpected-entry")
            val ownedDirectory =
                BenchmarkFixtureStorage.createOwnedFixture(parent, unexpectedName, fileNames)
            val unexpectedFile =
                File(ownedDirectory, "keep-me.txt").apply {
                    writeText("unrelated")
                }
            assertThrows(IllegalStateException::class.java) {
                BenchmarkFixtureStorage.removeOwnedFixture(parent, unexpectedName, fileNames)
            }
            assertTrue(unexpectedFile.isFile)
            assertTrue(File(ownedDirectory, "scroll-000.txt").isFile)
            assertTrue(
                File(ownedDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).isFile,
            )

            assertTrue(unexpectedFile.delete())
            assertTrue(
                BenchmarkFixtureStorage.removeOwnedFixture(parent, unexpectedName, fileNames),
            )
            assertFalse(ownedDirectory.exists())
        }

    @Test
    fun createRefusesExistingDirectoryWithoutDeletingContent() =
        withTestParent { parent ->
            val directoryName = BenchmarkFixtureStorage.directoryName("existing")
            val existingDirectory = File(parent, directoryName).apply { mkdir() }
            val existingFile =
                File(existingDirectory, "user-data.txt").apply {
                    writeText("keep")
                }

            assertThrows(IllegalStateException::class.java) {
                BenchmarkFixtureStorage.createOwnedFixture(
                    parent,
                    directoryName,
                    listOf("scroll-000.txt"),
                )
            }

            assertEquals("keep", existingFile.readText())
            assertFalse(
                File(existingDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).exists(),
            )
        }

    private fun withTestParent(block: (File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().context
        val parent =
            File(context.cacheDir, "benchmark-fixture-storage-${System.nanoTime()}").apply {
                check(mkdirs()) { "Unable to create test fixture parent: $this" }
            }
        try {
            block(parent)
        } finally {
            parent.deleteRecursively()
        }
    }
}
