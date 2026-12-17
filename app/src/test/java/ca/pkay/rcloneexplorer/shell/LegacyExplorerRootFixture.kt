package ca.pkay.rcloneexplorer.shell

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import ca.pkay.rcloneexplorer.R

/**
 * Programmatic legacy-bar fixture for [XmlExplorerChrome] tests. The production fragment
 * layout is Compose-only; shell tests still exercise the XML chrome fallback contract
 * with views carrying the legacy resource IDs.
 */
internal fun legacyExplorerRoot(context: Context): View {
    val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val selectionBar =
        LinearLayout(context).apply { id = R.id.bottom_bar }.also { bar ->
            listOf(
                R.id.file_download,
                R.id.file_move,
                R.id.file_rename,
                R.id.file_delete,
            ).forEach { id ->
                bar.addView(View(context).apply { this.id = id })
            }
        }
    val moveBar =
        LinearLayout(context).apply { id = R.id.move_bar }.also { bar ->
            listOf(
                R.id.cancel_move,
                R.id.select_move,
                R.id.new_folder,
            ).forEach { id ->
                bar.addView(View(context).apply { this.id = id })
            }
        }
    root.addView(selectionBar)
    root.addView(moveBar)
    return root
}
