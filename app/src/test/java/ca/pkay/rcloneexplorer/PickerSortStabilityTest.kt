package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerLogic
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class PickerSortStabilityTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val root = "/storage/root"

    private fun picker(sortOrder: Int) =
        FilePickerViewModel(
            application = RuntimeEnvironment.getApplication(),
            sortPreference =
                object : FilePickerSortPreference {
                    override fun read() = sortOrder

                    override fun write(sortOrder: Int) = Unit
                },
            lister = { dir ->
                listOf(
                    FilePickerEntry("b", "$dir/b", 20, 200, false),
                    FilePickerEntry("a", "$dir/a", 10, 100, false),
                )
            },
            ioDispatcher = mainDispatcherRule.dispatcher,
            storageRootsProvider = { listOf(root) },
            fallbackRootProvider = { root },
        )

    @Test
    fun sizeSortDoesNotReverseWhenOpeningAFolder() = assertStableAcrossNavigation(SortOrder.SIZE_ASCENDING)

    @Test
    fun sizeDescendingSortDoesNotReverseWhenOpeningAFolder() = assertStableAcrossNavigation(SortOrder.SIZE_DESCENDING)

    @Test
    fun dateSortDoesNotReverseWhenOpeningAFolder() = assertStableAcrossNavigation(SortOrder.MOD_TIME_ASCENDING)

    @Test
    fun dateDescendingSortDoesNotReverseWhenOpeningAFolder() =
        assertStableAcrossNavigation(SortOrder.MOD_TIME_DESCENDING)

    @Test
    fun nameSortControl() = assertStableAcrossNavigation(SortOrder.ALPHA_ASCENDING)

    private fun assertStableAcrossNavigation(sortOrder: Int) =
        runTest {
            val vm = picker(sortOrder)
            vm.initialize(false, root, null)
            advanceUntilIdle()

            val expected = expectedNames(sortOrder)
            val first = vm.state.value
            assertEquals(sortOrder, first.sortOrder)
            assertEquals(expected, first.entries.map { it.name })
            assertEquals(FilePickerLogic.isAscending(sortOrder), FilePickerLogic.isAscending(first.sortOrder))

            vm.openDirectory("$root/photos")
            advanceUntilIdle()

            val second = vm.state.value
            assertEquals("$root/photos", second.currentPath)
            assertEquals(sortOrder, second.sortOrder)
            assertEquals(expected, second.entries.map { it.name })
            assertEquals(FilePickerLogic.sortFieldFor(sortOrder), FilePickerLogic.sortFieldFor(second.sortOrder))
            assertEquals(FilePickerLogic.isAscending(sortOrder), FilePickerLogic.isAscending(second.sortOrder))
        }

    @Test
    fun sortFieldAndDirectionTokensStayConsistentWithDialogChoices() {
        assertEquals(SortField.NAME, FilePickerLogic.sortFieldFor(SortOrder.ALPHA_ASCENDING))
        assertTrue(FilePickerLogic.isAscending(SortOrder.ALPHA_ASCENDING))
        assertEquals(SortField.NAME, FilePickerLogic.sortFieldFor(SortOrder.ALPHA_DESCENDING))
        assertFalse(FilePickerLogic.isAscending(SortOrder.ALPHA_DESCENDING))

        assertEquals(SortField.DATE, FilePickerLogic.sortFieldFor(SortOrder.MOD_TIME_ASCENDING))
        assertTrue(FilePickerLogic.isAscending(SortOrder.MOD_TIME_ASCENDING))
        assertEquals(SortField.DATE, FilePickerLogic.sortFieldFor(SortOrder.MOD_TIME_DESCENDING))
        assertFalse(FilePickerLogic.isAscending(SortOrder.MOD_TIME_DESCENDING))

        assertEquals(SortField.SIZE, FilePickerLogic.sortFieldFor(SortOrder.SIZE_ASCENDING))
        assertTrue(FilePickerLogic.isAscending(SortOrder.SIZE_ASCENDING))
        assertEquals(SortField.SIZE, FilePickerLogic.sortFieldFor(SortOrder.SIZE_DESCENDING))
        assertFalse(FilePickerLogic.isAscending(SortOrder.SIZE_DESCENDING))
    }

    private fun expectedNames(sortOrder: Int): List<String> =
        if (FilePickerLogic.isAscending(sortOrder)) listOf("a", "b") else listOf("b", "a")
}
