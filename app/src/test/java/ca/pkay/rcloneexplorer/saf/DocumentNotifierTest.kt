package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentNotifierTest {
    @Test
    fun documentNotificationNormalizesRootedIdsAndRoot() {
        val notified = ArrayList<Uri>()
        val notifier = DocumentNotifier { notified.add(it) }

        notifier.notifyDocument("remote:/dir/file")
        notifier.notifyDocument(DocumentIds.ROOT_DOC_PREFIX_VALUE + "remote:/dir/file")
        notifier.notifyDocument(
            DocumentIds.ROOT_DOC_PREFIX_VALUE +
                DocumentIds.ROOT_DOC_PREFIX_VALUE +
                "remote:/dir/file",
        )
        notifier.notifyDocument(DocumentIds.ROOT_DOC_ID_VALUE)

        assertEquals(
            DocumentsContract.buildTreeDocumentUri(
                BuildConfig.VCP_AUTHORITY,
                DocumentIds.ROOT_DOC_PREFIX_VALUE + "remote:/dir/file",
            ),
            notified[0],
        )
        assertEquals(notified[0], notified[1])
        assertEquals(notified[0], notified[2])
        assertEquals(
            DocumentsContract.buildTreeDocumentUri(
                BuildConfig.VCP_AUTHORITY,
                DocumentIds.ROOT_DOC_ID_VALUE,
            ),
            notified[3],
        )
    }

    @Test
    fun uriNotificationIsForwardedUnchanged() {
        val notified = ArrayList<Uri>()
        val notifier = DocumentNotifier { notified.add(it) }
        val uri = Uri.parse("content://example.test/tree")

        notifier.notifyUri(uri)

        assertEquals(listOf(uri), notified)
    }
}
