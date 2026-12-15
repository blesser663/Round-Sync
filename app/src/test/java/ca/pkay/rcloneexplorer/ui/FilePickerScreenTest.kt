package ca.pkay.rcloneexplorer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FilePickerScreenTest {
    @Test
    fun sizeFormattingMatchesLegacyUnits() {
        assertEquals("0 B", formatFilePickerSize(0))
        assertEquals("999 B", formatFilePickerSize(999))
        assertEquals("1.0 kB", formatFilePickerSize(1_000))
        assertEquals("1.5 kB", formatFilePickerSize(1_500))
        assertEquals("1.0 MB", formatFilePickerSize(1_000_000))
    }
}
