package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerError
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerListingError
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class FilePickerScreenTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(
        state: FilePickerState,
        events: MutableList<FilePickerEvent> = mutableListOf(),
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        FilePickerScreen(state = state, onEvent = { events += it })
                    }
                }
                flushComposeTasks(24)
            }

    private fun renderedDescriptions(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.contentDescriptions() }

    private fun renderedTexts(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

    private fun baseState() =
        FilePickerState(
            rootPath = "/storage",
            currentPath = "/storage",
        )

    private fun actionLabels(): List<Int> =
        listOf(
            R.string.menu_select_storage,
            R.string.sort,
            R.string.new_folder,
            R.string.select_all,
            R.string.select,
        )

    @Test
    fun sizeFormattingMatchesLegacyUnits() {
        assertEquals("0 B", formatFilePickerSize(0))
        assertEquals("999 B", formatFilePickerSize(999))
        assertEquals("1.0 kB", formatFilePickerSize(1_000))
        assertEquals("1.5 kB", formatFilePickerSize(1_500))
        assertEquals("1.0 MB", formatFilePickerSize(1_000_000))
    }

    @Test
    fun loadingStateShowsFeedbackInsteadOfEmptyFolderMessage() {
        val activity = launchScreen(baseState().copy(isLoading = true))
        val texts = renderedTexts(activity)

        assertTrue(
            "Loading label should be rendered, was $texts",
            texts.any { it == context.getString(R.string.loading) },
        )
        assertFalse(
            "Loading state must not look like an empty folder",
            texts.any { it == context.getString(R.string.empty_folder) },
        )
    }

    @Test
    fun errorStateShowsDirectoryErrorInsteadOfEmptyFolderMessage() {
        val activity =
            launchScreen(
                baseState().copy(error = FilePickerError("/storage/unavailable")),
            )
        val texts = renderedTexts(activity)

        assertTrue(
            "Directory error should be rendered, was $texts",
            texts.any { it == context.getString(R.string.error_getting_dir_content) },
        )
        assertFalse(
            "Error state must not look like an empty folder",
            texts.any { it == context.getString(R.string.empty_folder) },
        )
        assertTrue(
            "Directory error title should expose heading semantics",
            activity.composeView
                .semanticsNodes(merged = true)
                .any {
                    it.hasText(context.getString(R.string.error_getting_dir_content)) &&
                        it.config.contains(SemanticsProperties.Heading)
                },
        )
    }

    @Test
    fun emptyStateStillShowsEmptyFolderMessage() {
        val activity = launchScreen(baseState())
        val texts = renderedTexts(activity)

        assertTrue(
            "Empty folder message should be rendered, was $texts",
            texts.any { it == context.getString(R.string.empty_folder) },
        )
        assertTrue(
            "Empty folder message should expose heading semantics",
            activity.composeView
                .semanticsNodes(merged = true)
                .any {
                    it.hasText(context.getString(R.string.empty_folder)) &&
                        it.config.contains(SemanticsProperties.Heading)
                },
        )
    }

    @Test
    fun initialLoadingStateHidesAllTopBarActionsAndConfirmFab() {
        val events = mutableListOf<FilePickerEvent>()
        val activity =
            launchScreen(
                baseState().copy(
                    destinationPickerType = true,
                    isLoading = true,
                    selectedPaths = listOf("/storage/file.txt"),
                ),
                events,
            )
        val descriptions = renderedDescriptions(activity)

        for (labelRes in actionLabels()) {
            val label = context.getString(labelRes)
            assertFalse(
                "Loading state must hide action '$label', was $descriptions",
                descriptions.contains(label),
            )
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun listingErrorStateHidesActionsAndRetryEmitsRetryEvent() {
        val events = mutableListOf<FilePickerEvent>()
        val activity =
            launchScreen(
                baseState().copy(
                    destinationPickerType = true,
                    listingError = FilePickerListingError.STORAGE_UNAVAILABLE,
                    error = FilePickerError("/storage"),
                ),
                events,
            )
        val texts = renderedTexts(activity)
        val descriptions = renderedDescriptions(activity)
        val retryLabel = context.getString(R.string.retry_failed_sync)

        assertTrue(
            "Listing failure should be rendered, was $texts",
            texts.any { it == context.getString(R.string.local_storage_unavailable) },
        )
        for (labelRes in actionLabels()) {
            val label = context.getString(labelRes)
            assertFalse(
                "Error state must hide action '$label', was $descriptions",
                descriptions.contains(label),
            )
        }

        val retryNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(retryLabel) }
        assertTrue("Retry button should be visible and clickable", retryNode?.click() == true)
        assertEquals(listOf<FilePickerEvent>(FilePickerEvent.Retry), events)
    }

    @Test
    fun directoryErrorStateShowsRetryButton() {
        val activity =
            launchScreen(
                baseState().copy(error = FilePickerError("/storage/unavailable")),
            )
        val retryLabel = context.getString(R.string.retry_failed_sync)
        val retryNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(retryLabel) }

        assertTrue("Retry button should be visible", retryNode != null)
    }
}
