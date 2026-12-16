package ca.pkay.rcloneexplorer.saf

import android.database.MatrixCursor
import android.os.Bundle
import android.provider.DocumentsContract

/**
 * MatrixCursor exposing provider extras on API 23.
 * MatrixCursor.setExtras was only added in API 23 after this provider's minSdk floor was fixed.
 */
internal class ExtrasMatrixCursor(
    columnNames: Array<String>,
    private val extras: Bundle,
) : MatrixCursor(columnNames) {
    override fun getExtras(): Bundle = extras
}

internal object DocumentCursors {
    fun loading(columns: Array<String>): ExtrasMatrixCursor {
        val bundle = Bundle()
        bundle.putBoolean(DocumentsContract.EXTRA_LOADING, true)
        return ExtrasMatrixCursor(columns, bundle)
    }

    fun error(
        columns: Array<String>,
        error: String,
        info: String? = null,
    ): ExtrasMatrixCursor {
        val bundle = Bundle()
        bundle.putString(DocumentsContract.EXTRA_ERROR, error)
        if (info != null) {
            bundle.putString(DocumentsContract.EXTRA_INFO, info)
        }
        return ExtrasMatrixCursor(columns, bundle)
    }

    fun info(
        columns: Array<String>,
        info: String,
    ): ExtrasMatrixCursor {
        val bundle = Bundle()
        bundle.putString(DocumentsContract.EXTRA_INFO, info)
        return ExtrasMatrixCursor(columns, bundle)
    }
}
