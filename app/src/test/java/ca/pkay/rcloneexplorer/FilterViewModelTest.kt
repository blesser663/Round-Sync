package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FilterViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun createEditRemoveAndSaveThroughEffects() = runTest {
        val repository = FakeDataRepository()
        val viewModel = FilterViewModel(repository, 0L)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.loading)

        viewModel.setTitle("Photos")
        viewModel.addEntry()
        viewModel.updateEntry(0, 1, "*.tmp")
        viewModel.addEntry()
        viewModel.updateEntry(1, 0, "*.jpg")
        viewModel.removeEntry(0)
        advanceUntilIdle()
        assertEquals(listOf("*.jpg"), viewModel.state.value.entries.map { it.filter })

        viewModel.save()
        advanceUntilIdle()
        val effect = viewModel.effects.first()
        assertTrue(effect is FilterViewModel.Effect.Saved)
        val saved = repository.filters.single()
        assertEquals("Photos", saved.title)
        assertEquals("*.jpg", saved.getFilters().single().filter)
        assertEquals(0, saved.getFilters().single().filterType)
    }

    @Test
    fun blankTitleEmitsValidationErrorAndDoesNotSave() = runTest {
        val repository = FakeDataRepository()
        val viewModel = FilterViewModel(repository, 0L)
        advanceUntilIdle()
        viewModel.setTitle("  ")
        viewModel.save()
        advanceUntilIdle()
        assertEquals(FilterViewModel.Effect.ValidationError, viewModel.effects.first())
        assertTrue(repository.filters.isEmpty())
    }

    @Test
    fun missingFilterEmitsNotFound() = runTest {
        val viewModel = FilterViewModel(FakeDataRepository(), 42L)
        advanceUntilIdle()
        assertEquals(FilterViewModel.Effect.NotFound, viewModel.effects.first())
    }

    @Test
    fun existingFilterLoadsAndUpdates() = runTest {
        val existing = Filter(3).apply {
            title = "Old"
            setFilters(listOf(ca.pkay.rcloneexplorer.Items.FilterEntry(1, "*.bak")))
        }
        val repository = FakeDataRepository(filters = mutableListOf(existing))
        val viewModel = FilterViewModel(repository, 3L)
        advanceUntilIdle()
        assertEquals("Old", viewModel.state.value.title)
        assertEquals("*.bak", viewModel.state.value.entries.single().filter)

        viewModel.setTitle("New")
        viewModel.save()
        advanceUntilIdle()
        assertEquals(FilterViewModel.Effect.Saved(3L), viewModel.effects.first())
        assertEquals("New", repository.filters.single().title)
    }
}
