package ca.pkay.rcloneexplorer.activities

import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.SharingActivity
import ca.pkay.rcloneexplorer.R
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SharingActivityIntentTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")

    @Before
    fun setUp() {
        configFile.delete()
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .clear()
            .commit()
        ShadowDialog.reset()
    }

    @After
    fun tearDown() {
        configFile.delete()
        ShadowDialog.reset()
    }

    private fun launch(intent: Intent): SharingActivity =
        Robolectric.buildActivity(SharingActivity::class.java, intent).create().get()

    @Test
    fun unsupportedActionFinishesWithoutStartingDestinationFragment() {
        val activity = launch(Intent(Intent.ACTION_VIEW))

        assertTrue(activity.isFinishing)
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.flFragment))
    }

    @Test
    fun sendIntentWithoutMimeTypeFinishesWithoutConfigurationPrompt() {
        val activity = launch(Intent(Intent.ACTION_SEND))

        assertTrue(activity.isFinishing)
        assertNull(ShadowDialog.getLatestDialog())
    }

    @Test
    fun sendIntentWithoutStreamFinishesAndShowsNotConfiguredPromptWhenNoConfigExists() {
        val activity = launch(Intent(Intent.ACTION_SEND).setType("text/plain"))

        assertTrue(activity.isFinishing)
        assertNotNull(ShadowDialog.getLatestDialog())
        assertNull(activity.supportFragmentManager.findFragmentById(R.id.flFragment))
    }

    @Test
    fun sendMultipleIntentWithoutStreamFinishesAndShowsNotConfiguredPrompt() {
        val activity = launch(Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*"))

        assertTrue(activity.isFinishing)
        assertNotNull(ShadowDialog.getLatestDialog())
    }
}
