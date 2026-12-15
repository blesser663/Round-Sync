package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFolderPickerViewModelTest {
    @Test
    fun thumbnailAndWrapSettingsUpdateReactiveState() {
        val viewModel = RemoteFolderPickerViewModel()
        val initial = viewModel.state.value
        assertFalse(initial.thumbnailsVisible)
        assertEquals(SettingsSnapshot().thumbnailSizeLimit, initial.thumbnailSizeLimit)
        assertTrue(initial.wrapFileNames)

        viewModel.setDisplaySettings(
            wrapFileNames = false,
            thumbnailsVisible = true,
            thumbnailSizeLimit = 5_000_000L,
        )

        val updated = viewModel.state.value
        assertTrue(updated.thumbnailsVisible)
        assertEquals(5_000_000L, updated.thumbnailSizeLimit)
        assertFalse(updated.wrapFileNames)
    }
}
