package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.RoundSyncApplication
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InitialSyncCompletionStoreTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext<RoundSyncApplication>()

    private class CommitControllablePreferences(
        private val delegate: SharedPreferences,
    ) : SharedPreferences by delegate {
        var failCommits = false

        override fun edit(): SharedPreferences.Editor {
            val editor = delegate.edit()
            return object : SharedPreferences.Editor {
                override fun putString(
                    key: String?,
                    value: String?,
                ): SharedPreferences.Editor {
                    editor.putString(key, value)
                    return this
                }

                override fun putStringSet(
                    key: String?,
                    values: MutableSet<String>?,
                ): SharedPreferences.Editor {
                    editor.putStringSet(key, values)
                    return this
                }

                override fun putInt(
                    key: String?,
                    value: Int,
                ): SharedPreferences.Editor {
                    editor.putInt(key, value)
                    return this
                }

                override fun putLong(
                    key: String?,
                    value: Long,
                ): SharedPreferences.Editor {
                    editor.putLong(key, value)
                    return this
                }

                override fun putFloat(
                    key: String?,
                    value: Float,
                ): SharedPreferences.Editor {
                    editor.putFloat(key, value)
                    return this
                }

                override fun putBoolean(
                    key: String?,
                    value: Boolean,
                ): SharedPreferences.Editor {
                    editor.putBoolean(key, value)
                    return this
                }

                override fun remove(key: String?): SharedPreferences.Editor {
                    editor.remove(key)
                    return this
                }

                override fun clear(): SharedPreferences.Editor {
                    editor.clear()
                    return this
                }

                override fun commit(): Boolean {
                    if (failCommits) return false
                    return editor.commit()
                }

                override fun apply() {
                    if (!failCommits) editor.apply()
                }
            }
        }
    }

    private fun initialTask(): Task =
        Task(42L).apply {
            title = "Photos"
            remoteId = "drive"
            remoteType = 3
            remotePath = "remote/photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
        }

    @Before
    fun clearPreferences() {
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun cleanUp() {
        clearPreferences()
    }

    @Test
    fun failedMarkCompletedCommitIsReportedAndDoesNotCreateMarker() {
        val preferences =
            CommitControllablePreferences(
                context.getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE),
            )
        val store = SharedPreferencesInitialSyncCompletionStore(preferences)
        val task = initialTask()

        preferences.failCommits = true
        assertFalse(store.markCompleted(task))
        assertFalse(store.isCompleted(task))

        preferences.failCommits = false
        assertTrue(store.markCompleted(task))
        assertTrue(store.isCompleted(task))
    }

    @Test
    fun failedClearCommitLeavesMarkerAndSuccessfulClearRemovesIt() {
        val preferences =
            CommitControllablePreferences(
                context.getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE),
            )
        val store = SharedPreferencesInitialSyncCompletionStore(preferences)
        val task = initialTask()
        assertTrue(store.markCompleted(task))

        preferences.failCommits = true
        assertFalse(store.clear(task.id))
        assertTrue(store.isCompleted(task))

        preferences.failCommits = false
        assertTrue(store.clear(task.id))
        assertFalse(store.isCompleted(task))
        assertTrue(store.clear(task.id))
    }
}
