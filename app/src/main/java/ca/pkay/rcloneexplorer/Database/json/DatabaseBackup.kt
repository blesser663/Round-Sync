package ca.pkay.rcloneexplorer.Database.json

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
internal class DatabaseBackup(
    val tasks: List<Task>,
    @SerialName("trigger") val triggers: List<Trigger>,
    val filters: List<Filter>
) {
    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(content: String): DatabaseBackup {
            // Older backups can carry extra top-level metadata. Keep row decoding strict.
            val root = Json.parseToJsonElement(content).jsonObject
            return DatabaseBackup(
                Json.decodeFromJsonElement(root.getValue("tasks")),
                Json.decodeFromJsonElement(root.getValue("trigger")),
                Json.decodeFromJsonElement(root.getValue("filters"))
            )
        }
    }
}
