package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFilterChip
import ca.pkay.rcloneexplorer.designsystem.RoundSyncListRow
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSearchField
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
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
class Wave8DesignSystemSurfaceTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    @Test
    fun groupedRowSelectionSemanticsReflectSelectableStateOnlyWhenProvided() {
        var rowClicks = 0
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
        activity.composeView.setContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                Column {
                    RoundSyncListRow(
                        title = "Changelog",
                        subtitle = "Version history",
                        leadingIconRes = R.drawable.ic_changelog,
                        showChevron = true,
                        onClick = { rowClicks++ },
                    )
                    RoundSyncListRow(
                        title = "Selected row",
                        selected = true,
                        onClick = {},
                    )
                    RoundSyncListRow(
                        title = "Unselected row",
                        selected = false,
                        onClick = {},
                    )
                }
            }
        }
        flushComposeTasks(24)

        val nodes = activity.composeView.semanticsNodes(merged = true)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.containsAll(listOf("Changelog", "Version history")))
        val row = nodes.first { it.hasText("Changelog") }
        assertTrue(row.click())
        assertEquals(1, rowClicks)
        assertFalse(
            "Ordinary navigation rows should not announce selection state",
            row.config.contains(SemanticsProperties.Selected),
        )
        val selectedRow = nodes.first { it.hasText("Selected row") }
        assertEquals(true, selectedRow.config[SemanticsProperties.Selected])
        val unselectedRow = nodes.first { it.hasText("Unselected row") }
        assertEquals(false, unselectedRow.config[SemanticsProperties.Selected])
    }

    @Test
    fun filterChipAndSearchFieldExposeSemanticsAndActions() {
        var filterClicks = 0
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
        activity.composeView.setContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                Column {
                    RoundSyncFilterChip(
                        label = "Errors",
                        selected = true,
                        onClick = { filterClicks++ },
                    )
                    RoundSyncSearchField(
                        value = "",
                        onValueChange = {},
                        placeholder = "Search logs",
                    )
                    RoundSyncSearchField(
                        value = "sync",
                        onValueChange = {},
                    )
                }
            }
        }
        flushComposeTasks(24)

        val nodes = activity.composeView.semanticsNodes(merged = true)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.containsAll(listOf("Errors", "Search logs")))
        val chip = nodes.first { it.hasText("Errors") }
        assertEquals(true, chip.config[SemanticsProperties.Selected])
        assertTrue(chip.click())
        assertEquals(1, filterClicks)

        val clearLabel =
            activity.getString(
                ca.pkay.rcloneexplorer.designsystem.R.string.designsystem_search_clear,
            )
        assertTrue(nodes.flatMap { it.contentDescriptions() }.contains(clearLabel))
    }
}
