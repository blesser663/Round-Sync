package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.Items.RemoteItem
import java.io.File
import java.util.ArrayList
import java.util.HashSet
import java.util.concurrent.ConcurrentHashMap

/** Caches rclone remotes and reloads them only when the config file changes. */
internal class ProviderRemoteCatalog(
    private val configFile: File,
    private val loadRemotes: () -> List<RemoteItem>,
) {
    private val remoteMap = ConcurrentHashMap<String, RemoteItem>()

    @Volatile
    private var configModifiedTimestamp = 0L

    @Volatile
    private var lastConfigExists = false

    @Volatile
    var isInitialized: Boolean = false
        private set

    @Volatile
    var generation: Long = 0L
        private set

    fun remotes(): Map<String, RemoteItem> = remoteMap

    fun keysSnapshot(): Set<String> = HashSet(remoteMap.keys)

    fun find(name: String): RemoteItem? = remoteMap[name]

    fun require(name: String): RemoteItem =
        remoteMap[name] ?: throw IllegalArgumentException("Remote $name does not exist")

    /**
     * Reloads the catalog when the config file timestamp or existence changes.
     * Returns true when the set of visible remote names changed.
     */
    @Synchronized
    fun reloadIfRequired(): Boolean {
        val file = configFile
        synchronized(file) {
            val exists = file.exists()
            val lastModified = if (exists) file.lastModified() else 0L
            if (isInitialized && exists == lastConfigExists && lastModified == configModifiedTimestamp) {
                return false
            }
            val previousKeys = keysSnapshot()
            val loaded = loadRemotes()
            configModifiedTimestamp = lastModified
            lastConfigExists = exists
            val currentNames = ArrayList<String>()
            for (remoteItem in loaded) {
                if (RemoteItem.SAFW == remoteItem.type || RemoteItem.LOCAL == remoteItem.type) {
                    continue
                }
                remoteMap[remoteItem.name] = remoteItem
                currentNames.add(remoteItem.name)
            }
            for (remote in HashSet(remoteMap.keys)) {
                if (!currentNames.contains(remote)) {
                    remoteMap.remove(remote)
                }
            }
            isInitialized = true
            generation++
            return previousKeys != keysSnapshot()
        }
    }
}
