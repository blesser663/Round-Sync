package ca.pkay.rcloneexplorer.Database.json

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.sync.hasFollowupCycle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
class DatabaseBackup(
    val tasks: List<Task>,
    @SerialName("trigger") val triggers: List<Trigger>,
    val filters: List<Filter>,
) {
    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(content: String): DatabaseBackup {
            // Older backups can carry extra top-level metadata. Keep row decoding strict.
            val root = Json.parseToJsonElement(content).jsonObject
            val backup =
                DatabaseBackup(
                    Json.decodeFromJsonElement(root.getValue("tasks")),
                    Json.decodeFromJsonElement(root.getValue("trigger")),
                    Json.decodeFromJsonElement(root.getValue("filters")),
                )
            validateReferences(backup.tasks, backup.filters)
            return backup
        }

        internal fun validateReferences(
            tasks: List<Task>,
            filters: List<Filter>,
        ) {
            val filterIds = filters.map { it.id }.toSet()
            val missingFilter =
                tasks.firstOrNull { task ->
                    val filterId = task.filterId
                    filterId != null && filterId !in filterIds
                }
            require(missingFilter == null) {
                "Task ${missingFilter?.id} references missing filter ${missingFilter?.filterId}"
            }
            require(!hasFollowupCycle(tasks)) {
                "Task follow-up references form a cycle"
            }
        }
    }
}
