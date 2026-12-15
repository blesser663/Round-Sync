package ca.pkay.rcloneexplorer.Settings

import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.ui.intervalSelectionIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Agent3SettingsLogicTest {
    @Test
    fun parsesThumbnailSizesAndRejectsInvalidInput() {
        assertEquals(1024L, parseThumbnailSize("1024", 0))
        assertEquals(2 * 1024L, parseThumbnailSize("2", 1))
        assertEquals(1572864L, parseThumbnailSize("1.5", 2))
        assertNull(parseThumbnailSize("abc", 0))
        assertNull(parseThumbnailSize("-1", 0))
        assertNull(parseThumbnailSize("1", 9))
        assertEquals(1.5f, thumbnailSizeMb(1572864L))
    }

    @Test
    fun selectsOptionIndexWithFallback() {
        assertEquals(1, optionIndex(listOf("http", "https", "socks5"), "https"))
        assertEquals(0, optionIndex(listOf("http", "https", "socks5"), "1"))
        assertEquals(2, optionIndexOrNull(listOf("0", "1", "2"), "2"))
        assertNull(optionIndexOrNull(listOf("0", "1", "2"), "9"))
    }

    @Test
    fun mapsIntervalTimesToDropdownSelection() {
        assertEquals(0, intervalSelectionIndex(15))
        assertEquals(1, intervalSelectionIndex(30))
        assertEquals(2, intervalSelectionIndex(60))
        assertEquals(3, intervalSelectionIndex(120))
        assertEquals(2, intervalSelectionIndex(90))
        assertEquals(listOf(15, 30, 60, 120), TriggerEditorViewModel.INTERVAL_OPTIONS)
    }
}
