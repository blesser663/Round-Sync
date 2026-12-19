package ca.pkay.rcloneexplorer.workmanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EphemeralTransferPlannerTest {
    @Test
    fun uploadFileItemUsesConfiguredNameAndParentPath() {
        val item = uploadFileItem("/cache/staged/file.txt", "renamed.txt")

        assertEquals("renamed.txt", item.name)
        assertEquals("/cache/staged/", item.path)
        assertEquals("", item.remote?.name)
        assertFalse(item.isDir)
    }

    @Test
    fun uploadFileItemFallsBackToStagedFileName() {
        val item = uploadFileItem("/cache/staged/file.txt", null)
        assertEquals("file.txt", item.name)
        assertEquals("/cache/staged/", item.path)

        val emptyConfiguredName = uploadFileItem("/cache/staged/file.txt", "")
        assertEquals("file.txt", emptyConfiguredName.name)
        assertEquals("/cache/staged/", emptyConfiguredName.path)
    }

    @Test
    fun uploadFileItemHandlesPathsWithoutDirectoryComponent() {
        val item = uploadFileItem("file.txt", null)
        assertEquals("file.txt", item.name)
        assertEquals("", item.path)
    }
}
