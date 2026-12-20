package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class FilePickerIntegrityRegressionTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val root = "/storage/root"

    private fun picker(
        lister: (String) -> List<FilePickerEntry>? = { dir ->
            listOf(
                FilePickerEntry("b", "$dir/b", 20, 200, false),
                FilePickerEntry("a", "$dir/a", 10, 100, false),
            )
        },
    ) = FilePickerViewModel(
        application = RuntimeEnvironment.getApplication(),
        sortPreference =
            object : FilePickerSortPreference {
                override fun read() = SortOrder.ALPHA_ASCENDING

                override fun write(sortOrder: Int) = Unit
            },
        lister = lister,
        ioDispatcher = mainDispatcherRule.dispatcher,
        storageRootsProvider = { listOf(root) },
        fallbackRootProvider = { root },
    )

    @Test
    fun restoredSelectionDropsFilesMissingFromCurrentListing() =
        runTest {
            val vm = picker()
            vm.initialize(
                destinationPickerType = false,
                savedPath = root,
                savedSelection = listOf("$root/a", "$root/gone"),
            )
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(listOf("$root/a"), state.selectedPaths)
            assertEquals(listOf("a"), state.selectedEntries.map { it.name })

            vm.complete()
            assertEquals(
                FilePickerViewModel.Effect.ReturnSelection(listOf("$root/a")),
                vm.effects.first(),
            )
        }

    @Test
    fun restoredSelectionDropsPathsFromAnotherVolume() =
        runTest {
            val vm = picker()
            vm.initialize(
                destinationPickerType = false,
                savedPath = root,
                savedSelection = listOf("/removed/volume/old", "$root/b"),
            )
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(root, state.currentPath)
            assertEquals(listOf("$root/b"), state.selectedPaths)

            vm.complete()
            assertEquals(
                FilePickerViewModel.Effect.ReturnSelection(listOf("$root/b")),
                vm.effects.first(),
            )
        }

    @Test
    fun fallbackRootClearsSelectionFromRemovedVolume() =
        runTest {
            val vm = picker()
            vm.initialize(
                destinationPickerType = false,
                savedPath = "/removed/volume",
                savedSelection = listOf("/removed/volume/old"),
            )
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(root, state.currentPath)
            assertTrue(state.selectedPaths.isEmpty())
            assertTrue(state.selectedEntries.isEmpty())

            vm.complete()
            assertEquals(FilePickerViewModel.Effect.NothingSelected, vm.effects.first())
        }

    @Test
    fun validRestoredSelectionIsPreservedAndReturned() =
        runTest {
            val vm = picker()
            vm.initialize(
                destinationPickerType = false,
                savedPath = root,
                savedSelection = listOf("$root/b"),
            )
            advanceUntilIdle()

            assertEquals(listOf("$root/b"), vm.state.value.selectedPaths)
            vm.complete()
            assertEquals(
                FilePickerViewModel.Effect.ReturnSelection(listOf("$root/b")),
                vm.effects.first(),
            )
        }

    @Test
    fun confirmationRechecksSelectionAgainstCurrentEntries() =
        runTest {
            val vm = picker()
            vm.initialize(false, root, null)
            advanceUntilIdle()

            @Suppress("UNCHECKED_CAST")
            val current =
                FilePickerViewModel::class.java
                    .getDeclaredField("current")
                    .apply { isAccessible = true }
                    .get(vm) as MutableStateFlow<FilePickerState>
            current.value =
                current.value.copy(
                    selectedPaths = listOf("$root/a", "$root/gone"),
                )

            vm.complete()
            assertEquals(
                FilePickerViewModel.Effect.ReturnSelection(listOf("$root/a")),
                vm.effects.first(),
            )
        }

    @Test
    fun confirmationWithOnlyMissingSelectionReturnsNothingSelected() =
        runTest {
            val vm = picker()
            vm.initialize(false, root, null)
            advanceUntilIdle()

            @Suppress("UNCHECKED_CAST")
            val current =
                FilePickerViewModel::class.java
                    .getDeclaredField("current")
                    .apply { isAccessible = true }
                    .get(vm) as MutableStateFlow<FilePickerState>
            current.value = current.value.copy(selectedPaths = listOf("$root/gone"))

            vm.complete()
            assertEquals(FilePickerViewModel.Effect.NothingSelected, vm.effects.first())
        }
}
