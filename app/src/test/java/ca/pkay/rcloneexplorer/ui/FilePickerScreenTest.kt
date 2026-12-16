package ca.pkay.rcloneexplorer.ui

import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerError
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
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
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(state: FilePickerState): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        FilePickerScreen(state = state, onEvent = {})
                    }
                }
                flushComposeTasks(24)
            }

    private fun renderedTexts(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

    private fun baseState() =
        FilePickerState(
            rootPath = "/storage",
            currentPath = "/storage",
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
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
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
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val texts = renderedTexts(activity)

        assertTrue(
            "Directory error should be rendered, was $texts",
            texts.any { it == context.getString(R.string.error_getting_dir_content) },
        )
        assertFalse(
            "Error state must not look like an empty folder",
            texts.any { it == context.getString(R.string.empty_folder) },
        )
    }

    @Test
    fun emptyStateStillShowsEmptyFolderMessage() {
        val activity = launchScreen(baseState())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val texts = renderedTexts(activity)

        assertTrue(
            "Empty folder message should be rendered, was $texts",
            texts.any { it == context.getString(R.string.empty_folder) },
        )
    }
}
