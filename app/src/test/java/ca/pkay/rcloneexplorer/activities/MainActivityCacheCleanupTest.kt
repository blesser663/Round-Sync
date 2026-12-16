package ca.pkay.rcloneexplorer.activities

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MainActivityCacheCleanupTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", true)
            .commit()
        shadowOf(context as android.app.Application)
            .grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    @Test
    fun destroyingMainActivityDoesNotDeleteSharedUploadStagingOrSiblingCacheFiles() {
        val staged =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "image.jpg")).apply {
                writeText("active upload")
            }
        val sibling =
            File(requireNotNull(context.externalCacheDir), "unrelated-cache.txt").apply {
                writeText("keep")
            }
        try {
            val controller =
                Robolectric
                    .buildActivity(MainActivity::class.java, Intent(context, MainActivity::class.java))
                    .create()
            controller.pause().stop().destroy()
            Thread.sleep(100)

            assertTrue(staged.exists())
            assertTrue(sibling.exists())
        } finally {
            staged.delete()
            staged.parentFile?.delete()
            sibling.delete()
        }
    }
}
