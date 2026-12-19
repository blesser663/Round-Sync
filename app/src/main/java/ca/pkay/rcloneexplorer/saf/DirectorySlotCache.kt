package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem

internal data class DirectoryInvalidation(
    val pendingUpdates: List<ProviderDirectoryLoader.Update>,
    val pendingWaiters: List<BlockingWaiter>,
)

internal data class DirectoryRemoval(
    val removedIds: List<String>,
    val pendingUpdates: List<ProviderDirectoryLoader.Update>,
    val pendingWaiters: List<BlockingWaiter>,
)

internal class DirectorySlot(
    val id: Long,
    val remoteName: String,
) {
    var version: Long = 0L
    var items: List<ListItem>? = null
    var loading: Boolean = false
    var error: ProviderDirectoryLoader.LoadError? = null
    val waiters = LinkedHashMap<Uri, Int>()
    val blockingWaiters = ArrayList<BlockingWaiter>()
    var lastAccess: Long = 0L

    fun addWaiter(uri: Uri) {
        waiters[uri] = (waiters[uri] ?: 0) + 1
    }

    fun removeWaiter(uri: Uri) {
        val count = waiters[uri]
        if (count != null) {
            if (count <= 1) {
                waiters.remove(uri)
            } else {
                waiters[uri] = count - 1
            }
        }
    }

    fun drainWaiters(): Set<Uri> {
        val drained = waiters.keys.toSet()
        waiters.clear()
        return drained
    }

    fun invalidateLoad(
        key: String,
        hadCachedItems: Boolean,
        pendingUpdates: MutableList<ProviderDirectoryLoader.Update>,
        pendingWaiters: MutableList<BlockingWaiter>,
    ) {
        version++
        if (loading) {
            loading = false
            collectWaiters(key, hadCachedItems, pendingUpdates, pendingWaiters)
        }
    }

    fun collectWaiters(
        key: String,
        hadCachedItems: Boolean,
        pendingUpdates: MutableList<ProviderDirectoryLoader.Update>,
        pendingWaiters: MutableList<BlockingWaiter>,
    ) {
        val drained = drainWaiters()
        pendingWaiters.addAll(blockingWaiters)
        blockingWaiters.clear()
        if (drained.isNotEmpty()) {
            pendingUpdates.add(
                ProviderDirectoryLoader.Update(
                    key = key,
                    notificationUris = drained,
                    changed = true,
                    error = null,
                    hadCachedItems = hadCachedItems,
                ),
            )
        }
    }

    fun collectItemIds(
        canonical: String,
        descendantPrefix: String,
        removedIds: MutableSet<String>,
    ) {
        for (item in items.orEmpty()) {
            val itemId = itemKey(remoteName, item) ?: continue
            if (itemId == canonical || itemId.startsWith(descendantPrefix)) {
                removedIds.add(itemId)
            }
        }
    }

    fun filterOutChild(
        canonical: String,
        remoteName: String,
    ): List<ListItem> =
        items.orEmpty().filterNot {
            itemKey(remoteName, it) == canonical ||
                it.name == DocumentIds.getChildName(canonical)
        }
}

/**
 * Owns directory-slot bookkeeping, waiter reference counts and LRU trimming.
 * All slot fields are guarded by [locked]; callbacks that must run while holding
 * the cache monitor are invoked from inside [locked] blocks by the loader.
 */
internal class DirectorySlotCache(
    private val state: VirtualFileState,
    private val limits: ProviderDirectoryLoader.CacheLimits,
) {
    private val lock = Any()
    private val slots = HashMap<String, DirectorySlot>()
    private var nextSlotId = 0L
    private var accessClock = 0L
    private var totalCachedItems = 0

    fun <T> locked(block: () -> T): T = synchronized(lock) { block() }

    fun slotForKeyLocked(key: String): DirectorySlot? = slots[key]

    fun slotForRequestLocked(request: ProviderDirectoryLoader.Request): DirectorySlot =
        slots[request.key]
            ?: DirectorySlot(++nextSlotId, request.remoteName).also { slots[request.key] = it }

    fun touchLocked(slot: DirectorySlot) {
        slot.lastAccess = ++accessClock
    }

    fun setSlotItemsLocked(
        slot: DirectorySlot,
        items: List<ListItem>?,
    ) {
        totalCachedItems -= slot.items?.size ?: 0
        slot.items = items
        totalCachedItems += items?.size ?: 0
    }

    fun trimLocked(protectedKey: String? = null) {
        while (slots.size > limits.maxSlots || totalCachedItems > limits.maxCachedItems) {
            val candidate =
                slots.entries
                    .asSequence()
                    .filter { it.key != protectedKey && !it.value.loading }
                    .minByOrNull { it.value.lastAccess }
                    ?: break
            val slot = candidate.value
            val cachedKeys = slot.items.orEmpty().mapNotNull { itemKey(slot.remoteName, it) }
            slots.remove(candidate.key)
            slot.version++
            slot.loading = false
            totalCachedItems -= slot.items?.size ?: 0
            slot.waiters.clear()
            slot.blockingWaiters.clear()
            for (key in cachedKeys) {
                state.removeCached(key)
            }
        }
    }

    fun findInReadySlot(
        parent: String,
        canonical: String,
        remoteName: String,
        childName: String,
        beforeStatePut: () -> Unit,
    ): ListItem? =
        locked {
            val slot = slots[parent]
            val readyItems = slot?.items
            if (slot != null && readyItems != null) {
                touchLocked(slot)
                val item =
                    readyItems.firstOrNull { itemKey(remoteName, it) == canonical }
                        ?: readyItems.firstOrNull { it.name == childName }
                if (item != null) {
                    beforeStatePut()
                    state.put(canonical, item, CACHED)
                    return@locked item
                }
            }
            null
        }

    fun updateParentSlotStickyLocked(
        canonical: String,
        item: ListItem,
    ): ProviderDirectoryLoader.Update? {
        val parent = parentKey(canonical)
        val slot = parent?.let { slots[it] }
        val oldItems = slot?.items
        return if (parent != null && slot != null && oldItems != null) {
            touchLocked(slot)
            val childName = item.name ?: DocumentIds.getChildName(canonical)
            val updated = oldItems.toMutableList()
            val existingIndex =
                updated.indexOfFirst {
                    itemKey(slot.remoteName, it) == canonical || it.name == childName
                }
            if (existingIndex >= 0) {
                updated[existingIndex] = item
            } else {
                updated.add(item)
            }
            if (contentChanged(oldItems, updated)) {
                setSlotItemsLocked(slot, updated)
                val waiters = slot.drainWaiters()
                if (waiters.isEmpty()) {
                    null
                } else {
                    ProviderDirectoryLoader.Update(
                        key = parent,
                        notificationUris = waiters,
                        changed = true,
                        error = null,
                        hadCachedItems = true,
                    )
                }
            } else {
                null
            }
        } else {
            null
        }
    }

    fun removeTree(canonical: String): DirectoryRemoval {
        val remoteName = DocumentIds.getRemoteName(canonical)
        val parentKey = parentKey(canonical)
        val descendantPrefix = "$canonical/"
        val removedIds = HashSet<String>()
        removedIds.add(canonical)
        val pendingUpdates = ArrayList<ProviderDirectoryLoader.Update>()
        val pendingWaiters = ArrayList<BlockingWaiter>()
        locked {
            if (parentKey != null) {
                val slot = slots[parentKey]
                if (slot != null) {
                    touchLocked(slot)
                    val oldItems = slot.items
                    if (oldItems != null) {
                        val filtered = slot.filterOutChild(canonical, remoteName)
                        if (filtered.size != oldItems.size) {
                            setSlotItemsLocked(slot, filtered)
                        }
                    }
                    slot.invalidateLoad(parentKey, oldItems != null, pendingUpdates, pendingWaiters)
                }
            }
            val iterator = slots.keys.iterator()
            while (iterator.hasNext()) {
                val key = iterator.next()
                if (key == canonical || key.startsWith(descendantPrefix)) {
                    removedIds.add(key)
                    val slot = slots[key]!!
                    slot.collectItemIds(canonical, descendantPrefix, removedIds)
                    iterator.remove()
                    slot.version++
                    slot.loading = false
                    totalCachedItems -= slot.items?.size ?: 0
                    slot.collectWaiters(key, slot.items != null, pendingUpdates, pendingWaiters)
                }
            }
            removedIds.addAll(state.keysWithPrefix(canonical))
            state.remove(canonical)
            state.removeWithPrefix(descendantPrefix)
            trimLocked()
        }
        return DirectoryRemoval(
            removedIds = removedIds.sorted(),
            pendingUpdates = pendingUpdates,
            pendingWaiters = pendingWaiters,
        )
    }

    fun clearCache(): DirectoryInvalidation {
        val pendingUpdates = ArrayList<ProviderDirectoryLoader.Update>()
        val pendingWaiters = ArrayList<BlockingWaiter>()
        locked {
            for ((key, slot) in slots) {
                slot.version++
                slot.loading = false
                totalCachedItems -= slot.items?.size ?: 0
                slot.collectWaiters(key, slot.items != null, pendingUpdates, pendingWaiters)
            }
            slots.clear()
            totalCachedItems = 0
            state.clearCache()
        }
        return DirectoryInvalidation(pendingUpdates, pendingWaiters)
    }
}
