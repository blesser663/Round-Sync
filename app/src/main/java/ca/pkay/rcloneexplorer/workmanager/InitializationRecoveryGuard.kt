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
    fun remember(task: Task): Boolean {
        val fingerprint = fingerprint(task)
        pending[task.id] = fingerprint
        val dir = directory ?: return true
        return persist(dir, task.id, fingerprint)
    }

    fun matches(task: Task): Boolean {
        val fingerprint = fingerprint(task)
        val remembered = pending[task.id]
        if (remembered != null && remembered != fingerprint) {
            pending.remove(task.id, remembered)
        }
        val matchedInMemory = remembered == fingerprint
        val dir = directory
        val matchedOnDisk =
            if (!matchedInMemory && dir != null) {
                val file = fileFor(dir, task.id)
                val stored =
                    runCatching {
                        if (file.isFile) file.readText() else null
                    }.getOrElse {
                        return false
                    }
                if (stored != fingerprint && (stored != null || file.exists())) {
                    forget(task.id)
                }
                stored == fingerprint
            } else {
                false
            }
        return matchedInMemory || matchedOnDisk
    }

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
            if (!temporary.renameTo(target)) {
                target.delete()
                if (!temporary.renameTo(target)) {
                    temporary.delete()
                    false
                } else {
                    target.isFile
                }
            } else {
                target.isFile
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
