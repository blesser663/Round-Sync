package ca.pkay.rcloneexplorer.workmanager

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.sync.syncIdentity

/**
 * Remembers that a destructive initial bisync already completed when the
 * direction update could not be persisted, so a later run can repair the row
 * and continue incrementally instead of repeating `--resync`.
 */
internal interface InitialSyncCompletionStore {
    /** Returns false when the completion marker could not be durably persisted. */
    fun markCompleted(task: Task): Boolean

    fun isCompleted(task: Task): Boolean

    /** Returns false when an existing marker could not be durably removed. */
    fun clear(taskId: Long): Boolean
}

internal class SharedPreferencesInitialSyncCompletionStore(
    private val preferences: SharedPreferences,
) : InitialSyncCompletionStore {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
    )

    override fun markCompleted(task: Task): Boolean =
        commit(preferences.edit().putString(key(task.id), fingerprint(task)))

    override fun isCompleted(task: Task): Boolean {
        val stored = preferences.getString(key(task.id), null)
        return when {
            stored == null -> {
                false
            }

            stored == fingerprint(task) -> {
                true
            }

            else -> {
                // A mismatched marker must never authorize skipping initialization.
                clear(task.id)
                false
            }
        }
    }

    override fun clear(taskId: Long): Boolean =
        !preferences.contains(key(taskId)) ||
            commit(preferences.edit().remove(key(taskId)))

    // Completion markers gate destructive initial --resync runs. They must be
    // written synchronously so a failed commit can be surfaced instead of being
    // lost and silently repeating initialization on the next run.
    @SuppressLint("ApplySharedPref")
    private fun commit(editor: SharedPreferences.Editor): Boolean = editor.commit()

    private fun key(taskId: Long): String = "task_$taskId"

    private fun fingerprint(task: Task): String =
        task.syncIdentity().let { identity ->
            listOf(
                identity.remoteId,
                identity.remoteType.toString(),
                identity.remotePath,
                identity.localPath,
                identity.md5sum.toString(),
                identity.filterId?.toString().orEmpty(),
                identity.deleteExcluded.toString(),
            ).joinToString("\u0000")
        }

    private companion object {
        const val PREFERENCES_NAME = "sync_direction_transition"
    }
}
