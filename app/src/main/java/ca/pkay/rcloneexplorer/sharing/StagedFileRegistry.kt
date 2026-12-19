package ca.pkay.rcloneexplorer.sharing

import java.io.File

internal interface ShareStagedFileLedger {
    fun track(file: File)

    fun discard(file: File)
}

/**
 * Owns the current activity's staged-file claims. Paths are tracked before a
 * worker is enqueued so cancellation/finish only removes files this session
 * still owns, while queued files stay owned by their worker.
 */
internal class StagedFileRegistry(
    private val storage: ShareStagingStorage,
) : ShareStagedFileLedger {
    private val stagedLock = Any()
    private val stagedPaths = LinkedHashSet<String>()

    fun restore(paths: List<String>) {
        synchronized(stagedLock) {
            stagedPaths.clear()
            stagedPaths.addAll(paths)
        }
        paths.forEach { path -> storage.markActive(File(path)) }
    }

    fun markActive(paths: List<String>) {
        paths.forEach { path -> storage.markActive(File(path)) }
    }

    override fun track(file: File) {
        synchronized(stagedLock) { stagedPaths.add(file.absolutePath) }
        storage.markActive(file)
    }

    override fun discard(file: File) {
        synchronized(stagedLock) { stagedPaths.remove(file.absolutePath) }
        deleteStagedFile(file)
    }

    fun claim(path: String): Boolean = synchronized(stagedLock) { stagedPaths.remove(path) }

    fun discardUnqueued() {
        val files =
            synchronized(stagedLock) {
                val snapshot = stagedPaths.toList()
                stagedPaths.clear()
                snapshot
            }
        files.forEach { path -> deleteStagedFile(File(path)) }
    }

    private fun deleteStagedFile(file: File) {
        if (!storage.deleteOwned(file)) {
            storage.deleteLegacyStaged(file)
        }
        storage.markInactive(file)
    }
}
