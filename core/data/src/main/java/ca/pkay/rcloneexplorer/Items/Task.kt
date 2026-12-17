@file:Suppress("PropertyName")

package ca.pkay.rcloneexplorer.Items

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames
import org.json.JSONObject

/**
 * Structured Explorer sync destination. [rootMode] selects the absolute filesystem
 * root (`remote:/...`) rather than the remote's home-relative root (`remote:...`).
 * The versioned value is carried only in transient Explorer sync tasks and is
 * never persisted to the task database.
 */
@Serializable
data class SyncRemoteTarget(
    val version: Int,
    val remoteName: String,
    val rootMode: Boolean,
    val relativeSegments: List<String>,
) {
    fun isValid(): Boolean =
        version == CURRENT_VERSION &&
            remoteName.isNotBlank() &&
            '/' !in remoteName &&
            relativeSegments.all { segment ->
                segment.isNotEmpty() && segment != "." && segment != ".." && '/' !in segment
            }

    companion object {
        const val CURRENT_VERSION = 1

        fun create(
            remoteName: String,
            rootMode: Boolean,
            relativeSegments: List<String>,
        ): SyncRemoteTarget =
            SyncRemoteTarget(
                version = CURRENT_VERSION,
                remoteName = remoteName,
                rootMode = rootMode,
                relativeSegments = relativeSegments,
            )

        /**
         * Converts a stored folder-picker path plus its explicitly recorded root mode
         * into a validated target. The picker keeps its legacy `/remote` root result;
         * when an explicit root mode is present, that marker means the root of the
         * chosen base rather than an absolute path.
         */
        fun fromStoredPath(
            remoteName: String,
            remotePath: String,
            rootMode: Boolean,
        ): SyncRemoteTarget? {
            val relative =
                if (remoteName.isBlank() || '/' in remoteName) {
                    null
                } else {
                    val canonical = "//$remoteName"
                    when {
                        remotePath == canonical || remotePath == "$canonical/" -> {
                            ""
                        }

                        remotePath.startsWith("$canonical/") -> {
                            remotePath.removePrefix("$canonical/").trimEnd('/')
                        }

                        remotePath.startsWith("//") -> {
                            null
                        }

                        remotePath.startsWith("/") -> {
                            val withoutTrailingSlash = remotePath.trimEnd('/')
                            if (remotePath == "/" || withoutTrailingSlash == "/$remoteName") {
                                ""
                            } else {
                                remotePath.removePrefix("/").trimEnd('/')
                            }
                        }

                        else -> {
                            remotePath.trimEnd('/')
                        }
                    }
                }
            return relative?.let { path ->
                val segments = path.split('/').filter { it.isNotEmpty() }
                create(remoteName, rootMode, segments).takeIf { it.isValid() }
            }
        }

        /**
         * Legacy picker tasks persisted only the path. On SFTP a leading slash
         * descendant could have come from either the login home or the filesystem
         * root, so those paths need a deliberate reselection. `/` itself and
         * relative paths are unambiguous.
         */
        fun legacySftpPathRequiresReselection(remotePath: String): Boolean =
            remotePath.startsWith("/") && remotePath != "/"
    }
}

@Serializable
data class Task(
    var id: Long,
) {
    // Alternatives are kept for backwards compatibility with old, manual parser
    @JsonNames("name")
    var title = ""
    var remoteId = ""
    var remoteType = 0
    var remotePath = ""
    var localPath = ""

    @JsonNames("syncDirection")
    var direction = 0
    var md5sum = TASK_MD5SUM_DEFAULT
    var wifionly = TASK_WIFIONLY_DEFAULT
    var filterId: Long? = null
    var deleteExcluded = false
    var onFailFollowup: Long? = null
    var onSuccessFollowup: Long? = null

    /**
     * Nullable so backups written before explicit SFTP root mode stay decodable as
     * legacy/unknown intent. New exports with explicit false/true root mode may still
     * be rejected by older strict backup readers (they have no ignoreUnknownKeys);
     * upgrading is required before importing such a backup. Newer readers decode old
     * backups without this field as null.
     */
    var remoteRootMode: Boolean? = null
    var syncTarget: SyncRemoteTarget? = null

    override fun toString(): String = "$title: $remoteId: $remoteType: $remotePath: $localPath: $direction"

    /** Full copy including body properties, which data-class copy() omits. */
    fun duplicate(newId: Long = id): Task =
        Task(newId).also {
            it.title = title
            it.remoteId = remoteId
            it.remoteType = remoteType
            it.remotePath = remotePath
            it.localPath = localPath
            it.direction = direction
            it.md5sum = md5sum
            it.wifionly = wifionly
            it.filterId = filterId
            it.deleteExcluded = deleteExcluded
            it.onFailFollowup = onFailFollowup
            it.onSuccessFollowup = onSuccessFollowup
            it.remoteRootMode = remoteRootMode
            it.syncTarget = syncTarget
        }

    companion object {
        var TABLE_NAME = "task_table"
        var COLUMN_NAME_ID = "task_id"
        var COLUMN_NAME_TITLE = "task_title"
        var COLUMN_NAME_REMOTE_ID = "task_remote_id"
        var COLUMN_NAME_REMOTE_TYPE = "task_remote_type"
        var COLUMN_NAME_REMOTE_PATH = "task_remote_path"
        var COLUMN_NAME_LOCAL_PATH = "task_local_path"
        var COLUMN_NAME_SYNC_DIRECTION = "task_direction"
        var COLUMN_NAME_MD5SUM = "task_use_md5sum"
        var COLUMN_NAME_WIFI_ONLY = "task_use_only_wifi"
        var COLUMN_NAME_FILTER_ID = "task_filter_id"
        var COLUMN_NAME_DELETE_EXCLUDED = "task_delete_excluded"
        var COLUMN_NAME_ONFAIL_FOLLOWUP = "task_onFailFollowupTask"
        var COLUMN_NAME_ONSUCCESS_FOLLOWUP = "task_onSuccessFollowupTask"
        var COLUMN_NAME_REMOTE_ROOT_MODE = "task_remote_root_mode"

        const val TASK_MD5SUM_DEFAULT = false
        const val TASK_WIFIONLY_DEFAULT = false

        fun fromString(json: String): Task = Json.decodeFromString(json)
    }

    fun asJSON(): JSONObject = JSONObject(Json.encodeToString(this))
}
