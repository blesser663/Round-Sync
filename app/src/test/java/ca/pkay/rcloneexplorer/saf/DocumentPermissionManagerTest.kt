package ca.pkay.rcloneexplorer.saf

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentPermissionManagerTest {
    private class FakePermissionEnvironment : PermissionEnvironment {
        var grantAll = false
        var pkg: String? = "client.package"
        var uriPermission = PackageManager.PERMISSION_DENIED
        var manageDocuments = PackageManager.PERMISSION_GRANTED
        val persisted = ArrayList<Uri>()
        val granted = ArrayList<Triple<String, Uri, Int>>()
        val revoked = ArrayList<String>()

        override fun isGrantAllEnabled(): Boolean = grantAll

        override fun callingPackage(): String? = pkg

        override fun checkCallingUriPermission(
            uri: Uri,
            modeFlags: Int,
        ): Int = uriPermission

        override fun checkCallingPermission(permission: String): Int {
            assertEquals(Manifest.permission.MANAGE_DOCUMENTS, permission)
            return manageDocuments
        }

        override fun outgoingPersistedUriPermissions(): List<Uri> = persisted

        override fun grantUriPermission(
            packageName: String,
            uri: Uri,
            modeFlags: Int,
        ) {
            granted.add(Triple(packageName, uri, modeFlags))
        }

        override fun revokeDocumentPermission(documentId: String) {
            revoked.add(documentId)
        }
    }

    private fun expectedUri(documentId: String): Uri =
        DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)

    @Test
    fun grantDoesNothingWhenPreferenceDisabled() {
        val env = FakePermissionEnvironment()
        val manager = DocumentPermissionManager(env)

        manager.grant("remote:/file")

        assertTrue(env.granted.isEmpty())
    }

    @Test
    fun grantAddsReadOnlyPermissionWhenAllowed() {
        val env = FakePermissionEnvironment().apply { grantAll = true }
        val manager = DocumentPermissionManager(env)

        manager.grant("remote:/file")

        assertEquals(1, env.granted.size)
        assertEquals("client.package", env.granted[0].first)
        assertEquals(expectedUri("remote:/file"), env.granted[0].second)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, env.granted[0].third)
    }

    @Test
    fun grantSkipsWhenCallerAlreadyHasReadWriteOrPersistedPermission() {
        val preGranted =
            FakePermissionEnvironment().apply {
                grantAll = true
                uriPermission = PackageManager.PERMISSION_GRANTED
            }
        DocumentPermissionManager(preGranted).grant("remote:/file")
        assertTrue(preGranted.granted.isEmpty())

        val persisted =
            FakePermissionEnvironment().apply {
                grantAll = true
                this.persisted.add(expectedUri("remote:/file"))
            }
        DocumentPermissionManager(persisted).grant("remote:/file")
        assertTrue(persisted.granted.isEmpty())
    }

    @Test
    fun grantSkipsWithoutCallingPackageOrManageDocumentsPermission() {
        val noPackage =
            FakePermissionEnvironment().apply {
                grantAll = true
                pkg = null
            }
        DocumentPermissionManager(noPackage).grant("remote:/file")
        assertTrue(noPackage.granted.isEmpty())

        val noManage =
            FakePermissionEnvironment().apply {
                grantAll = true
                manageDocuments = PackageManager.PERMISSION_DENIED
            }
        DocumentPermissionManager(noManage).grant("remote:/file")
        assertTrue(noManage.granted.isEmpty())
    }

    @Test
    fun revokeDelegatesDocumentIdToEnvironment() {
        val env = FakePermissionEnvironment()
        val manager = DocumentPermissionManager(env)

        manager.revoke("rclone/remotes/remote:/file")

        assertEquals(listOf("rclone/remotes/remote:/file"), env.revoked)
    }
}
