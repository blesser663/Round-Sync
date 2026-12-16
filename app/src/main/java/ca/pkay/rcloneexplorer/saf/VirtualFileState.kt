package ca.pkay.rcloneexplorer.saf

import android.util.LruCache
import androidx.annotation.IntDef
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.util.FLog
import java.util.Collections
import java.util.HashMap

internal const val STICKY = 1
internal const val CACHED = 1 shl 1
internal const val SOURCE_ITEM = 1 shl 2
internal const val DESTINATION_ITEM = 1 shl 3
internal const val LOCAL_WRITING = 1 shl 4

private const val TAG = "VirtualContentProvider"

/**
 * Memory cache of virtual document nodes. Sticky nodes represent local changes that
 * are not yet visible remotely; cached nodes mirror remote metadata.
 */
internal class VirtualFileState {
    private val stickyMap = HashMap<String, VirtualFileNode>()
    private val fsCache = VirtualFileCache(500 * 1024)

    @Synchronized
    fun put(
        noRootId: String,
        item: ListItem,
        flags: Int,
    ) {
        if ((flags and STICKY) == 1) {
            FLog.v(TAG, "storing sticky: %s", noRootId)
            stickyMap[noRootId] = VirtualFileNode(item, flags)
        } else {
            FLog.v(TAG, "storing cached: %s", noRootId)
            fsCache.put(noRootId, item)
        }
    }

    @Synchronized
    fun get(noRootId: String): VirtualFileNode {
        FLog.v(TAG, "retrieving node: %s", noRootId)
        var node = stickyMap[noRootId]
        if (null == node) {
            node = VirtualFileNode(fsCache[noRootId], CACHED)
        }
        return node
    }

    @Synchronized
    fun remove(noRootId: String) {
        FLog.v(TAG, "removing node: %s", noRootId)
        stickyMap.remove(noRootId)
        fsCache.remove(noRootId)
    }

    @Synchronized
    fun removeCached(noRootId: String) {
        fsCache.remove(noRootId)
    }

    @Synchronized
    fun removeWithPrefix(prefix: String) {
        for (key in ArrayList(stickyMap.keys)) {
            if (key.startsWith(prefix)) {
                stickyMap.remove(key)
            }
        }
        for (key in fsCache.snapshot().keys) {
            if (key.startsWith(prefix)) {
                fsCache.remove(key)
            }
        }
    }

    @Synchronized
    fun keysWithPrefix(prefix: String): List<String> {
        val descendantPrefix = "$prefix/"
        val keys = HashSet<String>()
        keys.addAll(stickyMap.keys.filter { it == prefix || it.startsWith(descendantPrefix) })
        keys.addAll(fsCache.snapshot().keys.filter { it == prefix || it.startsWith(descendantPrefix) })
        return keys.toList()
    }

    @Synchronized
    fun search(searchTerm: String): Map<String, VirtualFileNode> {
        FLog.v(TAG, "searching: %s", searchTerm)
        val normalizedSearch = searchTerm.trim()
        val results = HashMap<String, VirtualFileNode>()
        for ((key, value) in stickyMap) {
            if (value.item?.name?.contains(normalizedSearch, ignoreCase = true) == true) {
                results[key] = value
            }
        }
        for ((key, value) in fsCache.snapshot()) {
            if (key in results) continue
            if (value.name?.contains(normalizedSearch, ignoreCase = true) == true) {
                results[key] = VirtualFileNode(value, CACHED)
            }
        }
        return results
    }

    @Synchronized
    fun getStickies(): Map<String, VirtualFileNode> = Collections.unmodifiableMap(HashMap(stickyMap))

    @Synchronized
    fun clearCache() {
        fsCache.evictAll()
    }
}

internal class VirtualFileNode {
    @IntDef(SOURCE_ITEM, DESTINATION_ITEM, STICKY, CACHED, flag = true)
    @Retention(AnnotationRetention.SOURCE)
    annotation class StateFlag

    // STICKY: retained marker for differences between remote and virtualized content.
    // CACHED: retrieved from a cached view and may no longer be accurate.
    // SOURCE_ITEM: source of a copy/move/rename; write-protected.
    // DESTINATION_ITEM: target of a copy/move/rename; write-protected.
    // LOCAL_WRITING: a local copy is currently open for writing.

    var item: ListItem?

    private var flags = 0

    constructor(item: ListItem?) {
        this.item = item
    }

    constructor(item: ListItem?, flags: Int) {
        this.item = item
        this.flags = flags
    }

    fun getFlags(): Int = flags

    fun setFlags(flags: Int) {
        this.flags = flags
    }
}

private class VirtualFileCache(
    maxSize: Int,
) : LruCache<String, ListItem>(maxSize) {
    /**
     * Returns a size value determined by averaging memory usage over 10K
     * fs entries. The goal here is not to be exactly right, rather than
     * achieving stable memory usage while being about right.
     *
     * The exact value heavily depends on path depth (and to a lesser
     * extend, file name and mime type length).
     */
    override fun sizeOf(
        key: String,
        value: ListItem,
    ): Int = 384
}
