package ca.pkay.rcloneexplorer.Items

class DirectoryObject internal constructor(private val now: () -> Long) {
    constructor() : this(System::currentTimeMillis)

    private data class Snapshot(val files: List<FileItem>, val savedAt: Long)

    private val cache = mutableMapOf<String?, Snapshot>()
    var currentPath: String? = null
        private set
    var directoryContent: MutableList<FileItem> = ArrayList()
        private set

    fun set(path: String?, content: List<FileItem>) {
        currentPath = path
        setContent(content)
    }

    fun setPath(path: String?) {
        currentPath = path
        directoryContent.clear()
    }

    fun setContent(content: List<FileItem>) {
        // Callers sort and edit the visible list independently of the cached copy.
        directoryContent = ArrayList(content)
        cache[currentPath] = Snapshot(ArrayList(content), now())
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

    private companion object {
        const val VALIDITY_MS = 5 * 60 * 1000L
    }
}
