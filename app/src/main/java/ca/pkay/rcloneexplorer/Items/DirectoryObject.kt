package ca.pkay.rcloneexplorer.Items

/**
 * Holds the currently visible directory listing and a bounded, LRU cache of
 * recently visited directory snapshots.
 *
 * Snapshots expire after [VALIDITY_MS]. Expired entries are pruned when content
 * is written, and the cache keeps at most [DEFAULT_MAX_ENTRIES] paths by evicting
 * the least recently used entry. Reads touch the LRU order; [isPathInCache] does
 * not. Like the previous unbounded map, this class is not thread-safe and is
 * expected to be used from a single thread.
 */
class DirectoryObject internal constructor(
    private val maxEntries: Int,
    private val now: () -> Long,
) {
    constructor() : this(DEFAULT_MAX_ENTRIES, System::currentTimeMillis)

    internal constructor(now: () -> Long) : this(DEFAULT_MAX_ENTRIES, now)

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private data class Snapshot(
        val files: List<FileItem>,
        val savedAt: Long,
    )

    private val cache = LinkedHashMap<String?, Snapshot>(maxEntries, LOAD_FACTOR, true)
    var currentPath: String? = null
        private set
    var directoryContent: MutableList<FileItem> = ArrayList()
        private set

    fun set(
        path: String?,
        content: List<FileItem>,
    ) {
        currentPath = path
        setContent(content)
    }

    fun setPath(path: String?) {
        currentPath = path
        directoryContent.clear()
    }

    /**
     * Replaces the visible and cached content for [currentPath]. Pass
     * [refreshTimestamp] as `false` for sort-only updates: the cached snapshot
     * keeps its saved time and expired entries are not pruned, so stale listings
     * do not appear freshly fetched from the remote.
     */
    fun setContent(
        content: List<FileItem>,
        refreshTimestamp: Boolean = true,
    ) {
        if (!refreshTimestamp) {
            val snapshot = cache[currentPath]
            if (content === directoryContent) {
                if (snapshot != null) {
                    cache[currentPath] = Snapshot(ArrayList(content), snapshot.savedAt)
                }
            } else {
                val visible = ArrayList(content)
                directoryContent = visible
                if (snapshot != null) {
                    cache[currentPath] = Snapshot(ArrayList(visible), snapshot.savedAt)
                }
            }
            return
        }
        val timestamp = now()
        if (content === directoryContent) {
            // Callers often re-cache the visible list after sorting it in place.
            // Keep that list visible and only allocate the defensive cache copy.
            cache[currentPath] = Snapshot(ArrayList(content), timestamp)
        } else {
            // Callers sort and edit the visible list independently of the cached copy.
            val visible = ArrayList(content)
            directoryContent = visible
            cache[currentPath] = Snapshot(ArrayList(visible), timestamp)
        }
        maintainCache(timestamp)
    }

    fun restoreFromCache(path: String?) {
        currentPath = path
        directoryContent = ArrayList(cache.getValue(path).files)
    }

    fun clear() {
        currentPath = ""
        directoryContent.clear()
        cache.clear()
    }

    fun isDirectoryContentEmpty() = directoryContent.isEmpty()

    @JvmOverloads
    fun isContentValid(path: String? = currentPath): Boolean {
        // Uncached paths have no expiry. Callers check cache membership separately.
        val snapshot = cache[path] ?: return true
        return now() - snapshot.savedAt < VALIDITY_MS
    }

    fun isPathInCache(path: String?) = cache.containsKey(path)

    fun removePathFromCache(path: String?) {
        cache.remove(path)
    }

    private fun maintainCache(now: Long) {
        val iterator = cache.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value.savedAt >= VALIDITY_MS) {
                iterator.remove()
            }
        }
        while (cache.size > maxEntries) {
            val eldest = cache.entries.iterator().next()
            cache.remove(eldest.key)
        }
    }

    private companion object {
        const val VALIDITY_MS = 5 * 60 * 1000L
        const val DEFAULT_MAX_ENTRIES = 32
        const val LOAD_FACTOR = 0.75f
    }
}
