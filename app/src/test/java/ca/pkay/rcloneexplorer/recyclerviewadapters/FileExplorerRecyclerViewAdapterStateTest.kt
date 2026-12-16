@file:Suppress("LongMethod", "LongParameterList")

package ca.pkay.rcloneexplorer.recyclerviewadapters

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.text.TextUtils
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.fragments.FileExplorerHostActivity
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class FileExplorerRecyclerViewAdapterStateTest {
    private val remote = RemoteItem("drive", "drive")
    private lateinit var activity: FileExplorerHostActivity
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: FileExplorerRecyclerViewAdapter
    private lateinit var listener: RecordingListener

    private class RecordingListener : FileExplorerRecyclerViewAdapter.OnClickListener {
        var thumbnailRequests: Int = 0
        var lastClicked: FileItem? = null

        override fun getThumbnailServerParams(): Array<String> {
            thumbnailRequests++
            return arrayOf("auth/drive", "1234")
        }

        override fun onFileClicked(fileItem: FileItem) {
            lastClicked = fileItem
        }

        override fun onDirectoryClicked(
            fileItem: FileItem,
            position: Int,
        ) {
            lastClicked = fileItem
        }

        override fun onFilesSelected() = Unit

        override fun onFileDeselected() = Unit

        override fun onFileOptionsClicked(
            view: View,
            fileItem: FileItem,
        ) = Unit
    }

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(FileExplorerHostActivity::class.java).setup().get()
        recyclerView = RecyclerView(activity)
        recyclerView.layoutManager = LinearLayoutManager(activity)
        recyclerView.itemAnimator = null
        listener = RecordingListener()
        adapter =
            FileExplorerRecyclerViewAdapter(
                activity,
                View(activity),
                View(activity),
                listener,
            )
        recyclerView.adapter = adapter
        activity.setContentView(recyclerView)
        layoutRecycler()
    }

    private fun file(
        name: String,
        path: String = name,
        isDir: Boolean = false,
        size: Long = 10,
        modTime: String = "2026-06-01T00:00:00Z",
        mimeType: String = if (isDir) "inode/directory" else "text/plain",
    ) = FileItem(remote, path, name, size, modTime, mimeType, isDir, false)

    private fun layoutRecycler() {
        val width = View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
        recyclerView.measure(width, height)
        recyclerView.layout(0, 0, 1000, 2000)
    }

    private fun idleAndAwait(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            layoutRecycler()
            if (condition()) return
            if (System.nanoTime() >= deadline) {
                error("Timed out waiting for adapter state")
            }
            Thread.sleep(5)
        }
    }

    private fun rowsByName(): Map<String, View> {
        val rows = mutableMapOf<String, View>()
        for (index in 0 until recyclerView.childCount) {
            val row = recyclerView.getChildAt(index)
            val name = row.findViewById<TextView>(R.id.file_name).text.toString()
            rows[name] = row
        }
        return rows
    }

    private fun assertRowSelected(
        row: View,
        selected: Boolean,
        selectionMode: Boolean = selected,
    ) {
        val expectedColor =
            if (selected) activity.getColor(R.color.selectedItem) else Color.TRANSPARENT
        val actualColor = (row.background as? ColorDrawable)?.color ?: Color.TRANSPARENT
        assertEquals(expectedColor, actualColor)
        assertEquals(
            if (selectionMode) View.INVISIBLE else View.VISIBLE,
            row.findViewById<View>(R.id.file_options).visibility,
        )
    }

    @Test
    fun simultaneousListAndSelectionChangeRebindsSurvivingRows() {
        val folder = file("folder", isDir = true)
        val photo = file("photo.txt")
        adapter.renderState(
            ExplorerUiState(
                items = listOf(photo),
                initialized = true,
                searchMode = true,
                selectedItems = listOf(photo),
            ),
        )
        idleAndAwait { rowsByName().size == 1 }
        assertRowSelected(rowsByName().getValue("photo.txt"), selected = true)

        adapter.renderState(
            ExplorerUiState(
                items = listOf(folder, photo),
                initialized = true,
                searchMode = false,
                selectedItems = emptyList(),
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("folder", "photo.txt") }
        assertRowSelected(rowsByName().getValue("folder"), selected = false)
        assertRowSelected(rowsByName().getValue("photo.txt"), selected = false)
    }

    @Test
    fun selectionChangeAfterPendingListDiffStillRebindsSurvivingRows() {
        val folder = file("folder", isDir = true)
        val photo = file("photo.txt")
        val note = file("note.txt")
        adapter.renderState(
            ExplorerUiState(
                items = listOf(folder, photo),
                initialized = true,
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("folder", "photo.txt") }
        assertRowSelected(rowsByName().getValue("photo.txt"), selected = false)

        val nextItems = listOf(folder, photo, note)
        adapter.renderState(
            ExplorerUiState(
                items = nextItems,
                initialized = true,
            ),
        )
        adapter.renderState(
            ExplorerUiState(
                items = nextItems,
                initialized = true,
                selectedItems = listOf(photo),
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("folder", "photo.txt", "note.txt") }
        assertRowSelected(rowsByName().getValue("folder"), selected = false, selectionMode = true)
        assertRowSelected(rowsByName().getValue("photo.txt"), selected = true, selectionMode = true)
    }

    @Test
    fun metadataOnlyRefreshRebindsSurvivingRowContentAndClickMetadata() {
        val initial = file("report.txt", size = 10, modTime = "2026-06-01T00:00:00Z")
        adapter.renderState(
            ExplorerUiState(
                items = listOf(initial),
                initialized = true,
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("report.txt") }
        val initialRow = rowsByName().getValue("report.txt")
        assertEquals(
            initial.humanReadableSize,
            initialRow.findViewById<TextView>(R.id.file_size).text.toString(),
        )
        assertEquals(
            initial.humanReadableModTime,
            initialRow.findViewById<TextView>(R.id.file_modtime).text.toString(),
        )

        val refreshed =
            file(
                "report.txt",
                size = 4096,
                modTime = "2026-06-05T12:00:00Z",
                mimeType = "image/png",
            )
        adapter.renderState(
            ExplorerUiState(
                items = listOf(refreshed),
                initialized = true,
            ),
        )
        idleAndAwait {
            rowsByName()
                .get("report.txt")
                ?.findViewById<TextView>(R.id.file_size)
                ?.text
                ?.toString() == refreshed.humanReadableSize
        }
        val refreshedRow = rowsByName().getValue("report.txt")
        assertEquals(
            refreshed.humanReadableModTime,
            refreshedRow.findViewById<TextView>(R.id.file_modtime).text.toString(),
        )
        refreshedRow.performClick()
        assertSame(refreshed, listener.lastClicked)

        val directory =
            file(
                "report.txt",
                isDir = true,
                size = 4096,
                modTime = "2026-06-05T12:00:00Z",
            )
        adapter.renderState(
            ExplorerUiState(
                items = listOf(directory),
                initialized = true,
            ),
        )
        idleAndAwait {
            rowsByName()
                .get("report.txt")
                ?.findViewById<ImageView>(R.id.dir_icon)
                ?.visibility == View.VISIBLE
        }
        val directoryRow = rowsByName().getValue("report.txt")
        assertEquals(View.GONE, directoryRow.findViewById<View>(R.id.file_icon).visibility)
        directoryRow.performClick()
        assertSame(directory, listener.lastClicked)
    }

    @Test
    fun selectionOnlyUpdateRebindsRowsWithoutListChange() {
        val photo = file("photo.txt")
        adapter.renderState(
            ExplorerUiState(
                items = listOf(photo),
                initialized = true,
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("photo.txt") }
        assertRowSelected(rowsByName().getValue("photo.txt"), selected = false)

        adapter.renderState(
            ExplorerUiState(
                items = listOf(photo),
                initialized = true,
                selectedItems = listOf(photo),
            ),
        )
        idleAndAwait {
            rowsByName()
                .getValue("photo.txt")
                .findViewById<View>(R.id.file_options)
                .visibility == View.INVISIBLE
        }
        assertRowSelected(rowsByName().getValue("photo.txt"), selected = true)

        adapter.renderState(
            ExplorerUiState(
                items = listOf(photo),
                initialized = true,
                selectedItems = emptyList(),
            ),
        )
        idleAndAwait {
            rowsByName()
                .getValue("photo.txt")
                .findViewById<View>(R.id.file_options)
                .visibility == View.VISIBLE
        }
        assertRowSelected(rowsByName().getValue("photo.txt"), selected = false)
    }

    @Test
    fun displayOnlyUpdateRebindsRowsWithoutListChange() {
        val image = file("image.png", mimeType = "image/png")
        adapter.renderState(
            ExplorerUiState(
                items = listOf(image),
                initialized = true,
                wrapFileNames = true,
                thumbnailsVisible = false,
                thumbnailSizeLimit = 100,
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("image.png") }
        val initialName = rowsByName().getValue("image.png").findViewById<TextView>(R.id.file_name)
        assertEquals(TextUtils.TruncateAt.MIDDLE, initialName.ellipsize)
        assertTrue(initialName.isSingleLine)
        assertEquals(0, listener.thumbnailRequests)

        adapter.renderState(
            ExplorerUiState(
                items = listOf(image),
                initialized = true,
                wrapFileNames = false,
                thumbnailsVisible = true,
                thumbnailSizeLimit = 1,
            ),
        )
        idleAndAwait {
            rowsByName()
                .getValue("image.png")
                .findViewById<TextView>(R.id.file_name)
                .ellipsize == null
        }
        val updatedName = rowsByName().getValue("image.png").findViewById<TextView>(R.id.file_name)
        assertFalse(updatedName.isSingleLine)
        assertEquals(0, listener.thumbnailRequests)

        adapter.renderState(
            ExplorerUiState(
                items = listOf(image),
                initialized = true,
                wrapFileNames = false,
                thumbnailsVisible = true,
                thumbnailSizeLimit = 100,
            ),
        )
        idleAndAwait { listener.thumbnailRequests > 0 }
        assertTrue(listener.thumbnailRequests > 0)
    }

    @Test
    fun initialAndInsertedRowsAreNotReboundByPendingState() {
        val image = file("image.png", mimeType = "image/png")
        val secondImage = file("second.png", mimeType = "image/png")
        adapter.renderState(
            ExplorerUiState(
                items = listOf(image),
                initialized = true,
                wrapFileNames = false,
                thumbnailsVisible = true,
                thumbnailSizeLimit = 100,
                selectedItems = listOf(image),
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("image.png") }
        assertEquals(1, listener.thumbnailRequests)
        assertRowSelected(rowsByName().getValue("image.png"), selected = true)

        adapter.renderState(
            ExplorerUiState(
                items = listOf(image, secondImage),
                initialized = true,
                wrapFileNames = true,
                thumbnailsVisible = true,
                thumbnailSizeLimit = 100,
                selectedItems = emptyList(),
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("image.png", "second.png") }
        assertEquals(3, listener.thumbnailRequests)
        assertRowSelected(rowsByName().getValue("image.png"), selected = false)
        assertRowSelected(rowsByName().getValue("second.png"), selected = false)
        val updatedName = rowsByName().getValue("second.png").findViewById<TextView>(R.id.file_name)
        assertEquals(TextUtils.TruncateAt.MIDDLE, updatedName.ellipsize)
        assertTrue(updatedName.isSingleLine)
    }

    @Test
    fun simultaneousListAndDisplaySettingChangeRebindsSurvivingRows() {
        val folder = file("folder", isDir = true)
        val image = file("image.png", mimeType = "image/png")
        adapter.renderState(
            ExplorerUiState(
                items = listOf(image),
                initialized = true,
                wrapFileNames = true,
                thumbnailsVisible = false,
                thumbnailSizeLimit = 100,
            ),
        )
        idleAndAwait { rowsByName().size == 1 }
        val initialName = rowsByName().getValue("image.png").findViewById<TextView>(R.id.file_name)
        assertEquals(TextUtils.TruncateAt.MIDDLE, initialName.ellipsize)
        assertTrue(initialName.isSingleLine)
        assertEquals(0, listener.thumbnailRequests)

        adapter.renderState(
            ExplorerUiState(
                items = listOf(folder, image),
                initialized = true,
                wrapFileNames = false,
                thumbnailsVisible = true,
                thumbnailSizeLimit = 100,
            ),
        )
        idleAndAwait { rowsByName().keys == setOf("folder", "image.png") }
        val updatedName = rowsByName().getValue("image.png").findViewById<TextView>(R.id.file_name)
        assertEquals(null, updatedName.ellipsize)
        assertFalse(updatedName.isSingleLine)
        assertTrue(listener.thumbnailRequests > 0)
    }
}
