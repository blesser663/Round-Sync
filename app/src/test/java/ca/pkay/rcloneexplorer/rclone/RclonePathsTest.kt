package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.content.ContextWrapper
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RclonePathsTest {
    private class ExternalStorageContext(
        base: Context,
        var externalFilesDir: File?,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File? = externalFilesDir
    }

    private val base: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(sdk = [34])
    fun missingExternalStorageFailsWithoutCreatingInternalFallback() {
        val fallback = File(base.filesDir, "fallback-local")
        fallback.deleteRecursively()
        val context = ExternalStorageContext(base, externalFilesDir = null)

        assertThrows(LocalStorageUnavailableException::class.java) {
            RclonePaths.localRemotePathPrefix(RemoteItem("local", "local"), context)
        }

        assertFalse(fallback.exists())
    }

    @Test
    @Config(sdk = [34])
    fun missingExternalStorageLeavesLegacyFallbackDataUntouched() {
        val fallback = File(base.filesDir, "fallback-local").apply { mkdirs() }
        val marker = File(fallback, "legacy-marker.txt").apply { writeText("keep") }
        val context = ExternalStorageContext(base, externalFilesDir = null)

        assertThrows(LocalStorageUnavailableException::class.java) {
            RclonePaths.localRemotePathPrefix(RemoteItem("local", "local"), context)
        }

        assertTrue(marker.isFile)
        assertEquals("keep", marker.readText())
    }

    @Test
    @Config(sdk = [34])
    fun pathAliasDoesNotRequireManagedExternalStorage() {
        val context = ExternalStorageContext(base, externalFilesDir = null)
        val alias = RemoteItem("internal", "local").apply { setIsPathAlias(true) }

        assertEquals("", RclonePaths.localRemotePathPrefix(alias, context))
        assertFalse(RclonePaths.usesManagedLocalStorage(alias))
    }

    @Test
    @Config(sdk = [29])
    fun legacyAndroidStillUsesExternalStorageDirectory() {
        val context = ExternalStorageContext(base, externalFilesDir = null)

        assertEquals(
            Environment.getExternalStorageDirectory().absolutePath,
            RclonePaths.localRemotePathPrefix(RemoteItem("local", "local"), context),
        )
    }
}
