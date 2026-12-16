package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.content.Intent
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EphemeralContentChangedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun legacyDeleteBroadcastFallsBackToDeletedFileParentPath() {
        val remote = RemoteItem("drive", "drive")
        val dataBuilder = baseData(Type.DELETE, remote)
        dataBuilder.putByteArray(
            EphemeralWorker.DELETE_FILE,
            fileItemBytes(FileItem(remote, "//drive/photos/image.jpg", "image.jpg", 0L, "", "", false, false)),
        )
        val data = dataBuilder.build()

        val intent = contentChangedIntent(Type.DELETE, data, context)

        assertRemoteAndAction(intent, remote.name)
        assertEquals(
            "//drive/photos",
            intent!!.getStringExtra(context.getString(R.string.background_service_broadcast_data_path)),
        )
    }

    @Test
    fun legacyMoveBroadcastFallsBackToMovedFileParentPathForSource() {
        val remote = RemoteItem("drive", "drive")
        val dataBuilder = baseData(Type.MOVE, remote)
        dataBuilder.putString(EphemeralWorker.MOVE_TARGETPATH, "//drive/archive")
        dataBuilder.putByteArray(
            EphemeralWorker.MOVE_FILE,
            fileItemBytes(FileItem(remote, "//drive/inbox/file.txt", "file.txt", 0L, "", "", false, false)),
        )
        val data = dataBuilder.build()

        val intent = contentChangedIntent(Type.MOVE, data, context)

        assertRemoteAndAction(intent, remote.name)
        assertEquals(
            "//drive/archive",
            intent!!.getStringExtra(context.getString(R.string.background_service_broadcast_data_path)),
        )
        assertEquals(
            "//drive/inbox",
            intent.getStringExtra(context.getString(R.string.background_service_broadcast_data_path2)),
        )
    }

    @Test
    fun legacyRootDeleteBroadcastUsesRemoteRootForBareEntryName() {
        val remote = RemoteItem("drive", "drive")
        val dataBuilder = baseData(Type.DELETE, remote)
        dataBuilder.putByteArray(
            EphemeralWorker.DELETE_FILE,
            fileItemBytes(FileItem(remote, "image.jpg", "image.jpg", 0L, "", "", false, false)),
        )
        val data = dataBuilder.build()

        val intent = contentChangedIntent(Type.DELETE, data, context)

        assertRemoteAndAction(intent, remote.name)
        assertEquals(
            "//drive",
            intent!!.getStringExtra(context.getString(R.string.background_service_broadcast_data_path)),
        )
    }

    @Test
    fun legacyRootDeleteBroadcastUsesRemoteRootForStartAtRootPath() {
        val remote = RemoteItem("drive", "drive")
        val dataBuilder = baseData(Type.DELETE, remote)
        dataBuilder.putByteArray(
            EphemeralWorker.DELETE_FILE,
            fileItemBytes(FileItem(remote, "image.jpg", "image.jpg", 0L, "", "", false, true)),
        )
        val data = dataBuilder.build()

        val intent = contentChangedIntent(Type.DELETE, data, context)

        assertRemoteAndAction(intent, remote.name)
        assertEquals(
            "//drive",
            intent!!.getStringExtra(context.getString(R.string.background_service_broadcast_data_path)),
        )
    }

    @Test
    fun legacyRootMoveBroadcastUsesRemoteRootForSource() {
        val remote = RemoteItem("drive", "drive")
        val dataBuilder = baseData(Type.MOVE, remote)
        dataBuilder.putString(EphemeralWorker.MOVE_TARGETPATH, "//drive/archive")
        dataBuilder.putByteArray(
            EphemeralWorker.MOVE_FILE,
            fileItemBytes(FileItem(remote, "file.txt", "file.txt", 0L, "", "", false, true)),
        )
        val data = dataBuilder.build()

        val intent = contentChangedIntent(Type.MOVE, data, context)

        assertRemoteAndAction(intent, remote.name)
        assertEquals(
            "//drive/archive",
            intent!!.getStringExtra(context.getString(R.string.background_service_broadcast_data_path)),
        )
        assertEquals(
            "//drive",
            intent.getStringExtra(context.getString(R.string.background_service_broadcast_data_path2)),
        )
    }

    @Test
    fun explicitBroadcastPathsTakePrecedenceOverFileFallback() {
        val remote = RemoteItem("drive", "drive")
        val dataBuilder = baseData(Type.DELETE, remote)
        dataBuilder.putString(EphemeralWorker.DELETE_TARGETPATH, "//drive/current")
        dataBuilder.putByteArray(
            EphemeralWorker.DELETE_FILE,
            fileItemBytes(FileItem(remote, "//drive/other/file.txt", "file.txt", 0L, "", "", false, false)),
        )
        val data = dataBuilder.build()

        val intent = contentChangedIntent(Type.DELETE, data, context)

        assertRemoteAndAction(intent, remote.name)
        assertEquals(
            "//drive/current",
            intent!!.getStringExtra(context.getString(R.string.background_service_broadcast_data_path)),
        )
    }

    @Test
    fun downloadDoesNotBroadcastARefresh() {
        val remote = RemoteItem("drive", "drive")
        val data = baseData(Type.DOWNLOAD, remote).build()

        assertNull(contentChangedIntent(Type.DOWNLOAD, data, context))
    }

    private fun baseData(
        type: Type,
        remote: RemoteItem,
    ): Data.Builder =
        Data
            .Builder()
            .putString(EphemeralWorker.EPHEMERAL_TYPE, type.name)
            .putByteArray(EphemeralWorker.REMOTE, remoteBytes(remote))

    private fun assertRemoteAndAction(
        intent: Intent?,
        remoteName: String,
    ) {
        assertEquals(context.getString(R.string.background_service_broadcast), intent!!.action)
        assertEquals(
            remoteName,
            intent.getStringExtra(context.getString(R.string.background_service_broadcast_data_remote)),
        )
    }

    private fun remoteBytes(remote: RemoteItem): ByteArray {
        val parcel = Parcel.obtain()
        return try {
            remote.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }

    private fun fileItemBytes(fileItem: FileItem): ByteArray {
        val parcel = Parcel.obtain()
        return try {
            fileItem.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }
}
