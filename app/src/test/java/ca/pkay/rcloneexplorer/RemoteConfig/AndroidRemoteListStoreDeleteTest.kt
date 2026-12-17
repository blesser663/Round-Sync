// Existing test package convention mirrors production's uppercase package segments.
@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RcloneRemoteDeleteException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class AndroidRemoteListStoreDeleteTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: RoundSyncApplication get() = ApplicationProvider.getApplicationContext()
    private val prefs: SharedPreferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val pinnedKey get() = context.getString(R.string.shared_preferences_pinned_remotes)
    private val hiddenKey get() = context.getString(R.string.shared_preferences_hidden_remotes)
    private val drawerPinnedKey get() = context.getString(R.string.shared_preferences_drawer_pinned_remotes)
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        prefs.edit().clear().commit()
    }

    private fun installExecutor(executor: ProcessExecutor) {
        rcloneInstallation = installTestRclone(app, Rclone(app, executor))
    }

    private fun seedPrefs(vararg names: String) {
        val entries = names.toSet()
        prefs
            .edit()
            .putStringSet(pinnedKey, entries)
            .putStringSet(hiddenKey, entries)
            .putStringSet(drawerPinnedKey, entries)
            .commit()
    }

    private fun assertPrefsContainAll(vararg names: String) {
        val expected = names.toSet()
        assertEquals(expected, prefs.getStringSet(pinnedKey, emptySet()))
        assertEquals(expected, prefs.getStringSet(hiddenKey, emptySet()))
        assertEquals(expected, prefs.getStringSet(drawerPinnedKey, emptySet()))
    }

    private fun assertPrefsDoNotContain(name: String) {
        assertFalse(name in prefs.getStringSet(pinnedKey, emptySet()).orEmpty())
        assertFalse(name in prefs.getStringSet(hiddenKey, emptySet()).orEmpty())
        assertFalse(name in prefs.getStringSet(drawerPinnedKey, emptySet()).orEmpty())
    }

    @Test
    fun nonzeroDeleteExitDoesNotClearRemotePreferences() {
        installExecutor(
            ProcessExecutor { _, _ ->
                TestProcess(exitCode = 1, errorText = "delete failed")
            },
        )
        seedPrefs("alpha", "bravo")

        val thrown =
            try {
                runBlocking { AndroidRemoteListStore(context, prefs).deleteRemote("alpha") }
                null
            } catch (e: Exception) {
                e
            }

        assertNotNull("failed rclone delete must not look successful", thrown)
        val failure = thrown as RcloneRemoteDeleteException
        assertEquals(1, failure.exitCode)
        assertPrefsContainAll("alpha", "bravo")
    }

    @Test
    fun deleteIoFailureDoesNotClearRemotePreferences() {
        installExecutor(
            ProcessExecutor { _, _ ->
                throw IOException("unable to start rclone")
            },
        )
        seedPrefs("alpha", "bravo")

        val thrown =
            try {
                runBlocking { AndroidRemoteListStore(context, prefs).deleteRemote("alpha") }
                null
            } catch (e: Exception) {
                e
            }

        assertNotNull("I/O failure must not look successful", thrown)
        assertTrue(thrown is RcloneRemoteDeleteException)
        assertTrue((thrown as RcloneRemoteDeleteException).cause is IOException)
        assertPrefsContainAll("alpha", "bravo")
    }

    @Test
    fun deleteBlockedWhenTaskReferencesRemote() {
        seedPrefs("alpha", "bravo")
        val task =
            runBlocking {
                app.container.dataRepository.createTask(
                    Task(0).apply {
                        title = "Photos"
                        remoteId = "alpha"
                        remoteType = RemoteItem.GOOGLE_DRIVE
                        remotePath = "/photos"
                        localPath = "/local/photos"
                    },
                )
            }
        val commands = mutableListOf<List<String>>()
        installExecutor(
            ProcessExecutor { args, _ ->
                commands += args.toList()
                TestProcess(exitCode = 0)
            },
        )

        val thrown =
            try {
                runBlocking { AndroidRemoteListStore(context, prefs).deleteRemote("alpha") }
                null
            } catch (e: Exception) {
                e
            }

        assertNotNull("remote referenced by a task must not be deleted", thrown)
        val failure = thrown as RemoteInUseException
        assertEquals("alpha", failure.remoteName)
        assertEquals(listOf(task.id), failure.taskIds)
        assertTrue(commands.none { it.contains("delete") })
        assertPrefsContainAll("alpha", "bravo")
    }

    @Test
    fun successfulDeleteClearsOnlyRequestedRemotePreferences() {
        seedPrefs("alpha", "bravo")
        runBlocking {
            app.container.dataRepository.createTask(
                Task(0).apply {
                    title = "Other remote task"
                    remoteId = "bravo"
                    remoteType = RemoteItem.GOOGLE_DRIVE
                    remotePath = "/photos"
                    localPath = "/local/photos"
                },
            )
        }
        val commands = mutableListOf<List<String>>()
        installExecutor(
            ProcessExecutor { args, _ ->
                commands += args.toList()
                TestProcess(exitCode = 0)
            },
        )

        runBlocking { AndroidRemoteListStore(context, prefs).deleteRemote("alpha") }

        assertEquals(1, commands.size)
        assertTrue(commands.single().contains("delete"))
        assertPrefsDoNotContain("alpha")
        assertTrue("bravo" in prefs.getStringSet(pinnedKey, emptySet()).orEmpty())
        assertTrue("bravo" in prefs.getStringSet(hiddenKey, emptySet()).orEmpty())
        assertTrue("bravo" in prefs.getStringSet(drawerPinnedKey, emptySet()).orEmpty())
    }
}
