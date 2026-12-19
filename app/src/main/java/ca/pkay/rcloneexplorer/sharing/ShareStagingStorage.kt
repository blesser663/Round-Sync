package ca.pkay.rcloneexplorer.sharing

import android.content.Context
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import java.io.File

internal interface ShareStagingStorage {
    fun createStagingFile(displayName: String): File?

    fun markActive(file: File)

    fun deleteOwned(file: File): Boolean

    fun deleteLegacyStaged(file: File): Boolean

    fun markInactive(file: File)
}

internal class ContextShareStagingStorage(
    private val context: Context,
) : ShareStagingStorage {
    override fun createStagingFile(displayName: String): File? =
        SharedUploadStaging.createStagingFile(context, displayName)

    override fun markActive(file: File) {
        SharedUploadStaging.markActive(context, file)
    }

    override fun deleteOwned(file: File): Boolean = SharedUploadStaging.deleteOwned(context, file)

    override fun deleteLegacyStaged(file: File): Boolean = SharedUploadStaging.deleteLegacyStaged(context, file)

    override fun markInactive(file: File) {
        SharedUploadStaging.markInactive(context, file)
    }
}
