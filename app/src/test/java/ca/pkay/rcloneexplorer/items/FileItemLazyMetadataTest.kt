package ca.pkay.rcloneexplorer.items

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class FileItemLazyMetadataTest {
    @Test
    fun constructionDefersModTimeFormattingUntilPropertiesAreRead() {
        val item =
            FileItem(
                remote = RemoteItem("drive", "drive"),
                path = "folder/report.txt",
                name = "report.txt",
                size = 2048,
                modTime = "2026-06-01T00:00:00Z",
                mimeType = "text/plain",
                isDir = false,
                startAtRoot = false,
            )

        assertEquals("2.0 KB", item.humanReadableSize)
        assertEquals(OffsetDateTime.parse("2026-06-01T00:00:00Z").toInstant().toEpochMilli(), item.modTime)
        assertEquals("2026-06-01T00:00:00Z", item.rawModTime)
        assertEquals("drive:folder/report.txt", item.listKey)
        assertTrue(item.formattedModTime.isNotEmpty())
    }
}
