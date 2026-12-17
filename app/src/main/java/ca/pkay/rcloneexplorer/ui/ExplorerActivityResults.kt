package ca.pkay.rcloneexplorer.ui

import android.app.Activity
import android.content.Intent
import ca.pkay.rcloneexplorer.FilePicker
import java.io.File
import java.util.ArrayList

/** Pure activity-result parsers preserving the explorer upload/download/sync result contracts. */
@Suppress("UNCHECKED_CAST", "DEPRECATION", "ReturnCount")
internal fun explorerUploadResult(
    resultCode: Int,
    data: Intent?,
): ExplorerEvent.UploadFilesSelected? {
    if (resultCode != Activity.RESULT_OK) return null
    val files =
        data?.getSerializableExtra(FilePicker.FILE_PICKER_RESULT) as? ArrayList<File> ?: return null
    if (files.isEmpty()) return null
    return ExplorerEvent.UploadFilesSelected(files.map { it.path })
}

@Suppress("ReturnCount")
internal fun explorerDownloadResult(
    resultCode: Int,
    data: Intent?,
): ExplorerEvent? {
    if (resultCode != Activity.RESULT_OK) {
        return ExplorerEvent.DownloadCancelled
    }
    val selectedPath = data?.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return null
    return ExplorerEvent.DownloadDestinationSelected(selectedPath)
}

@Suppress("ReturnCount")
internal fun explorerSyncResult(
    resultCode: Int,
    data: Intent?,
): ExplorerEvent? {
    if (resultCode != Activity.RESULT_OK) return null
    val path = data?.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return null
    return ExplorerEvent.SyncDestinationSelected(path)
}
