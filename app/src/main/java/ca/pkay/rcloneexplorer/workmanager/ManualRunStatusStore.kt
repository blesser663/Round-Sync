package ca.pkay.rcloneexplorer.workmanager

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal enum class ManualRunPhase {
    QUEUED,
    RUNNING,
    TERMINAL,
}

internal enum class ManualRunOutcome {
    NONE,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    STALE_APPROVAL,
    ENQUEUE_FAILED,
}

internal data class ManualRunStatus(
    val requestId: String,
    val taskId: Long,
    val phase: ManualRunPhase,
    val outcome: ManualRunOutcome = ManualRunOutcome.NONE,
    val reason: String? = null,
    val changedFields: List<String> = emptyList(),
    val updatedAt: Long = 0L,
) {
    val needsReview: Boolean
        get() =
            isTerminal &&
                (
                    outcome == ManualRunOutcome.STALE_APPROVAL ||
                        (outcome == ManualRunOutcome.ENQUEUE_FAILED && reason != REPORTED_INLINE)
                )

    val isTerminal: Boolean
        get() = phase == ManualRunPhase.TERMINAL

    fun encode(): String =
        JSONObject()
            .put(KEY_REQUEST_ID, requestId)
            .put(KEY_TASK_ID, taskId)
            .put(KEY_PHASE, phase.name)
            .put(KEY_OUTCOME, outcome.name)
            .putNullableField(KEY_REASON, reason)
            .put(KEY_CHANGED_FIELDS, org.json.JSONArray(changedFields))
            .put(KEY_UPDATED_AT, updatedAt)
            .toString()

    companion object {
        const val REPORTED_INLINE = "REPORTED_INLINE"
        const val KEY_REQUEST_ID = "requestId"
        const val KEY_TASK_ID = "taskId"
        const val KEY_PHASE = "phase"
        const val KEY_OUTCOME = "outcome"
        const val KEY_REASON = "reason"
        const val KEY_CHANGED_FIELDS = "changedFields"
        const val KEY_UPDATED_AT = "updatedAt"

        @Suppress("TooGenericExceptionCaught", "SwallowedException")
        fun decode(raw: String?): ManualRunStatus? {
            if (raw.isNullOrBlank()) return null
            return try {
                val json = JSONObject(raw)
                val fields = mutableListOf<String>()
                json.optJSONArray(KEY_CHANGED_FIELDS)?.let { array ->
                    for (index in 0 until array.length()) {
                        fields += array.optString(index)
                    }
                }
                ManualRunStatus(
                    requestId = json.getString(KEY_REQUEST_ID),
                    taskId = json.getLong(KEY_TASK_ID),
                    phase = ManualRunPhase.valueOf(json.getString(KEY_PHASE)),
                    outcome = ManualRunOutcome.valueOf(json.optString(KEY_OUTCOME, ManualRunOutcome.NONE.name)),
                    reason = json.optString(KEY_REASON).takeIf { it.isNotEmpty() && !json.isNull(KEY_REASON) },
                    changedFields = fields,
                    updatedAt = json.optLong(KEY_UPDATED_AT),
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * Durable latest manual-run status per task. Persisted in private shared
 * preferences so it survives rotation, backgrounding and process recreation,
 * while [statuses] publishes updates for active UI collection.
 */
internal class ManualRunStatusStore private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val mutableStatuses = MutableStateFlow(loadAll())
    val statuses: StateFlow<Map<Long, ManualRunStatus>> = mutableStatuses.asStateFlow()

    fun get(taskId: Long): ManualRunStatus? = mutableStatuses.value[taskId]

    fun put(status: ManualRunStatus) {
        synchronized(lock) {
            val stamped = if (status.updatedAt > 0L) status else status.copy(updatedAt = System.currentTimeMillis())
            val updated = mutableStatuses.value + (stamped.taskId to stamped)
            commit(prefs.edit().putString(key(stamped.taskId), stamped.encode()))
            mutableStatuses.value = updated
        }
    }

    /**
     * Updates a request only while it is still the latest status for the task.
     * This prevents an older queued worker from overwriting a newer manual run
     * or resurrecting a status the user already dismissed.
     */
    fun updateIfCurrent(status: ManualRunStatus) {
        synchronized(lock) {
            val current = mutableStatuses.value[status.taskId]
            if (current != null && !current.isTerminal && current.requestId == status.requestId) {
                val stamped = status.copy(updatedAt = System.currentTimeMillis())
                val updated = mutableStatuses.value + (stamped.taskId to stamped)
                commit(prefs.edit().putString(key(stamped.taskId), stamped.encode()))
                mutableStatuses.value = updated
            }
        }
    }

    fun clearIfCurrent(
        taskId: Long,
        requestId: String,
    ) {
        synchronized(lock) {
            if (mutableStatuses.value[taskId]?.requestId != requestId) return
            commit(prefs.edit().remove(key(taskId)))
            mutableStatuses.value = mutableStatuses.value - taskId
        }
    }

    fun resetForTest() {
        synchronized(lock) {
            commit(prefs.edit().clear())
            mutableStatuses.value = emptyMap()
        }
    }

    private fun loadAll(): Map<Long, ManualRunStatus> {
        val result = linkedMapOf<Long, ManualRunStatus>()
        for ((key, value) in prefs.all) {
            if (key.startsWith(KEY_PREFIX) && value is String) {
                val status = ManualRunStatus.decode(value) ?: continue
                result[status.taskId] = status
            }
        }
        return result
    }

    private fun key(taskId: Long): String = "$KEY_PREFIX$taskId"

    // Recovery state must survive process recreation immediately, so persist
    // updates synchronously rather than leaving a pending background write.
    @SuppressLint("ApplySharedPref")
    private fun commit(editor: SharedPreferences.Editor) {
        editor.commit()
    }

    companion object {
        private const val PREFS_NAME = "manual_run_status"
        private const val KEY_PREFIX = "task_"

        @Volatile
        private var instance: ManualRunStatusStore? = null

        fun get(context: Context): ManualRunStatusStore {
            val appContext = context.applicationContext
            val existing = instance
            if (existing != null && existing.appContext === appContext) return existing
            return synchronized(this) {
                val current = instance
                if (current != null && current.appContext === appContext) {
                    current
                } else {
                    ManualRunStatusStore(appContext).also { instance = it }
                }
            }
        }

        fun resetForTest(context: Context) {
            get(context).resetForTest()
        }

        internal fun discardInstanceForTest() {
            synchronized(this) {
                instance = null
            }
        }
    }
}

private fun JSONObject.putNullableField(
    key: String,
    value: Any?,
): JSONObject = if (value == null) put(key, JSONObject.NULL) else put(key, value)
