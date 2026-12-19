@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h640dp")
class ExplorerScreenPresentationTest {
    private val remote = RemoteItem("drive", "drive")

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun file(name: String) =
        FileItem(remote, name, name, 10L, "2026-06-01T00:00:00Z", "text/plain", false, false)

    private fun launch(
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    val currentDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(currentDensity.density, fontScale = fontScale),
                    ) {
                        content()
                    }
                }
                activity.composeView.flushComposeTasks(24)
            }

    @Test
    fun contentHeaderShowsCountAndSortSummary() {
        val items = listOf(file("a.txt"), file("b.txt"))
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            currentPath = "//drive",
                            items = items,
                            sortOrder = SortOrder.ALPHA_ASCENDING,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val expectedSummary =
            activity.getString(
                R.string.explorer_sort_summary,
                activity.getString(R.string.sort_by_name),
                activity.getString(R.string.interpunct),
                activity.getString(R.string.sort_ascending),
            )
        val texts =
            activity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.textValues() }
        assertTrue(texts.any { it == "2 items" })
        assertTrue(texts.any { it == expectedSummary })
        assertNotNull(activity.composeView.findTagged(R.id.file_explorer_list, merged = false))
        val sortCluster = activity.composeView.findTagged(R.id.action_sort)
        assertNotNull("Sort summary should be an interactive action", sortCluster)
        assertEquals(Role.Button, sortCluster!!.config[SemanticsProperties.Role])
        assertTrue(sortCluster.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.SortDialogRequested), events)
    }

    @Test
    fun searchHeaderShowsResultCount() {
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            currentPath = "//drive",
                            searchMode = true,
                            searchString = "a",
                            items = listOf(file("a.txt")),
                        ),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val texts =
            activity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.textValues() }
        assertTrue(texts.any { it == "1 result" })
    }

    @Test
    fun selectionBarShowsSelectedCountAndClearDispatchesCancelSelection() {
        val items = listOf(file("a.txt"), file("b.txt"))
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            currentPath = "//drive",
                            items = items,
                            selectedItems = items.take(1),
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText("1 selected") })
        val clear =
            nodes.firstOrNull { it.hasText(activity.getString(R.string.explorer_clear_action)) }
        assertNotNull("Selection bar should offer a clear action", clear)
        assertTrue(clear!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.CancelSelection), events)
    }

    @Test
    @Config(qualifiers = "w280dp-h640dp")
    fun compactSelectionBarDispatchesActionsInTwoRows() {
        val items = listOf(file("a.txt"), file("b.txt"))
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            currentPath = "//drive",
                            items = items,
                            selectedItems = items.take(1),
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText("1 selected") })
        val download = activity.composeView.findTagged(R.id.file_download)
        val move = activity.composeView.findTagged(R.id.file_move)
        val rename = activity.composeView.findTagged(R.id.file_rename)
        val delete = activity.composeView.findTagged(R.id.file_delete)
        assertNotNull(download)
        assertNotNull(move)
        assertNotNull(rename)
        assertNotNull(delete)
        assertTrue(
            "Compact selection actions should wrap download and move into the first row",
            abs(download!!.boundsInRoot.top - move!!.boundsInRoot.top) < 0.5f,
        )
        assertTrue(
            "Compact selection actions should place rename below the first row",
            rename!!.boundsInRoot.top > download.boundsInRoot.top,
        )
        assertTrue(abs(rename.boundsInRoot.top - delete!!.boundsInRoot.top) < 0.5f)
        listOf(download, move, rename, delete).forEach { node ->
            assertTrue(node.click())
        }
        assertEquals(
            listOf(
                ExplorerEvent.DownloadSelected,
                ExplorerEvent.MoveSelected,
                ExplorerEvent.RenameSelected,
                ExplorerEvent.DeleteSelected,
            ),
            events,
        )
    }

    @Test
    @Config(qualifiers = "w280dp-h640dp")
    fun compactMoveBarShowsCountAndDispatchesActionsInTwoRows() {
        val items = listOf(file("a.txt"), file("b.txt"))
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            currentPath = "//drive",
                            items = items,
                            moveMode = true,
                            moveItems = items,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText("Move 2 items") })
        val newFolder = activity.composeView.findTagged(R.id.new_folder)
        val cancel = activity.composeView.findTagged(R.id.cancel_move)
        val confirm = activity.composeView.findTagged(R.id.select_move)
        assertNotNull(newFolder)
        assertNotNull(cancel)
        assertNotNull(confirm)
        assertTrue(
            "Compact move confirmation actions should sit below the destination summary row",
            cancel!!.boundsInRoot.top > newFolder!!.boundsInRoot.top,
        )
        assertTrue(abs(cancel.boundsInRoot.top - confirm!!.boundsInRoot.top) < 0.5f)
        assertTrue(newFolder.click())
        assertTrue(cancel.click())
        assertTrue(confirm.click())
        assertEquals(
            listOf(
                ExplorerEvent.NewFolderDialogRequested,
                ExplorerEvent.CancelMove,
                ExplorerEvent.ConfirmMove,
            ),
            events,
        )
    }

    @Test
    fun highFontScaleMoveBarShowsSingularCountAndIncreasesListPadding() {
        val items = listOf(file("a.txt"))
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(fontScale = 2f) {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            currentPath = "//drive",
                            items = items,
                            moveMode = true,
                            moveItems = items,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertTrue(activity.composeView.semanticsNodes(merged = true).any { it.hasText("Move 1 item") })
        val newFolder = activity.composeView.findTagged(R.id.new_folder)
        val cancel = activity.composeView.findTagged(R.id.cancel_move)
        assertNotNull(newFolder)
        assertNotNull(cancel)
        assertTrue(
            "Large font scales should use the compact move layout",
            cancel!!.boundsInRoot.top > newFolder!!.boundsInRoot.top,
        )
        assertTrue(
            explorerListBottomPadding(ExplorerChromeMode.MOVE, 2f) >
                explorerListBottomPadding(ExplorerChromeMode.MOVE, 1f),
        )
        assertTrue(
            explorerListBottomPadding(ExplorerChromeMode.SELECTION, 3f) >
                explorerListBottomPadding(ExplorerChromeMode.SELECTION, 1f),
        )
    }

    @Test
    fun loadingStateExposesProgressIndicatorAndDescription() {
        val activity =
            launch {
                ExplorerScreen(
                    state = ExplorerUiState(loading = true, initialized = false),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val loadingLabel = activity.getString(R.string.loading)
        assertNotNull(activity.composeView.findTagged(R.id.explorer_loading, merged = false))
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.flatMap { it.contentDescriptions() }.contains(loadingLabel))
        assertTrue(
            "Loading state should expose progress semantics",
            nodes.any { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
    }

    @Test
    fun emptyStateExposesHeadingAndHint() {
        val activity =
            launch {
                ExplorerScreen(
                    state = ExplorerUiState(initialized = true, items = emptyList()),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertNotNull(activity.composeView.findTagged(R.id.empty_folder_view, merged = false))
        val emptyTitle = activity.getString(R.string.empty_folder)
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Empty state title should expose heading semantics",
            unmerged.any {
                it.hasText(emptyTitle) && it.config.contains(SemanticsProperties.Heading)
            },
        )
        assertTrue(
            activity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(activity.getString(R.string.explorer_empty_folder_hint)) },
        )
    }

    @Test
    fun errorStateExposesHeadingAndRetries() {
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            directoryError = ExplorerDirectoryError.GENERIC,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val errorMessage = activity.getString(R.string.error_getting_dir_content)
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Error state title should expose heading semantics",
            unmerged.any {
                it.hasText(errorMessage) && it.config.contains(SemanticsProperties.Heading)
            },
        )
        val retryLabel = activity.getString(R.string.retry_failed_sync)
        val retryNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(retryLabel) }
        assertNotNull("Error state should offer retry", retryNode)
        assertTrue(retryNode!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.Refresh), events)
    }
}
