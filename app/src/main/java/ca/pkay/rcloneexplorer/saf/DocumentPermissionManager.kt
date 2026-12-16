package ca.pkay.rcloneexplorer.saf

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.util.FLog

private const val TAG = "VirtualContentProvider"

/** Platform operations used by [DocumentPermissionManager]. */
internal interface PermissionEnvironment {
    fun isGrantAllEnabled(): Boolean

    fun callingPackage(): String?

    fun checkCallingUriPermission(
        uri: Uri,
        modeFlags: Int,
    ): Int

    fun checkCallingPermission(permission: String): Int

    fun outgoingPersistedUriPermissions(): List<Uri>

    fun grantUriPermission(
        packageName: String,
        uri: Uri,
        modeFlags: Int,
    )

    fun revokeDocumentPermission(documentId: String)
}

internal class ProviderPermissionEnvironment(
    context: Context,
    private val preferences: SharedPreferences,
    private val grantAllKey: String,
    private val callingPackageProvider: () -> String?,
    private val revokePermission: (String) -> Unit,
) : PermissionEnvironment {
    private val appContext = context.applicationContext

    override fun isGrantAllEnabled(): Boolean = preferences.getBoolean(grantAllKey, false)

    override fun callingPackage(): String? = callingPackageProvider()

    override fun checkCallingUriPermission(
        uri: Uri,
        modeFlags: Int,
    ): Int = appContext.checkCallingUriPermission(uri, modeFlags)

    override fun checkCallingPermission(permission: String): Int = appContext.checkCallingPermission(permission)

    override fun outgoingPersistedUriPermissions(): List<Uri> =
        appContext.contentResolver.outgoingPersistedUriPermissions.map { it.uri }

    override fun grantUriPermission(
        packageName: String,
        uri: Uri,
        modeFlags: Int,
    ) {
        appContext.grantUriPermission(packageName, uri, modeFlags)
    }

    override fun revokeDocumentPermission(documentId: String) {
        revokePermission(documentId)
    }
}

/** Applies the provider's optional read-only grant and revoke policy. */
internal class DocumentPermissionManager(
    private val environment: PermissionEnvironment,
) {
    fun grant(documentId: String) {
        if (environment.isGrantAllEnabled()) {
            val uri = DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)
            if (!callerHasPermission(uri)) {
                val packageName = environment.callingPackage()
                // A metadata query must never upgrade a read-only grant to write access.
                if (packageName != null &&
                    environment.checkCallingPermission(Manifest.permission.MANAGE_DOCUMENTS) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    environment.grantUriPermission(
                        packageName,
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
        }
    }

    fun revoke(documentId: String) {
        environment.revokeDocumentPermission(documentId)
    }

    private fun callerHasPermission(uri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val hasUriPermission =
            PackageManager.PERMISSION_GRANTED ==
                environment.checkCallingUriPermission(uri, flags)
        val hasPersistedPermission =
            environment.outgoingPersistedUriPermissions().any { it == uri }
        if (!hasUriPermission && hasPersistedPermission) {
            FLog.v(
                TAG,
                "Client already has persisted permission, not granting additional permissions",
            )
        }
        return hasUriPermission || hasPersistedPermission
    }
}
