package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.sync.TaskSyncIdentity
import ca.pkay.rcloneexplorer.sync.syncIdentity

class FakeDataRepository(
    val tasks: MutableList<Task> = mutableListOf(),
    val triggers: MutableList<Trigger> = mutableListOf(),
    val filters: MutableList<Filter> = mutableListOf(),
) : DataRepository {
    private var nextTaskId = (tasks.maxOfOrNull { it.id } ?: 0L) + 1
    private var nextTriggerId = (triggers.maxOfOrNull { it.id } ?: 0L) + 1
    private var nextFilterId = (filters.maxOfOrNull { it.id } ?: 0L) + 1

    override suspend fun allTasks(): List<Task> = tasks.toList()

    override suspend fun getTask(id: Long): Task? = tasks.find { it.id == id }

    override suspend fun createTask(
        task: Task,
        withId: Boolean,
    ): Task {
        val created = task.duplicate(newId = if (withId) task.id else nextTaskId++)
        tasks += created
        return created
    }

    override suspend fun updateTask(task: Task) {
        tasks.replaceAll { if (it.id == task.id) task else it }
    }

    override suspend fun updateTaskPreservingDirection(task: Task): Int {
        val index = tasks.indexOfFirst { it.id == task.id }
        if (index < 0 || tasks[index].syncIdentity() != task.syncIdentity()) return 0
        tasks[index] =
            task.duplicate().apply {
                direction = tasks[index].direction
            }
        return 1
    }

    override suspend fun updateTaskIfIdentityCurrent(
        task: Task,
        expectedIdentity: TaskSyncIdentity,
    ): Int =
        updateTaskIfIdentityCurrent(
            task,
            expectedIdentity,
            expectedIdentity.expectedDirectionOr(task.direction),
        )

    override suspend fun updateTaskIfIdentityCurrent(
        task: Task,
        expectedIdentity: TaskSyncIdentity,
        expectedDirection: Int,
    ): Int {
        val index =
            tasks.indexOfFirst {
                it.id == task.id &&
                    it.direction == expectedDirection &&
                    it.syncIdentity() == expectedIdentity
            }
        if (index < 0) return 0
        tasks[index] = task.duplicate()
        return 1
    }

    override suspend fun updateTaskDirectionIfCurrent(
        expectedTask: Task,
        newDirection: Int,
    ): Int {
        val index =
            tasks.indexOfFirst {
                it.id == expectedTask.id &&
                    it.direction == expectedTask.direction &&
                    it.syncIdentity() == expectedTask.syncIdentity()
            }
        if (index < 0) return 0
        tasks[index] =
            tasks[index].duplicate().apply {
                direction = newDirection
            }
        return 1
    }

    override suspend fun deleteTask(id: Long): Int {
        val removed = tasks.removeAll { it.id == id }
        return if (removed) 1 else 0
    }

    override suspend fun allTriggers(): List<Trigger> = triggers.toList()

    override suspend fun getTrigger(id: Long): Trigger? = triggers.find { it.id == id }

    override suspend fun createTrigger(
        trigger: Trigger,
        withId: Boolean,
    ): Trigger {
        val created = trigger.duplicate(newId = if (withId) trigger.id else nextTriggerId++)
        triggers += created
        return created
    }

    override suspend fun updateTrigger(trigger: Trigger) {
        triggers.replaceAll { if (it.id == trigger.id) trigger else it }
    }

    override suspend fun deleteTrigger(id: Long): Int {
        val removed = triggers.removeAll { it.id == id }
        return if (removed) 1 else 0
    }

    override suspend fun allFilters(): List<Filter> = filters.toList()

    override suspend fun getFilter(id: Long): Filter? = filters.find { it.id == id }

    override suspend fun createFilter(
        filter: Filter,
        withId: Boolean,
    ): Filter {
        val created = filter.duplicate(if (withId) filter.id else nextFilterId++)
        filters += created
        return created
    }

    override suspend fun updateFilter(filter: Filter): Int {
        val index = filters.indexOfFirst { it.id == filter.id }
        if (index < 0) return 0
        filters[index] = filter
        return 1
    }

    override suspend fun deleteFilter(id: Long): Int = 0

    override suspend fun taskAndTriggerSnapshot(): Pair<Boolean, List<Trigger>> =
        tasks.isNotEmpty() to triggers.toList()
}
