package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Cache-first directory listing coordinator.
 *
 * Queries never block on rcd: cached entries are returned immediately while a single
 * background refresh is scheduled per directory. Cache misses return Loading and notify
 * registered cursor URIs once the background listing completes.
 */
@Suppress("TooManyFunctions")
internal class ProviderDirectoryLoader(
    private val gateway: ProviderRcdGateway,
    private val state: VirtualFileState,
    private val scope: CoroutineScope,
    private val onUpdate: (Update) -> Unit,
) {
    data class Request(
        val key: String,
        val remoteName: String,
        val path: String,
        val notificationUri: Uri,
    )

    data class Update(
        val key: String,
        val notificationUris: Set<Uri>,
        val changed: Boolean,
        val error: LoadError?,
        val hadCachedItems: Boolean,
    )

    sealed interface LoadError {
        data object ServiceUnavailable : LoadError

        data object NullContent : LoadError

        data class Rcd(
            val message: String?,
        ) : LoadError

        data class Unexpected(
            val message: String?,
        ) : LoadError
    }

    sealed interface Snapshot {
        data class Ready(
            val items: List<ListItem>,
        ) : Snapshot

        data object Loading : Snapshot

        data class Failed(
            val error: LoadError,
        ) : Snapshot
    }

    private class Slot(
        val id: Long,
    ) {
        var items: List<ListItem>? = null
        var loading: Boolean = false
        var error: LoadError? = null
        val waiters = LinkedHashSet<Uri>()
    }

    private class DirectoryLoadException(
        val error: LoadError,
        cause: Throwable? = null,
    ) : RuntimeException(error.toString(), cause)

    private data class ItemSignature(
        val path: String?,
        val name: String?,
        val mimeType: String?,
        val size: Long,
        val lastModified: Long,
        val isDir: Boolean,
    )

    private val lock = Any()
    private val slots = HashMap<String, Slot>()
    private var nextSlotId = 0L

    fun query(request: Request): Snapshot {
        var requestToLoad: Request? = null
        var slotId = 0L
        val snapshot: Snapshot
        synchronized(lock) {
            val slot = slots[request.key] ?: Slot(++nextSlotId).also { slots[request.key] = it }
            slot.waiters.add(request.notificationUri)
            val cached = slot.items
            snapshot =
                if (cached != null) {
                    if (!slot.loading) {
                        slot.loading = true
                        requestToLoad = request
                        slotId = slot.id
                    }
                    Snapshot.Ready(cached)
                } else if (slot.loading) {
                    Snapshot.Loading
                } else if (slot.error != null) {
                    val failure = slot.error!!
                    slot.error = null
                    Snapshot.Failed(failure)
                } else {
                    slot.loading = true
                    requestToLoad = request
                    slotId = slot.id
                    Snapshot.Loading
                }
        }
        val loadRequest = requestToLoad
        if (loadRequest != null) {
            launchLoad(loadRequest, slotId)
        }
        return snapshot
    }

    fun findItem(shortDocumentId: String): ListItem? {
        val canonical = canonicalId(shortDocumentId) ?: return null
        return state.get(canonical).item ?: findInReadySlot(canonical)
    }

    private fun findInReadySlot(canonical: String): ListItem? {
        val parent = parentKey(canonical)
        val items = parent?.let { key -> synchronized(lock) { slots[key]?.items } }
        val item =
            items?.let { readyItems ->
                val remoteName = DocumentIds.getRemoteName(canonical)
                val childName = DocumentIds.getChildName(canonical)
                readyItems.firstOrNull { itemKey(remoteName, it) == canonical }
                    ?: readyItems.firstOrNull { it.name == childName }
            }
        if (item != null) {
            state.put(canonical, item, CACHED)
        }
        return item
    }

    fun putSticky(
        shortDocumentId: String,
        item: ListItem,
    ) {
        val canonical = canonicalId(shortDocumentId) ?: return
        state.put(canonical, item, STICKY)
    }

    fun removeItem(shortDocumentId: String) {
        val canonical = canonicalId(shortDocumentId) ?: return
        val remoteName = DocumentIds.getRemoteName(canonical)
        val parentKey = parentKey(canonical)
        val descendantPrefix = "$canonical/"
        synchronized(lock) {
            if (parentKey != null) {
                val slot = slots[parentKey]
                val items = slot?.items
                if (slot != null && items != null) {
                    slot.items =
                        items.filterNot {
                            itemKey(remoteName, it) == canonical ||
                                it.name == DocumentIds.getChildName(canonical)
                        }
                }
            }
            val iterator = slots.keys.iterator()
            while (iterator.hasNext()) {
                val key = iterator.next()
                if (key == canonical || key.startsWith(descendantPrefix)) {
                    iterator.remove()
                }
            }
        }
        state.remove(canonical)
        state.removeWithPrefix(descendantPrefix)
    }

    fun clearCache() {
        synchronized(lock) {
            slots.clear()
        }
        state.clearCache()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun launchLoad(
        request: Request,
        slotId: Long,
    ) {
        scope.launch {
            val result =
                try {
                    val items = loadItems(request)
                    currentCoroutineContext().ensureActive()
                    Result.success(items)
                } catch (e: CancellationException) {
                    cancelLoad(request.key, slotId)
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            completeLoad(request, slotId, result)
        }
    }

    private fun loadItems(request: Request): List<ListItem> {
        val client = gateway.acquire() ?: fail(LoadError.ServiceUnavailable)
        val items =
            try {
                client.list(request.remoteName, request.path)
            } catch (e: RcloneRcd.RcdOpException) {
                fail(LoadError.Rcd(e.getError()), e)
            }
        return items?.toList() ?: fail(LoadError.NullContent)
    }

    private fun fail(
        error: LoadError,
        cause: Throwable? = null,
    ): Nothing = throw DirectoryLoadException(error, cause)

    private fun completeLoad(
        request: Request,
        slotId: Long,
        result: Result<List<ListItem>>,
    ) {
        var update: Update? = null
        var oldItems: List<ListItem>? = null
        var newItems: List<ListItem>? = null
        synchronized(lock) {
            val slot = slots[request.key]
            if (slot == null || slot.id != slotId) {
                return
            }
            slot.loading = false
            val waiters = slot.waiters.toSet()
            slot.waiters.clear()
            if (result.isSuccess) {
                val items = result.getOrThrow()
                oldItems = slot.items
                newItems = items
                val changed = contentChanged(oldItems, items)
                slot.items = items
                slot.error = null
                update =
                    Update(
                        key = request.key,
                        notificationUris = if (changed || oldItems == null) waiters else emptySet(),
                        changed = changed,
                        error = null,
                        hadCachedItems = oldItems != null,
                    )
            } else {
                val error = loadError(result.exceptionOrNull())
                val hadCache = slot.items != null
                if (!hadCache) {
                    slot.error = error
                }
                update =
                    Update(
                        key = request.key,
                        notificationUris = if (hadCache) emptySet() else waiters,
                        changed = false,
                        error = error,
                        hadCachedItems = hadCache,
                    )
            }
        }
        val loadedOld = oldItems
        val loadedNew = newItems
        if (loadedNew != null) {
            updateCache(request.remoteName, loadedOld, loadedNew)
        }
        update?.let { updateValue ->
            runCatching { onUpdate(updateValue) }
        }
    }

    private fun cancelLoad(
        key: String,
        slotId: Long,
    ) {
        synchronized(lock) {
            val slot = slots[key]
            if (slot != null && slot.id == slotId) {
                slot.loading = false
                slot.waiters.clear()
            }
        }
    }

    private fun loadError(error: Throwable?): LoadError =
        when (error) {
            is DirectoryLoadException -> error.error
            else -> LoadError.Unexpected(error?.message)
        }

    private fun updateCache(
        remoteName: String,
        oldItems: List<ListItem>?,
        newItems: List<ListItem>,
    ) {
        val oldKeys = oldItems?.mapNotNull { itemKey(remoteName, it) }?.toSet() ?: emptySet()
        val newKeys = HashSet<String>()
        for (item in newItems) {
            val key = itemKey(remoteName, item) ?: continue
            newKeys.add(key)
            state.put(key, item, CACHED)
        }
        for (key in oldKeys) {
            if (key !in newKeys) {
                state.remove(key)
            }
        }
    }

    private fun contentChanged(
        oldItems: List<ListItem>?,
        newItems: List<ListItem>,
    ): Boolean {
        if (oldItems == null) return true
        return signatures(oldItems) != signatures(newItems)
    }

    private fun signatures(items: List<ListItem>): List<ItemSignature> =
        items
            .map {
                ItemSignature(
                    path = it.path,
                    name = it.name,
                    mimeType = it.mimeType,
                    size = it.size,
                    lastModified = it.lastModified,
                    isDir = it.isDir,
                )
            }.sortedWith(
                compareBy(
                    { it.path ?: "" },
                    { it.name ?: "" },
                    { it.mimeType ?: "" },
                    { it.size },
                    { it.lastModified },
                    { it.isDir },
                ),
            )

    private fun canonicalId(documentId: String): String? =
        runCatching { DocumentIds.getCanonicalDocumentId(documentId) }.getOrNull()

    private fun parentKey(canonical: String): String? {
        val parent = DocumentIds.getParent(canonical)
        return canonicalId(parent)
    }

    private fun itemKey(
        remoteName: String,
        item: ListItem,
    ): String? {
        val path = item.path ?: item.name ?: return null
        return runCatching { DocumentIds.getItemDocumentId(remoteName, path) }.getOrNull()
    }
}
