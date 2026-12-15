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

    @Test
    fun thumbnailDialogPrefillsDisplayUnitAndRoundTripsBytes() {
        val twentyMb = 20L * 1024L * 1024L
        val state = initialThumbnailSizeInput(twentyMb)
        assertEquals("20", state.value)
        assertEquals(THUMBNAIL_SIZE_DISPLAY_UNIT_INDEX, state.unitIndex)
        assertEquals(twentyMb, parseThumbnailSize(state.value, state.unitIndex))

        val oneMb = initialThumbnailSizeInput(1_048_576L)
        assertEquals("1", oneMb.value)
        assertEquals(THUMBNAIL_SIZE_DISPLAY_UNIT_INDEX, oneMb.unitIndex)
        assertEquals(1_048_576L, parseThumbnailSize(oneMb.value, oneMb.unitIndex))
    }

    @Test
    fun thumbnailDialogPreservesValueWhenSwitchingUnits() {
        val kilobytes = convertThumbnailSizeInput("1.5", 2, 1)
        assertEquals("1536", kilobytes)
        val bytes = kilobytes?.let { convertThumbnailSizeInput(it, 1, 0) }
        assertEquals("1572864", bytes)
        assertEquals("0.5", convertThumbnailSizeInput(",5", 2, 2))
        assertNull(convertThumbnailSizeInput("abc", 2, 1))
        assertNull(convertThumbnailSizeInput("1", 9, 1))
        assertNull(convertThumbnailSizeInput("-1", 2, 1))
    }

    @Test
    fun formatterUsesExactDecimalValuesForUnits() {
        assertEquals("0", formatThumbnailSize(0, 2))
        assertEquals("1024", formatThumbnailSize(1024, 0))
        assertEquals("1", formatThumbnailSize(1024, 1))
        assertEquals("1", formatThumbnailSize(1_048_576, 2))
        assertEquals("1.5", formatThumbnailSize(1_572_864, 2))
        assertEquals("", formatThumbnailSize(1, 9))
    }

    @Test
    fun syncedFieldKeepsLocalTypingWhileOwnWritesEcho() {
        var state = SyncedTextFieldState("old", "old")
        state = state.withLocalValue("n")
        state = state.withLocalValue("ne")
        state = state.withLocalValue("new")
        assertEquals("new", state.value)

        state = state.withSnapshotValue("n")
        assertEquals("new", state.value)
        state = state.withSnapshotValue("ne")
        assertEquals("new", state.value)
        state = state.withSnapshotValue("new")
        assertEquals("new", state.value)
        assertEquals(emptyList<String>(), state.pendingValues)
    }

    @Test
    fun syncedFieldAppliesExternalSnapshotChanges() {
        var state = SyncedTextFieldState("old", "old")
        state = state.withLocalValue("new")
        state = state.withSnapshotValue("reimported")
        assertEquals("reimported", state.value)
        assertEquals("reimported", state.lastSnapshotValue)
        assertEquals(emptyList<String>(), state.pendingValues)
    }

    @Test
    fun syncedFieldIgnoresUnchangedSnapshotAndAcceptsMatchingValue() {
        val state = SyncedTextFieldState("host", "host")
        assertEquals(state, state.withSnapshotValue("host"))

        val edited = state.withLocalValue("host2")
        assertEquals("host2", edited.withSnapshotValue("host").value)
        val synced = edited.withSnapshotValue("host2")
        assertEquals("host2", synced.value)
        assertEquals("host2", synced.lastSnapshotValue)
    }
}
