package ca.pkay.rcloneexplorer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerListingError
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FilePickerViewModelTest {
    private val application: Application get() = ApplicationProvider.getApplicationContext()

    private class FakeSortPreference : FilePickerSortPreference {
        var sortOrder: Int = SortOrder.ALPHA_ASCENDING

        override fun read(): Int = sortOrder

        override fun write(sortOrder: Int) {
            this.sortOrder = sortOrder
        }
    }

    private fun viewModel(lister: (String) -> List<FilePickerEntry>?): FilePickerViewModel =
        FilePickerViewModel(application, FakeSortPreference(), lister)

    @Test
    fun storageErrorDropsSavedSelectionAndBlocksCompletion() =
        runTest {
            val viewModel = viewModel { null }

            viewModel.initialize(
                destinationPickerType = false,
                savedPath = null,
                savedSelection = listOf("/saved/file.txt"),
            )

            val state = viewModel.state.value
            assertEquals(FilePickerListingError.STORAGE_UNAVAILABLE, state.listingError)
            assertTrue(state.selectedPaths.isEmpty())
            assertFalse(state.hasSelection)
            viewModel.toggleSelection("/saved/file.txt")
            viewModel.toggleSelectAll()
            val selectedPaths = viewModel.state.value.selectedPaths
            assertTrue(selectedPaths.isEmpty())
            viewModel.complete()
            assertNull(withTimeoutOrNull(100) { viewModel.effects.first() })
        }

    @Test
    fun destinationCompletionIsBlockedWhileStorageUnavailableAndWorksOtherwise() =
        runTest {
            val unavailable = viewModel { null }
            unavailable.initialize(
                destinationPickerType = true,
                savedPath = null,
                savedSelection = null,
            )
            assertEquals(
                FilePickerListingError.STORAGE_UNAVAILABLE,
                unavailable.state.value.listingError,
            )
            unavailable.complete()
            assertNull(withTimeoutOrNull(100) { unavailable.effects.first() })

            val available = viewModel { emptyList() }
            available.initialize(
                destinationPickerType = true,
                savedPath = null,
                savedSelection = null,
            )
            assertNull(available.state.value.listingError)
            available.complete()
            val effect = withTimeoutOrNull(1_000) { available.effects.first() }
            assertTrue(effect is FilePickerViewModel.Effect.ReturnDestination)
            assertEquals(
                available.state.value.currentPath,
                (effect as FilePickerViewModel.Effect.ReturnDestination).path,
            )
        }
}
