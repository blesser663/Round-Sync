package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.widget.Toast
import ca.pkay.rcloneexplorer.R
import es.dmoral.toasty.Toasty

internal enum class ExplorerToastKind {
    SUCCESS,
    ERROR,
    INFO,
}

internal data class ExplorerToastSpec(
    val messageRes: Int,
    val kind: ExplorerToastKind,
)

internal fun explorerToastSpec(toast: ExplorerToast): ExplorerToastSpec =
    when (toast) {
        ExplorerToast.FILE_RENAMED -> ExplorerToastSpec(R.string.file_renamed_success, ExplorerToastKind.SUCCESS)
        ExplorerToast.RENAME_FAILED -> ExplorerToastSpec(R.string.error_moving_file, ExplorerToastKind.ERROR)
        ExplorerToast.FOLDER_CREATED -> ExplorerToastSpec(R.string.make_directory_success, ExplorerToastKind.SUCCESS)
        ExplorerToast.FOLDER_CREATION_FAILED -> ExplorerToastSpec(R.string.error_mkdir, ExplorerToastKind.ERROR)
        ExplorerToast.DELETING_INFO -> ExplorerToastSpec(R.string.deleting_info, ExplorerToastKind.INFO)
        ExplorerToast.MOVING_INFO -> ExplorerToastSpec(R.string.moving_info, ExplorerToastKind.INFO)
        ExplorerToast.MOVE_FAILED -> ExplorerToastSpec(R.string.error_moving_file, ExplorerToastKind.ERROR)
        ExplorerToast.TRASH_EMPTIED -> ExplorerToastSpec(R.string.trash_emptied, ExplorerToastKind.SUCCESS)
        ExplorerToast.TRASH_EMPTY_FAILED -> ExplorerToastSpec(R.string.error_emptying_trash, ExplorerToastKind.ERROR)
    }

internal class ExplorerToastPresenter(
    private val contextProvider: () -> Context?,
    private val isAddedProvider: () -> Boolean,
    private val showToast: (Context, String, ExplorerToastKind) -> Unit = ::showToasty,
) {
    fun showRes(
        messageRes: Int,
        kind: ExplorerToastKind,
    ) {
        if (!isAddedProvider()) return
        val ctx = contextProvider() ?: return
        showToast(ctx, ctx.getString(messageRes), kind)
    }

    fun showToast(toast: ExplorerToast) {
        val spec = explorerToastSpec(toast)
        showRes(spec.messageRes, spec.kind)
    }
}

private fun showToasty(
    context: Context,
    message: String,
    kind: ExplorerToastKind,
) {
    val toast =
        when (kind) {
            ExplorerToastKind.SUCCESS -> Toasty.success(context, message, Toast.LENGTH_SHORT, true)
            ExplorerToastKind.ERROR -> Toasty.error(context, message, Toast.LENGTH_SHORT, true)
            ExplorerToastKind.INFO -> Toasty.info(context, message, Toast.LENGTH_SHORT, true)
        }
    toast.show()
}
