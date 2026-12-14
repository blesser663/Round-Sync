package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryObjectTest {
    @Test
    fun restoringDoesNotRefreshTheFiveMinuteLifetime() {
        var time = 0L
        val directory = DirectoryObject { time }
        directory.set("one", emptyList())
        time = 299_999L
        directory.set("two", emptyList())
        directory.restoreFromCache("one")
        assertTrue(directory.isContentValid())
        time++
        assertFalse(directory.isContentValid())
        assertTrue(directory.isContentValid("two"))
        directory.removePathFromCache("one")
        assertFalse(directory.isPathInCache("one"))
        assertTrue(directory.isContentValid("one"))
        directory.clear()
        assertFalse(directory.isPathInCache("two"))
        assertEquals("", directory.currentPath)
    }
}
