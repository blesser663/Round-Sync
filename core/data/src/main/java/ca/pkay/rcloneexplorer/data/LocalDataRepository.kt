package ca.pkay.rcloneexplorer.data

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.TaskFilterConfigurationGate
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.sync.TaskSyncIdentity
import ca.pkay.rcloneexplorer.sync.syncIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Snapshot of the task and trigger tables read inside one transaction. */
data class TriggerListSnapshot(
    val tasks: List<Task>,
    val triggers: List<Trigger>,
)

/** Testable boundary for local task, trigger and filter persistence. */
interface DataRepository {
    suspend fun allTasks(): List<Task>

    suspend fun getTask(id: Long): Task?

    suspend fun createTask(
        task: Task,
        withId: Boolean = false,
    ): Task

    suspend fun updateTask(task: Task)

    /**
     * Updates editor-owned fields while keeping the currently stored direction,
     * only when the stored synchronization identity still matches [task].
     * Returns the number of affected rows.
     *
     * This default is a non-atomic read-then-write fallback for simple
     * repository implementations; storage-backed repositories must override it
     * with an atomic conditional update.
     */
    suspend fun updateTaskPreservingDirection(task: Task): Int {
        val current = getTask(task.id)
        return if (current == null || current.syncIdentity() != task.syncIdentity()) {
            0
        } else {
            updateTask(
                task.duplicate().apply {
                    direction = current.direction
                },
            )
            1
        }
    }

    /**
     * Replaces all editor-owned fields including direction only when the stored
     * synchronization identity still matches [expectedIdentity] and the stored
     * direction matches [expectedDirection]. Returns the number of affected rows.
     *
     * This default is a non-atomic read-then-write fallback for simple
     * repository implementations; storage-backed repositories must override it
     * with an atomic conditional update.
     */
    suspend fun updateTaskIfIdentityCurrent(
        task: Task,
        expectedIdentity: TaskSyncIdentity,
        expectedDirection: Int,
    ): Int {
        val current = getTask(task.id)
        return if (current == null ||
            current.direction != expectedDirection ||
            current.syncIdentity() != expectedIdentity
        ) {
            0
        } else {
            updateTask(task)
            1
        }
    }

    /**
     * Uses the direction observed when [expectedIdentity] was captured, or
     * [task]'s direction for snapshots constructed without a task.
     */
    suspend fun updateTaskIfIdentityCurrent(
        task: Task,
        expectedIdentity: TaskSyncIdentity,
    ): Int =
        updateTaskIfIdentityCurrent(
            task,
            expectedIdentity,
            expectedIdentity.expectedDirectionOr(task.direction),
        )

    /**
     * Atomically changes only the direction when the stored row still has the
     * expected direction and synchronization identity of [expectedTask].
     * Returns the number of affected rows.
     */
    suspend fun updateTaskDirectionIfCurrent(
        expectedTask: Task,
        newDirection: Int,
    ): Int {
        val current = getTask(expectedTask.id)
        return if (current != null &&
            current.direction == expectedTask.direction &&
            current.syncIdentity() == expectedTask.syncIdentity()
        ) {
            updateTask(
                current.duplicate().apply {
                    direction = newDirection
                },
            )
            1
        } else {
            0
        }
    }

    /**
     * Legacy entry point. Callers without a task snapshot use the current row
     * identity before the atomic update.
     */
    suspend fun updateTaskDirectionIfCurrent(
        id: Long,
        expectedDirection: Int,
        newDirection: Int,
    ): Int {
        val current = getTask(id)
        return if (current == null || current.direction != expectedDirection) {
            0
        } else {
            updateTaskDirectionIfCurrent(current, newDirection)
        }
    }

    suspend fun deleteTask(id: Long): Int

    /**
     * Deletes the task and returns the triggers that were detached from it,
     * already stored disabled with the neutral target. Implementations backed by
     * the database perform this atomically so newer retargeting updates are not
     * mistaken for detached triggers.
     */
    suspend fun deleteTaskAndDetachTriggers(id: Long): List<Trigger> {
        val targeted = allTriggers().filter { it.triggerTarget == id }
        if (deleteTask(id) == 0) return emptyList()
        return targeted.mapNotNull { trigger ->
            val current = getTrigger(trigger.id) ?: return@mapNotNull null
            if (current.triggerTarget != id) return@mapNotNull null
            val detached =
                current.duplicate().apply {
                    isEnabled = false
                    triggerTarget = Trigger.TRIGGER_ID_DOESNTEXIST
                }
            if (updateTrigger(detached) == 0) {
                null
            } else {
                getTrigger(trigger.id)
            }
        }
    }

    suspend fun allTriggers(): List<Trigger>

    suspend fun getTrigger(id: Long): Trigger?

    suspend fun createTrigger(
        trigger: Trigger,
        withId: Boolean = false,
    ): Trigger

    /**
     * Atomically inserts a trigger only when its target task still exists.
     * Returns null without inserting if the target is missing. The default is a
     * read-then-write fallback for simple repositories; storage-backed
     * implementations perform the check and insert in one transaction.
     */
    suspend fun createTriggerIfTargetExists(
        trigger: Trigger,
        withId: Boolean = false,
    ): Trigger? {
        if (getTask(trigger.triggerTarget) == null) return null
        return createTrigger(trigger, withId)
    }

    suspend fun updateTrigger(trigger: Trigger): Int

    /**
     * Updates only the enabled field of the stored trigger, leaving newer target
     * and schedule fields untouched. When enabling, the current target task must
     * still exist or the trigger is stored disabled. Returns affected row count.
     */
    suspend fun setTriggerEnabled(
        id: Long,
        enabled: Boolean,
    ): Int {
        val current = getTrigger(id) ?: return 0
        val effectiveEnabled = enabled && getTask(current.triggerTarget) != null
        return updateTrigger(
            current.duplicate().apply {
                isEnabled = effectiveEnabled
            },
        )
    }

    /**
     * Updates only enabled when the stored trigger still has the same target and
     * configuration as [expected]. Returns affected row count.
     */
    suspend fun setTriggerEnabledIfUnchanged(
        expected: Trigger,
        enabled: Boolean,
    ): Int {
        val current = getTrigger(expected.id)
        return if (current == null || !current.sameEditableConfiguration(expected)) {
            0
        } else {
            setTriggerEnabled(expected.id, enabled)
        }
    }

    suspend fun deleteTrigger(id: Long): Int

    suspend fun allFilters(): List<Filter>

    suspend fun getFilter(id: Long): Filter?

    suspend fun createFilter(
        filter: Filter,
        withId: Boolean = false,
    ): Filter

    suspend fun updateFilter(filter: Filter): Int

    suspend fun deleteFilter(id: Long): Int

    suspend fun taskAndTriggerSnapshot(): Pair<Boolean, List<Trigger>>

    suspend fun triggerListSnapshot(): TriggerListSnapshot
}

/** Repository boundary for the local task, trigger and filter database. */
class LocalDataRepository(
    context: Context,
) : DataRepository {
    private val appContext = context.applicationContext
    private val database = DatabaseHandler(appContext)

    override suspend fun allTasks(): List<Task> = io { database.allTasks.toList() }

    override suspend fun getTask(id: Long): Task? = io { database.getTask(id) }

    override suspend fun createTask(
        task: Task,
        withId: Boolean,
    ): Task = mutate { database.createTask(task, withId) }

    override suspend fun updateTask(task: Task) = mutate { database.updateTask(task) }

    override suspend fun updateTaskPreservingDirection(task: Task): Int =
        mutate { database.updateTaskPreservingDirection(task) }

    override suspend fun updateTaskIfIdentityCurrent(
        task: Task,
        expectedIdentity: TaskSyncIdentity,
    ): Int = mutate { database.updateTaskIfIdentityCurrent(task, expectedIdentity) }

    override suspend fun updateTaskIfIdentityCurrent(
        task: Task,
        expectedIdentity: TaskSyncIdentity,
        expectedDirection: Int,
    ): Int = mutate { database.updateTaskIfIdentityCurrent(task, expectedIdentity, expectedDirection) }

    override suspend fun updateTaskDirectionIfCurrent(
        expectedTask: Task,
        newDirection: Int,
    ): Int = mutate { database.updateTaskDirectionIfCurrent(expectedTask, newDirection) }

    override suspend fun updateTaskDirectionIfCurrent(
        id: Long,
        expectedDirection: Int,
        newDirection: Int,
    ): Int = mutate { database.updateTaskDirectionIfCurrent(id, expectedDirection, newDirection) }

    override suspend fun deleteTask(id: Long): Int = mutate { database.deleteTask(id) }

    override suspend fun deleteTaskAndDetachTriggers(id: Long): List<Trigger> =
        mutate { database.deleteTaskAndDetachTriggers(id) }

    override suspend fun allTriggers(): List<Trigger> = io { database.allTrigger.toList() }

    override suspend fun getTrigger(id: Long): Trigger? = io { database.getTrigger(id) }

    override suspend fun createTrigger(
        trigger: Trigger,
        withId: Boolean,
    ): Trigger = io { database.createTrigger(trigger, withId) }

    override suspend fun createTriggerIfTargetExists(
        trigger: Trigger,
        withId: Boolean,
    ): Trigger? = io { database.createTriggerIfTargetExists(trigger, withId) }

    override suspend fun updateTrigger(trigger: Trigger): Int = io { database.updateTrigger(trigger) }

    override suspend fun setTriggerEnabled(
        id: Long,
        enabled: Boolean,
    ): Int = io { database.setTriggerEnabled(id, enabled) }

    override suspend fun setTriggerEnabledIfUnchanged(
        expected: Trigger,
        enabled: Boolean,
    ): Int = io { database.setTriggerEnabledIfUnchanged(expected, enabled) }

    override suspend fun deleteTrigger(id: Long): Int = io { database.deleteTrigger(id) }

    override suspend fun allFilters(): List<Filter> = io { database.allFilters.toList() }

    override suspend fun getFilter(id: Long): Filter? = io { database.getFilter(id) }

    override suspend fun createFilter(
        filter: Filter,
        withId: Boolean,
    ): Filter = mutate { database.createFilter(filter, withId) }

    override suspend fun updateFilter(filter: Filter): Int = mutate { database.updateFilter(filter) }

    override suspend fun deleteFilter(id: Long): Int = mutate { database.deleteFilter(id) }

    override suspend fun taskAndTriggerSnapshot(): Pair<Boolean, List<Trigger>> =
        io {
            val snapshot = database.triggerListSnapshot()
            snapshot.tasks.isNotEmpty() to snapshot.triggers
        }

    override suspend fun triggerListSnapshot(): TriggerListSnapshot = io { database.triggerListSnapshot() }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun <T> mutate(block: () -> T): T = TaskFilterConfigurationGate.withLock { io(block) }
}

private fun Trigger.sameEditableConfiguration(other: Trigger): Boolean =
    title == other.title &&
        triggerTarget == other.triggerTarget &&
        time == other.time &&
        type == other.type &&
        getWeekdays() == other.getWeekdays()
