package ca.pkay.rcloneexplorer.sharing

import android.net.Uri
import java.io.File
import java.io.InputStream

internal class RecordingShareStorage(
    private val root: File,
) : ShareStagingStorage {
    var createCount = 0
    var ownsFiles = true
    val active = mutableSetOf<String>()
    val deletedOwned = mutableListOf<String>()
    val deletedLegacy = mutableListOf<String>()
    val inactive = mutableListOf<String>()

    override fun createStagingFile(displayName: String): File? {
        createCount++
        val dir = File(root, "dir-$createCount").apply { mkdirs() }
        return File(dir, displayName).apply { writeText("") }
    }

    override fun markActive(file: File) {
        active.add(file.absolutePath)
    }

    override fun deleteOwned(file: File): Boolean {
        if (!ownsFiles) return false
        val deleted = file.delete()
        file.parentFile?.delete()
        if (deleted) deletedOwned.add(file.absolutePath)
        return deleted
    }

    override fun deleteLegacyStaged(file: File): Boolean {
        val deleted = file.delete()
        if (deleted) deletedLegacy.add(file.absolutePath)
        return deleted
    }

    override fun markInactive(file: File) {
        active.remove(file.absolutePath)
        inactive.add(file.absolutePath)
    }

    fun createStagingFileForTest(
        displayName: String,
        content: String = "data",
    ): File = requireNotNull(createStagingFile(displayName)).apply { writeText(content) }
}

internal class FakeShareContentSource : ShareContentSource {
    val names = mutableMapOf<String, String?>()
    val streams = mutableMapOf<String, () -> InputStream?>()
    val openedUris = mutableListOf<String>()
    var resolveDisplayNameFailure: RuntimeException? = null

    override fun resolveDisplayName(uri: Uri): String? {
        resolveDisplayNameFailure?.let { throw it }
        return names[uri.toString()]
    }

    override fun openInputStream(uri: Uri): InputStream? {
        openedUris.add(uri.toString())
        return streams[uri.toString()]?.invoke()
    }
}

internal class FakeUploadProgressPresenter : ShareUploadProgressPresenter {
    val handles = mutableListOf<Handle>()
    var lastCancel: (() -> Unit)? = null
    var dismissActiveCount = 0

    override fun obtain(onCancel: () -> Unit): ShareUploadProgress {
        lastCancel = onCancel
        val handle = Handle()
        handles.add(handle)
        return handle
    }

    override fun dismissActive() {
        dismissActiveCount++
    }

    class Handle : ShareUploadProgress {
        var showCount = 0
        var dismissCount = 0

        override fun show() {
            showCount++
        }

        override fun dismiss() {
            dismissCount++
        }
    }
}
