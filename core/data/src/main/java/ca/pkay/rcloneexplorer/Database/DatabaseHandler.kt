package ca.pkay.rcloneexplorer.Database

import android.content.Context
import ca.pkay.rcloneexplorer.Database.dao.FilterDao
import ca.pkay.rcloneexplorer.Database.dao.TaskDao
import ca.pkay.rcloneexplorer.Database.dao.TriggerDao
import ca.pkay.rcloneexplorer.Database.entity.FilterEntity
import ca.pkay.rcloneexplorer.Database.entity.TaskEntity
import ca.pkay.rcloneexplorer.Database.entity.TriggerEntity
import ca.pkay.rcloneexplorer.Database.json.DatabaseBackup
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.TriggerListSnapshot
import ca.pkay.rcloneexplorer.sync.TaskSyncIdentity
import ca.pkay.rcloneexplorer.sync.hasFollowupCycleFrom
import ca.pkay.rcloneexplorer.sync.syncIdentity
import java.io.Closeable

/**
 * Compatibility facade over the Room database. Callers can keep using the
 * existing synchronous API while queries are migrated incrementally.
 */
class DatabaseHandler(
    context: Context?,
) : Closeable {
    private val database = AppDatabase.getInstance(requireNotNull(context))
    private val taskDao: TaskDao = database.taskDao()
    private val triggerDao: TriggerDao = database.triggerDao()
    private val filterDao: FilterDao = database.filterDao()

    val allTasks: List<Task>
        get() = taskDao.all().map(::taskFromEntity)

    fun getTask(id: Long): Task? = taskDao.get(id)?.let(::taskFromEntity)

    fun createTask(
        taskToStore: Task,
        withId: Boolean = false,
    ): Task {
        var newRowId = 0L
        database.runInTransaction {
            newRowId = taskDao.insert(taskToEntity(taskToStore, if (withId) taskToStore.id else 0L))
            validateFollowupGraph(newRowId)
        }
        taskToStore.id = newRowId
        return taskToStore
    }

    fun updateTask(taskToUpdate: Task) {
        database.runInTransaction {
            taskDao.update(taskToEntity(taskToUpdate, taskToUpdate.id))
            validateFollowupGraph(taskToUpdate.id)
        }
    }

    fun updateTaskPreservingDirection(taskToUpdate: Task): Int {
        var updated = 0
        database.runInTransaction {
            updated =
                taskDao.updatePreservingDirection(
                    id = taskToUpdate.id,
                    title = taskToUpdate.title,
                    remoteId = taskToUpdate.remoteId,
                    remoteType = taskToUpdate.remoteType,
                    remotePath = taskToUpdate.remotePath,
                    remoteRootMode = intFromNullableBoolean(taskToUpdate.remoteRootMode),
                    localPath = taskToUpdate.localPath,
                    md5sum = intFromBoolean(taskToUpdate.md5sum),
                    wifiOnly = intFromBoolean(taskToUpdate.wifionly),
                    filterId = taskToUpdate.filterId,
                    deleteExcluded = intFromBoolean(taskToUpdate.deleteExcluded),
                    onFailFollowup = taskToUpdate.onFailFollowup,
                    onSuccessFollowup = taskToUpdate.onSuccessFollowup,
                )
            if (updated > 0) {
                validateFollowupGraph(taskToUpdate.id)
            }
        }
        return updated
    }

    fun updateTaskIfIdentityCurrent(
        taskToUpdate: Task,
        expectedIdentity: TaskSyncIdentity,
    ): Int =
        updateTaskIfIdentityCurrent(
            taskToUpdate,
            expectedIdentity,
            expectedIdentity.expectedDirectionOr(taskToUpdate.direction),
        )

    fun updateTaskIfIdentityCurrent(
        taskToUpdate: Task,
        expectedIdentity: TaskSyncIdentity,
        expectedDirection: Int,
    ): Int {
        var updated = 0
        database.runInTransaction {
            updated =
                taskDao.updateIfIdentityCurrent(
                    id = taskToUpdate.id,
                    title = taskToUpdate.title,
                    remoteId = taskToUpdate.remoteId,
                    remoteType = taskToUpdate.remoteType,
                    remotePath = taskToUpdate.remotePath,
                    remoteRootMode = intFromNullableBoolean(taskToUpdate.remoteRootMode),
                    localPath = taskToUpdate.localPath,
                    direction = taskToUpdate.direction,
                    md5sum = intFromBoolean(taskToUpdate.md5sum),
                    wifiOnly = intFromBoolean(taskToUpdate.wifionly),
                    filterId = taskToUpdate.filterId,
                    deleteExcluded = intFromBoolean(taskToUpdate.deleteExcluded),
                    onFailFollowup = taskToUpdate.onFailFollowup,
                    onSuccessFollowup = taskToUpdate.onSuccessFollowup,
                    expectedDirection = expectedDirection,
                    expectedRemoteId = expectedIdentity.remoteId,
                    expectedRemoteType = expectedIdentity.remoteType,
                    expectedRemotePath = expectedIdentity.remotePath,
                    expectedRemoteRootMode = intFromNullableBoolean(expectedIdentity.remoteRootMode),
                    expectedLocalPath = expectedIdentity.localPath,
                    expectedMd5sum = intFromBoolean(expectedIdentity.md5sum),
                    expectedFilterId = expectedIdentity.filterId,
                    expectedDeleteExcluded = intFromBoolean(expectedIdentity.deleteExcluded),
                )
            if (updated > 0) {
                validateFollowupGraph(taskToUpdate.id)
            }
        }
        return updated
    }

    fun updateTaskDirectionIfCurrent(
        expectedTask: Task,
        newDirection: Int,
    ): Int {
        val identity = expectedTask.syncIdentity()
        return taskDao.updateDirectionIfCurrent(
            id = expectedTask.id,
            expectedDirection = expectedTask.direction,
            newDirection = newDirection,
            expectedRemoteId = identity.remoteId,
            expectedRemoteType = identity.remoteType,
            expectedRemotePath = identity.remotePath,
            expectedRemoteRootMode = intFromNullableBoolean(identity.remoteRootMode),
            expectedLocalPath = identity.localPath,
            expectedMd5sum = intFromBoolean(identity.md5sum),
            expectedFilterId = identity.filterId,
            expectedDeleteExcluded = intFromBoolean(identity.deleteExcluded),
        )
    }

    fun updateTaskDirectionIfCurrent(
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

    fun deleteTask(id: Long): Int = deleteTaskWithDetachedTriggers(id).first

    /** Atomically deletes a task and returns only the triggers that were detached. */
    fun deleteTaskAndDetachTriggers(id: Long): List<Trigger> = deleteTaskWithDetachedTriggers(id).second

    private fun deleteTaskWithDetachedTriggers(id: Long): Pair<Int, List<Trigger>> {
        var deleted = 0
        var detached = emptyList<Trigger>()
        database.runInTransaction {
            val targetedIds =
                triggerDao
                    .all()
                    .filter { it.target == id }
                    .map { it.id }
                    .toSet()
            deleted = taskDao.delete(id)
            if (deleted > 0) {
                taskDao.clearIncomingFollowups(id)
                if (targetedIds.isNotEmpty()) {
                    triggerDao.detachFromTarget(id, Trigger.TRIGGER_ID_DOESNTEXIST)
                    detached =
                        triggerDao
                            .all()
                            .filter { it.id in targetedIds }
                            .map(::triggerFromEntity)
                }
            }
        }
        return deleted to detached
    }

    val allTrigger: List<Trigger>
        get() = triggerDao.all().map(::triggerFromEntity)

    fun getTrigger(id: Long): Trigger? = triggerDao.get(id)?.let(::triggerFromEntity)

    fun createTrigger(
        triggerToStore: Trigger,
        withId: Boolean = false,
    ): Trigger {
        var newRowId = 0L
        var committed = triggerToStore
        database.runInTransaction {
            val effective =
                if (triggerToStore.isEnabled && !targetExists(triggerToStore.triggerTarget)) {
                    triggerToStore.duplicate().apply { isEnabled = false }
                } else {
                    triggerToStore
                }
            newRowId = triggerDao.insert(triggerToEntity(effective, if (withId) effective.id else 0L))
            committed = effective
        }
        triggerToStore.id = newRowId
        committed.id = newRowId
        return committed
    }

    /**
     * Atomically inserts a trigger only when its target task exists. Returns null
     * without inserting when the target disappeared or was never valid.
     */
    fun createTriggerIfTargetExists(
        triggerToStore: Trigger,
        withId: Boolean = false,
    ): Trigger? {
        var created: Trigger? = null
        database.runInTransaction {
            if (!targetExists(triggerToStore.triggerTarget)) return@runInTransaction
            val rowId =
                triggerDao.insert(triggerToEntity(triggerToStore, if (withId) triggerToStore.id else 0L))
            triggerToStore.id = rowId
            created = triggerToStore
        }
        return created
    }

    fun updateTrigger(triggerToUpdate: Trigger): Int {
        var updated = 0
        database.runInTransaction {
            val effective =
                if (triggerToUpdate.isEnabled && !targetExists(triggerToUpdate.triggerTarget)) {
                    triggerToUpdate.duplicate().apply { isEnabled = false }
                } else {
                    triggerToUpdate
                }
            updated = triggerDao.update(triggerToEntity(effective, effective.id))
        }
        return updated
    }

    fun setTriggerEnabled(
        id: Long,
        enabled: Boolean,
    ): Int {
        var updated = 0
        database.runInTransaction {
            val current = triggerDao.get(id) ?: return@runInTransaction
            val effectiveEnabled = enabled && targetExists(current.target)
            updated = triggerDao.updateEnabled(id, intFromBoolean(effectiveEnabled))
        }
        return updated
    }

    fun setTriggerEnabledIfUnchanged(
        expected: Trigger,
        enabled: Boolean,
    ): Int {
        var updated = 0
        database.runInTransaction {
            val current = triggerDao.get(expected.id) ?: return@runInTransaction
            if (!triggerFromEntity(current).sameEditableConfiguration(expected)) {
                return@runInTransaction
            }
            val effectiveEnabled = enabled && targetExists(current.target)
            updated = triggerDao.updateEnabled(expected.id, intFromBoolean(effectiveEnabled))
        }
        return updated
    }

    fun triggerListSnapshot(): TriggerListSnapshot {
        lateinit var snapshot: TriggerListSnapshot
        database.runInTransaction {
            snapshot =
                TriggerListSnapshot(
                    tasks = allTasks,
                    triggers = allTrigger,
                )
        }
        return snapshot
    }

    fun deleteTrigger(id: Long): Int = triggerDao.delete(id)

    val allFilters: List<Filter>
        get() = filterDao.all().map(::filterFromEntity)

    fun getFilter(id: Long): Filter? = filterDao.get(id)?.let(::filterFromEntity)

    fun createFilter(
        filterToStore: Filter,
        withId: Boolean = false,
    ): Filter {
        val newRowId = filterDao.insert(filterToEntity(filterToStore, if (withId) filterToStore.id else 0L))
        filterToStore.id = newRowId
        return filterToStore
    }

    fun updateFilter(filterToUpdate: Filter): Int {
        var updated = 0
        database.runInTransaction {
            val previous = filterDao.get(filterToUpdate.id)
            updated = filterDao.update(filterToEntity(filterToUpdate, filterToUpdate.id))
            val previousRules =
                previous?.let { entity ->
                    Filter(entity.id).apply { setFiltersRaw(entity.filters ?: "") }.ruleSignature()
                }
            val rulesChanged =
                previous != null && previousRules != filterToUpdate.ruleSignature()
            if (updated > 0 && rulesChanged) {
                taskDao.resetDirectionForFilter(
                    filterId = filterToUpdate.id,
                    fromDirection = SYNC_BIDIRECTIONAL,
                    newDirection = SYNC_BIDIRECTIONAL_INITIAL,
                )
            }
        }
        return updated
    }

    fun deleteFilter(id: Long): Int {
        var deleted = 0
        database.runInTransaction {
            // Filter deletion must not broaden tasks through ON DELETE SET NULL.
            deleted =
                if (taskDao.countByFilterId(id) > 0) {
                    0
                } else {
                    filterDao.delete(id)
                }
        }
        return deleted
    }

    /**
     * Reads tasks, triggers and filters inside one database transaction so the
     * exported backup always represents a single committed state.
     */
    internal fun createBackupSnapshot(afterTasksRead: () -> Unit = {}): DatabaseBackup {
        var snapshot: DatabaseBackup? = null
        database.runInTransaction {
            val tasks = allTasks
            afterTasksRead()
            snapshot =
                DatabaseBackup(
                    tasks = tasks,
                    triggers = allTrigger,
                    filters = allFilters,
                )
        }
        return requireNotNull(snapshot)
    }

    internal fun replaceFromBackup(
        tasks: List<Task>,
        triggers: List<Trigger>,
        filters: List<Filter>,
    ) {
        DatabaseBackup.validateReferences(tasks, filters)
        val taskIds = tasks.map { it.id }.toSet()
        database.runInTransaction {
            triggerDao.clear()
            taskDao.clear()
            filterDao.clear()
            filters.forEach { filterDao.insert(filterToEntity(it, it.id)) }
            tasks.forEach { task ->
                // Followup references are kept verbatim so a partial/legacy backup
                // does not lose configured references; cycles are rejected above and
                // dangling targets are kept unresolved by reserving their ids below.
                taskDao.insert(taskToEntity(task, task.id))
            }
            triggers.forEach { trigger ->
                val restored =
                    if (trigger.triggerTarget in taskIds) {
                        trigger
                    } else {
                        trigger.duplicate().apply { isEnabled = false }
                    }
                triggerDao.insert(triggerToEntity(restored, restored.id))
            }
            reserveDanglingTaskIds(tasks, triggers, taskIds)
        }
    }

    /**
     * Legacy backups can reference missing task ids. Because task ids use
     * AUTOINCREMENT, advancing the sequence past every missing reference prevents
     * a later unrelated task from receiving one of those ids.
     */
    private fun reserveDanglingTaskIds(
        tasks: List<Task>,
        triggers: List<Trigger>,
        taskIds: Set<Long>,
    ) {
        val referencedIds =
            buildList {
                tasks.forEach { task ->
                    task.onFailFollowup?.let(::add)
                    task.onSuccessFollowup?.let(::add)
                }
                triggers.forEach { add(it.triggerTarget) }
            }
        val highestMissing =
            referencedIds
                .filter { it > 0 && it !in taskIds }
                .maxOrNull()
                ?: return
        val writable = database.openHelper.writableDatabase
        writable.execSQL(
            "INSERT INTO sqlite_sequence (name, seq) SELECT 'task_table', ? " +
                "WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'task_table')",
            arrayOf<Any>(highestMissing),
        )
        writable.execSQL(
            "UPDATE sqlite_sequence SET seq = MAX(seq, ?) WHERE name = 'task_table'",
            arrayOf<Any>(highestMissing),
        )
    }

    /** The Room instance is process-wide, so closing a facade must not close it. */
    override fun close() = Unit

    private fun targetExists(target: Long?): Boolean = target != null && target != 0L && taskDao.get(target) != null

    private fun validateFollowupGraph(taskId: Long) {
        val tasks = taskDao.all().map(::taskFromEntity)
        require(!hasFollowupCycleFrom(tasks, taskId)) {
            "Task $taskId follow-up references form a cycle"
        }
    }

    private fun taskFromEntity(entity: TaskEntity): Task {
        val task = Task(entity.id)
        task.title = entity.title ?: ""
        task.remoteId = entity.remoteId ?: ""
        task.remoteType = entity.remoteType ?: 0
        task.remotePath = entity.remotePath ?: ""
        task.localPath = entity.localPath ?: ""
        task.direction = entity.direction ?: 0
        task.md5sum = booleanFromInt(entity.md5sum)
        task.wifionly = booleanFromInt(entity.wifiOnly)
        task.filterId = entity.filterId
        task.deleteExcluded = booleanFromInt(entity.deleteExcluded)
        task.onFailFollowup = entity.onFailFollowup
        task.onSuccessFollowup = entity.onSuccessFollowup
        task.remoteRootMode = nullableBooleanFromInt(entity.remoteRootMode)
        return task
    }

    private fun taskToEntity(
        task: Task,
        id: Long,
    ) = TaskEntity(
        id = id,
        title = task.title,
        remoteId = task.remoteId,
        remoteType = task.remoteType,
        remotePath = task.remotePath,
        localPath = task.localPath,
        direction = task.direction,
        md5sum = intFromBoolean(task.md5sum),
        wifiOnly = intFromBoolean(task.wifionly),
        filterId = task.filterId,
        deleteExcluded = intFromBoolean(task.deleteExcluded),
        onFailFollowup = task.onFailFollowup,
        onSuccessFollowup = task.onSuccessFollowup,
        remoteRootMode = intFromNullableBoolean(task.remoteRootMode),
    )

    private fun triggerFromEntity(entity: TriggerEntity): Trigger {
        val trigger = Trigger(entity.id)
        trigger.title = entity.title ?: ""
        trigger.isEnabled = booleanFromInt(entity.enabled)
        trigger.time = entity.time ?: 0
        trigger.setWeekdays((entity.weekdays ?: 0).toByte())
        trigger.triggerTarget = entity.target ?: 0L
        trigger.type = entity.type ?: Trigger.TRIGGER_TYPE_SCHEDULE
        return trigger
    }

    private fun triggerToEntity(
        trigger: Trigger,
        id: Long,
        target: Long? = trigger.triggerTarget,
    ) = TriggerEntity(
        id = id,
        title = trigger.title,
        enabled = intFromBoolean(trigger.isEnabled),
        time = trigger.time,
        weekdays = trigger.getWeekdays(),
        target = target,
        type = trigger.type,
    )

    private fun filterFromEntity(entity: FilterEntity): Filter {
        val filter = Filter(entity.id)
        filter.title = entity.title ?: ""
        filter.setFiltersRaw(entity.filters ?: "")
        return filter
    }

    private fun filterToEntity(
        filter: Filter,
        id: Long,
    ) = FilterEntity(
        id = id,
        title = filter.title,
        filters = filter.getFiltersRaw(),
    )

    private fun booleanFromInt(value: Int?): Boolean = value != null && value != 0

    private fun nullableBooleanFromInt(value: Int?): Boolean? = value?.let { it != 0 }

    private fun intFromBoolean(value: Boolean): Int = if (value) 1 else 0

    private fun intFromNullableBoolean(value: Boolean?): Int? = value?.let { if (it) 1 else 0 }

    private fun Trigger.sameEditableConfiguration(other: Trigger): Boolean =
        title == other.title &&
            triggerTarget == other.triggerTarget &&
            time == other.time &&
            type == other.type &&
            getWeekdays() == other.getWeekdays()

    private fun Filter.ruleSignature(): List<Pair<Int, String>> =
        getFilters().map { entry -> entry.filterType to entry.filter }

    private companion object {
        // Mirrors SyncDirectionObject in the app module without depending on it.
        const val SYNC_BIDIRECTIONAL = 6
        const val SYNC_BIDIRECTIONAL_INITIAL = 5
    }
}
