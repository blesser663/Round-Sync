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
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class BenchmarkFixtureStorageTest {
    private val shell = ShellCommandRunner(::runShell)

    @Test
    fun shellCreateCleanupPreservesSiblingsAndKeepsMarkerAfterFixtureRows() =
        withTestParent { parent ->
            val directoryName = BenchmarkFixtureStorage.directoryName("cleanup-test")
            val fileNames = allFixtureFileNames()
            val siblingFile = File(parent, "unrelated-sibling.txt").apply { writeText("keep") }
            val unrelatedDirectory =
                File(parent, "0-roundsync-scroll-fixture-existing-user-data").apply { mkdir() }
            val unrelatedFile = File(unrelatedDirectory, "user-note.txt").apply { writeText("mine") }

            val directory =
                BenchmarkFixtureShell.prepareOwnedFixture(
                    shell = shell,
                    parentDirectory = parent.path,
                    directoryName = directoryName,
                    fileNames = fileNames,
                )
            val directoryFile = File(directory)
            val marker = File(directoryFile, BenchmarkFixtureStorage.MARKER_FILE_NAME)
            assertTrue(directoryFile.isDirectory)
            assertTrue(marker.isFile)
            assertTrue(BenchmarkFixtureStorage.isOwnedMarker(directoryName, marker.readText()))
            assertEquals(
                BenchmarkFixtureStorage.markerContent(directoryName),
                marker.readText(Charsets.UTF_8).trim(),
            )
            assertNotEquals(
                BenchmarkFixtureStorage.newDirectoryName(),
                BenchmarkFixtureStorage.newDirectoryName(),
            )

            val entries = listFixtureEntries(parent, directoryName)
            val expectedEntries =
                (fileNames + BenchmarkFixtureStorage.MARKER_FILE_NAME).toSet()
            assertEquals(expectedEntries, entries)

            // Match the explorer's case-insensitive ascending filename order: the marker must
            // sort after scroll-047.txt so it can never become the first visible row.
            val explorerOrder = entries.sortedWith(explorerAlphaOrder())
            assertEquals(BenchmarkFixtures.scrollFixtureName(0), explorerOrder.first())
            assertEquals(fileNames, explorerOrder.take(fileNames.size))
            assertEquals(BenchmarkFixtureStorage.MARKER_FILE_NAME, explorerOrder.last())
            assertEquals(
                fileNames.size,
                explorerOrder.indexOf(BenchmarkFixtureStorage.MARKER_FILE_NAME),
            )

            assertEquals(
                FixtureCleanupResult.REMOVED,
                removeOwnedFixture(parent, directoryName, fileNames),
            )
            assertFalse(directoryFile.exists())
            assertEquals("keep", siblingFile.readText())
            assertEquals("mine", unrelatedFile.readText())
            assertTrue(unrelatedDirectory.isDirectory)
            assertEquals(
                FixtureCleanupResult.ABSENT,
                removeOwnedFixture(parent, directoryName, fileNames),
            )
        }

    @Test
    fun shellCleanupReportsAbsentUnownedMismatchUnexpectedAndIncomplete() =
        withTestParent { parent ->
            val fileName = BenchmarkFixtures.scrollFixtureName(0)
            val absentName = BenchmarkFixtureStorage.directoryName("absent")
            assertEquals(
                FixtureCleanupResult.ABSENT,
                removeOwnedFixture(parent, absentName, listOf(fileName)),
            )
            assertFalse(File(parent, absentName).exists())

            val unownedName = BenchmarkFixtureStorage.directoryName("no-marker")
            val unownedDirectory = File(parent, unownedName).apply { mkdir() }
            val userFile = File(unownedDirectory, "user-data.txt").apply { writeText("keep") }
            assertEquals(
                FixtureCleanupResult.UNOWNED,
                removeOwnedFixture(parent, unownedName, listOf(fileName)),
            )
            assertEquals("keep", userFile.readText())

            val mismatchedName = BenchmarkFixtureStorage.directoryName("mismatched-marker")
            val mismatchedDirectory = File(parent, mismatchedName).apply { mkdir() }
            val mismatchedMarker =
                File(mismatchedDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).apply {
                    writeText("roundsync-benchmark-scroll-fixture:some-other-directory")
                }
            val mismatchedData =
                File(mismatchedDirectory, fileName).apply { writeText("keep") }
            assertEquals(
                FixtureCleanupResult.MISMATCH,
                removeOwnedFixture(parent, mismatchedName, listOf(fileName)),
            )
            assertTrue(mismatchedMarker.isFile)
            assertEquals("keep", mismatchedData.readText())

            val unexpectedName = BenchmarkFixtureStorage.directoryName("unexpected-entry")
            val unexpectedDirectory =
                BenchmarkFixtureShell.prepareOwnedFixture(
                    shell = shell,
                    parentDirectory = parent.path,
                    directoryName = unexpectedName,
                    fileNames = listOf(fileName),
                )
            val unexpectedFile =
                File(unexpectedDirectory, "keep-me.txt").apply { writeText("unrelated") }
            assertEquals(
                FixtureCleanupResult.UNEXPECTED,
                removeOwnedFixture(parent, unexpectedName, listOf(fileName)),
            )
            assertTrue(unexpectedFile.isFile)
            assertTrue(File(unexpectedDirectory, fileName).isFile)
            assertTrue(
                File(unexpectedDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).isFile,
            )
            assertTrue(unexpectedFile.delete())
            assertEquals(
                FixtureCleanupResult.REMOVED,
                removeOwnedFixture(parent, unexpectedName, listOf(fileName)),
            )
            assertFalse(File(unexpectedDirectory).exists())

            val partialName = BenchmarkFixtureStorage.directoryName("partial-fixture")
            val partialDirectory =
                BenchmarkFixtureShell.prepareOwnedFixture(
                    shell = shell,
                    parentDirectory = parent.path,
                    directoryName = partialName,
                    fileNames = listOf(fileName),
                )
            val expectedFull = listOf(fileName, BenchmarkFixtures.scrollFixtureName(1))
            val siblingFile = File(parent, "partial-sibling.txt").apply { writeText("keep") }
            assertEquals(
                FixtureCleanupResult.INCOMPLETE,
                removeOwnedFixture(parent, partialName, expectedFull),
            )
            assertTrue(File(partialDirectory, fileName).isFile)
            assertTrue(
                File(partialDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).isFile,
            )
            assertEquals(
                FixtureCleanupResult.REMOVED,
                removeOwnedFixture(parent, partialName, expectedFull, allowPartial = true),
            )
            assertFalse(File(partialDirectory).exists())
            assertEquals("keep", siblingFile.readText())

            val partialUnexpectedName = BenchmarkFixtureStorage.directoryName("partial-extra")
            val partialUnexpectedDirectory =
                createOwnedPartialDirectory(
                    parent = parent,
                    directoryName = partialUnexpectedName,
                    fileNames = listOf(fileName),
                )
            val partialUnexpectedFile =
                File(partialUnexpectedDirectory, "keep-me.txt").apply { writeText("unrelated") }
            assertEquals(
                FixtureCleanupResult.UNEXPECTED,
                removeOwnedFixture(
                    parent,
                    partialUnexpectedName,
                    expectedFull,
                    allowPartial = true,
                ),
            )
            assertTrue(partialUnexpectedFile.isFile)
            assertTrue(File(partialUnexpectedDirectory, fileName).isFile)
            assertTrue(
                File(partialUnexpectedDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).isFile,
            )
        }

    @Test
    fun prepareFailureCleansOwnedPartialFixtureAndReportsCleanupResult() =
        withTestParent { parent ->
            val directoryName = BenchmarkFixtureStorage.directoryName("prepare-failure-partial")
            val fileNames = allFixtureFileNames()
            val partialDirectory =
                createOwnedPartialDirectory(
                    parent = parent,
                    directoryName = directoryName,
                    fileNames = listOf(BenchmarkFixtures.scrollFixtureName(0)),
                )
            val siblingFile = File(parent, "sibling.txt").apply { writeText("keep") }

            val error =
                assertThrows(IllegalStateException::class.java) {
                    BenchmarkFixtureShell.prepareOwnedFixture(
                        shell = shell,
                        parentDirectory = parent.path,
                        directoryName = directoryName,
                        fileNames = fileNames,
                    )
                }

            val message = error.message.orEmpty()
            assertTrue(message.contains("prepare-failure cleanup"))
            assertTrue(message.contains(FixtureCleanupResult.REMOVED.name))
            assertFalse(partialDirectory.exists())
            assertEquals("keep", siblingFile.readText())
        }

    @Test
    fun prepareRefusesExistingUnownedDirectoryWithoutDeletingContent() =
        withTestParent { parent ->
            val directoryName = BenchmarkFixtureStorage.directoryName("existing")
            val existingDirectory = File(parent, directoryName).apply { mkdir() }
            val existingFile =
                File(existingDirectory, "user-data.txt").apply { writeText("keep") }

            val error =
                assertThrows(IllegalStateException::class.java) {
                    BenchmarkFixtureShell.prepareOwnedFixture(
                        shell = shell,
                        parentDirectory = parent.path,
                        directoryName = directoryName,
                        fileNames = allFixtureFileNames(),
                    )
                }

            assertTrue(error.message.orEmpty().contains(FixtureCleanupResult.UNOWNED.name))
            assertEquals("keep", existingFile.readText())
            assertFalse(
                File(existingDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).exists(),
            )
        }

    @Test
    fun shellCleanupRejectsSymlinkedDirectoryMarkerAndKnownFile() =
        withTestParent { parent ->
            val fileName = BenchmarkFixtures.scrollFixtureName(0)

            val dirLinkName = BenchmarkFixtureStorage.directoryName("symlink-dir")
            val targetDirectory = File(parent, "symlink-target-dir").apply { mkdir() }
            File(targetDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME)
                .writeText(BenchmarkFixtureStorage.markerContent(dirLinkName))
            File(targetDirectory, fileName).writeText("fixture")
            createSymlink(File(parent, dirLinkName), targetDirectory)
            assertEquals(
                FixtureCleanupResult.SYMLINK,
                removeOwnedFixture(parent, dirLinkName, listOf(fileName)),
            )
            assertTrue(targetDirectory.isDirectory)
            assertTrue(File(targetDirectory, fileName).isFile)
            assertTrue(
                File(targetDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).isFile,
            )

            val markerLinkName = BenchmarkFixtureStorage.directoryName("symlink-marker")
            val markerDirectory = File(parent, markerLinkName).apply { mkdir() }
            File(markerDirectory, fileName).writeText("fixture")
            val markerSource =
                File(parent, "marker-source").apply {
                    writeText(BenchmarkFixtureStorage.markerContent(markerLinkName))
                }
            createSymlink(File(markerDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME), markerSource)
            assertEquals(
                FixtureCleanupResult.SYMLINK,
                removeOwnedFixture(parent, markerLinkName, listOf(fileName)),
            )
            assertTrue(markerSource.isFile)
            assertTrue(File(markerDirectory, fileName).isFile)
            assertTrue(File(markerDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).exists())

            val knownLinkName = BenchmarkFixtureStorage.directoryName("symlink-file")
            val knownDirectory = File(parent, knownLinkName).apply { mkdir() }
            File(knownDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME)
                .writeText(BenchmarkFixtureStorage.markerContent(knownLinkName))
            val userTarget = File(parent, "user-target.txt").apply { writeText("keep") }
            createSymlink(File(knownDirectory, fileName), userTarget)
            assertEquals(
                FixtureCleanupResult.SYMLINK,
                removeOwnedFixture(parent, knownLinkName, listOf(fileName)),
            )
            assertEquals("keep", userTarget.readText())
            assertTrue(
                File(knownDirectory, BenchmarkFixtureStorage.MARKER_FILE_NAME).isFile,
            )
            assertTrue(File(knownDirectory, fileName).exists())
        }

    @Test
    fun fixtureValidationRejectsUnsafeNamesAndControlCharacters() {
        val parent = "/sdcard/Download"
        val directoryName = BenchmarkFixtureStorage.directoryName("validation")
        val invalidNames =
            listOf(
                "",
                ".",
                "..",
                "nested/file.txt",
                BenchmarkFixtureStorage.MARKER_FILE_NAME,
                "line\nbreak.txt",
                "tab\tname.txt",
                "nul\u0000name.txt",
                "delete\u007fname.txt",
            )
        invalidNames.forEach { invalidName ->
            assertThrows(IllegalArgumentException::class.java) {
                BenchmarkFixtureShell.createCommand(parent, directoryName, listOf(invalidName))
            }
            assertThrows(IllegalArgumentException::class.java) {
                BenchmarkFixtureShell.cleanupCommand(
                    parentDirectory = parent,
                    directoryName = directoryName,
                    fileNames = listOf(invalidName),
                    allowPartial = false,
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkFixtureShell.createCommand(
                parent,
                directoryName,
                listOf("duplicate.txt", "duplicate.txt"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkFixtureShell.createCommand(parent, "not-prefixed", listOf("valid.txt"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkFixtureStorage.directoryName("../escape")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BenchmarkFixtureStorage.directoryName("bad token")
        }
    }

    private fun removeOwnedFixture(
        parent: File,
        directoryName: String,
        fileNames: List<String>,
        allowPartial: Boolean = false,
    ): FixtureCleanupResult =
        BenchmarkFixtureShell.removeOwnedFixture(
            shell = shell,
            parentDirectory = parent.path,
            directoryName = directoryName,
            fileNames = fileNames,
            allowPartial = allowPartial,
        )

    private fun listFixtureEntries(
        parent: File,
        directoryName: String,
    ): Set<String> =
        runShell(BenchmarkFixtureShell.listEntriesCommand(parent.path, directoryName))
            .lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()

    private fun createOwnedPartialDirectory(
        parent: File,
        directoryName: String,
        fileNames: List<String>,
    ): File {
        val directory = File(parent, directoryName).apply { mkdir() }
        File(directory, BenchmarkFixtureStorage.MARKER_FILE_NAME)
            .writeText(BenchmarkFixtureStorage.markerContent(directoryName))
        fileNames.forEach { name -> File(directory, name).writeText("fixture") }
        return directory
    }

    private fun createSymlink(
        link: File,
        target: File,
    ) {
        val process =
            ProcessBuilder("/system/bin/ln", "-s", target.path, link.path)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().use { reader -> reader.readText() }
        check(process.waitFor() == 0) { "Unable to create symlink ${link.path}: $output" }
    }

    private fun explorerAlphaOrder(): Comparator<String> =
        Comparator { left, right ->
            left.lowercase(Locale.getDefault()).compareTo(right.lowercase(Locale.getDefault()))
        }

    private fun allFixtureFileNames(): List<String> =
        (0 until BenchmarkFixtures.SCROLL_FIXTURE_COUNT).map(BenchmarkFixtures::scrollFixtureName)

    private fun runShell(command: String): String {
        val process =
            ProcessBuilder("/system/bin/sh", "-c", command)
                .redirectErrorStream(true)
                .start()
        return process.inputStream.bufferedReader().use { reader ->
            val output = reader.readText()
            process.waitFor()
            output
        }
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
