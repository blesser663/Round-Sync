package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.sync.syncIdentity
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Last-resort record of a completed initial bisync whose SharedPreferences
 * marker and database transition both failed. It prevents the next run from
 * silently repeating destructive `--resync`; if the record is present but
 * repair still fails, recovery reports an explicit persistence failure.
 */
internal class InitializationRecoveryGuard(
    private val directory: File? = null,
) {
    internal enum class Match {
        MATCH,
        NO_MATCH,
        READ_ERROR,
    }

    fun remember(task: Task): Boolean {
        val fingerprint = fingerprint(task)
        pending[task.id] = fingerprint
        val dir = directory ?: return true
        return persist(dir, task.id, fingerprint)
    }

    fun matches(task: Task): Match {
        val fingerprint = fingerprint(task)
        val remembered = pending[task.id]
        if (remembered != null && remembered != fingerprint) {
            pending.remove(task.id, remembered)
        }
        return when {
            remembered == fingerprint -> {
                Match.MATCH
            }

            else -> {
                matchOnDisk(task.id, fingerprint)
            }
        }
    }

    private fun matchOnDisk(
        taskId: Long,
        fingerprint: String,
    ): Match {
        val dir = directory ?: return Match.NO_MATCH
        val marker = readMarker(dir, taskId)
        return when {
            marker.error -> {
                Match.READ_ERROR
            }

            marker.stored == fingerprint -> {
                Match.MATCH
            }

            else -> {
                if (marker.stored != null) forget(taskId)
                Match.NO_MATCH
            }
        }
    }

    private fun readMarker(
        dir: File,
        taskId: Long,
    ): MarkerRead {
        val file = fileFor(dir, taskId)
        return try {
            when {
                !file.exists() -> MarkerRead(stored = null, error = false)
                !file.isFile -> MarkerRead(stored = null, error = true)
                else -> MarkerRead(stored = file.readText(), error = false)
            }
        } catch (_: Exception) {
            MarkerRead(stored = null, error = true)
        }
    }

    private data class MarkerRead(
        val stored: String?,
        val error: Boolean,
    )

    fun forget(taskId: Long) {
        pending.remove(taskId)
        directory?.let { dir ->
            runCatching { fileFor(dir, taskId).delete() }
        }
    }

    private fun persist(
        dir: File,
        taskId: Long,
        fingerprint: String,
    ): Boolean {
        if (!dir.exists() && !dir.mkdirs()) return false
        return runCatching {
            val target = fileFor(dir, taskId)
            val temporary = File(dir, "$PREFIX$taskId.tmp")
            temporary.writeText(fingerprint)
            if (temporary.renameTo(target)) {
                target.isFile
            } else {
                // Keep any previously durable marker intact if replacement fails.
                temporary.delete()
                false
            }
        }.getOrDefault(false)
    }

    private fun fileFor(
        dir: File,
        taskId: Long,
    ): File = File(dir, "$PREFIX$taskId")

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
        const val PREFIX = "pending_initialization_"
        val pending = ConcurrentHashMap<Long, String>()
    }
}
