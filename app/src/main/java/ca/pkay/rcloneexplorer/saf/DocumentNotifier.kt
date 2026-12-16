package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig

/** Builds and dispatches the SAF notification URIs used by the provider. */
internal class DocumentNotifier(
    private val onNotify: (Uri) -> Unit,
) {
    fun notifyDocument(documentId: String) {
        val rooted =
            if (documentId == DocumentIds.ROOT_DOC_ID_VALUE) {
                documentId
            } else {
                DocumentIds.getRootedDocumentId(DocumentIds.getShortId(documentId))
            }
        onNotify(DocumentsContract.buildTreeDocumentUri(BuildConfig.VCP_AUTHORITY, rooted))
    }

    fun notifyUri(uri: Uri) {
        onNotify(uri)
    }
}
