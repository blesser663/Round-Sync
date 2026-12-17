package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import android.os.CancellationSignal
import androidx.annotation.VisibleForTesting
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cache-first directory listing coordinator.
 *
 * Queries never block on rcd: cached entries are returned immediately while a single
 * background refresh is scheduled per directory. Cache misses return Loading and notify
 * registered cursor URIs once the background listing completes. Blocking callers that
 * need metadata for open/mutation paths use [resolve], which waits for the same
 * single-flight load with a bounded timeout.
 */
@Suppress("LargeClass", "TooManyFunctions")
internal class ProviderDirectoryLoader(
    private val gateway: ProviderRcdGateway,
    private val state: VirtualFileState,
    private val scope: CoroutineScope,
    private val limits: CacheLimits = CacheLimits(),
    private val resolveTimeoutMillis: Long = DEFAULT_RESOLVE_TIMEOUT_MS,
    private val onUpdate: (Update) -> Unit,
) {
    data class CacheLimits(
        val maxSlots: Int = DEFAULT_MAX_SLOTS,
        val maxCachedItems: Int = DEFAULT_MAX_CACHED_ITEMS,
    )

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

        data object LocalStorageUnavailable : LoadError

        data class Rcd(
            val message: String?,
        ) : LoadError

        data class Unexpected(
            val message: String?,
        ) : LoadError

        data object Cancelled : LoadError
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

    private val lock = Any()
    private val slots = HashMap<String, Slot>()
    private var nextSlotId = 0L
    private var accessClock = 0L
    private var totalCachedItems = 0

    @VisibleForTesting
    internal var onFindInReadySlotBeforeStatePut: (() -> Unit)? = null

    @VisibleForTesting
    internal var onLoadDiscarded: ((key: String) -> Unit)? = null

    @VisibleForTesting
    internal var onResolveBeforeLaunch: (() -> Unit)? = null

    @VisibleForTesting
    internal var onPutStickyBeforeStatePut: (() -> Unit)? = null

    fun query(request: Request): Snapshot {
        var load: LoadSpec? = null
        val snapshot: Snapshot
        synchronized(lock) {
            val slot = slotForLocked(request)
            touchLocked(slot)
            addSlotWaiterLocked(slot, request.notificationUri)
            val cached = slot.items
            val active = scope.isActive
            snapshot =
                when {
                    cached != null -> {
                        if (!slot.loading && active) {
                            slot.loading = true
                            slot.error = null
                            load = LoadSpec(request, slot.id, slot.version)
                        } else if (!active) {
                            removeSlotWaiterLocked(slot, request.notificationUri)
                        }
                        Snapshot.Ready(cached)
                    }

                    slot.loading -> {
                        Snapshot.Loading
                    }

                    slot.error != null -> {
                        val failure = slot.error!!
                        slot.error = null
                        removeSlotWaiterLocked(slot, request.notificationUri)
                        Snapshot.Failed(failure)
                    }

                    !active -> {
                        removeSlotWaiterLocked(slot, request.notificationUri)
                        Snapshot.Failed(LoadError.ServiceUnavailable)
                    }

                    else -> {
                        slot.loading = true
                        load = LoadSpec(request, slot.id, slot.version)
                        Snapshot.Loading
                    }
                }
            trimCacheLocked(protectedKey = request.key)
        }
        load?.let { launchLoad(it) }
        return snapshot
    }

    /**
     * Waits for a directory load, refreshing even when stale cached items are present.
     * Returns Failed when the load cannot be started, fails, or exceeds the timeout.
     */
    fun resolve(
        request: Request,
        timeoutMillis: Long = resolveTimeoutMillis,
        cancellationSignal: CancellationSignal? = null,
    ): Snapshot {
        if (cancellationSignal?.isCanceled == true) {
            return Snapshot.Failed(LoadError.Cancelled)
        }
        var load: LoadSpec? = null
        var waiter: BlockingWaiter? = null
        var active = true
        synchronized(lock) {
            val slot = slotForLocked(request)
            touchLocked(slot)
            addSlotWaiterLocked(slot, request.notificationUri)
            active = scope.isActive
            val pendingWaiter = BlockingWaiter(request.notificationUri)
            waiter = pendingWaiter
            if (!active) {
                removeSlotWaiterLocked(slot, request.notificationUri)
            } else {
                slot.blockingWaiters.add(pendingWaiter)
                if (!slot.loading) {
                    slot.loading = true
                    slot.error = null
                    load = LoadSpec(request, slot.id, slot.version)
                }
            }
            trimCacheLocked(protectedKey = request.key)
        }
        val blockingWaiter = waiter
        return if (!active || blockingWaiter == null) {
            Snapshot.Failed(LoadError.ServiceUnavailable)
        } else {
            awaitResolve(
                request = request,
                load = load,
                waiter = blockingWaiter,
                timeoutMillis = timeoutMillis,
                cancellationSignal = cancellationSignal,
            )
        }
    }

    private fun awaitResolve(
        request: Request,
        load: LoadSpec?,
        waiter: BlockingWaiter,
        timeoutMillis: Long,
        cancellationSignal: CancellationSignal?,
    ): Snapshot {
        val cancelListener =
            CancellationSignal.OnCancelListener {
                cancelBlockingWaiter(request.key, waiter)
            }
        cancellationSignal?.setOnCancelListener(cancelListener)
        return try {
            if (cancellationSignal?.isCanceled == true) {
                cancelBlockingWaiter(request.key, waiter)
            }
            onResolveBeforeLaunch?.invoke()
            if (cancellationSignal?.isCanceled == true) {
                cancelBlockingWaiter(request.key, waiter)
            }
            val shouldLaunch =
                synchronized(lock) {
                    load != null &&
                        slots[load.request.key]?.let {
                            it.id == load.slotId && it.version == load.version && it.loading
                        } == true
                }
            if (shouldLaunch) {
                load?.let { launchLoad(it) }
            }
            waiter.await(timeoutMillis) ?: handleResolveTimeout(request, waiter)
        } finally {
            cancellationSignal?.setOnCancelListener(null)
            removeBlockingWaiter(request.key, waiter)
        }
    }

    private fun handleResolveTimeout(
        request: Request,
        waiter: BlockingWaiter,
    ): Snapshot {
        var racedResult: Snapshot? = null
        val pendingUpdates = ArrayList<Update>()
        val pendingWaiters = ArrayList<BlockingWaiter>()
        synchronized(lock) {
            val slot = slots[request.key]
            if (slot == null) {
                racedResult = waiter.resultOrNull()
            } else {
                val wasPending = slot.blockingWaiters.remove(waiter)
                if (!wasPending) {
                    racedResult = waiter.resultOrNull()
                } else {
                    removeSlotWaiterLocked(slot, waiter.notificationUri)
                    if (slot.blockingWaiters.isEmpty()) {
                        invalidateSlotLoadLocked(
                            request.key,
                            slot,
                            slot.items != null,
                            pendingUpdates,
                            pendingWaiters,
                        )
                    }
                }
            }
        }
        pendingWaiters.forEach { it.complete(Snapshot.Failed(LoadError.ServiceUnavailable)) }
        emitUpdates(pendingUpdates, onUpdate)
        return racedResult ?: Snapshot.Failed(
            LoadError.Unexpected("Timed out waiting for directory listing"),
        )
    }

    fun findItem(shortDocumentId: String): ListItem? {
        val canonical = canonicalId(shortDocumentId) ?: return null
        return state.get(canonical).item ?: findInReadySlot(canonical)
    }

    private fun findInReadySlot(canonical: String): ListItem? {
        val parent = parentKey(canonical)
        if (parent != null) {
            synchronized(lock) {
                val slot = slots[parent]
                val readyItems = slot?.items
                if (slot != null && readyItems != null) {
                    touchLocked(slot)
                    val remoteName = DocumentIds.getRemoteName(canonical)
                    val childName = DocumentIds.getChildName(canonical)
                    val item =
                        readyItems.firstOrNull { itemKey(remoteName, it) == canonical }
                            ?: readyItems.firstOrNull { it.name == childName }
                    if (item != null) {
                        onFindInReadySlotBeforeStatePut?.invoke()
                        state.put(canonical, item, CACHED)
                        return item
                    }
                }
            }
        }
        return null
    }

    fun putSticky(
        shortDocumentId: String,
        item: ListItem,
    ) {
        val canonical = canonicalId(shortDocumentId) ?: return
        var update: Update? = null
        synchronized(lock) {
            onPutStickyBeforeStatePut?.invoke()
            state.put(canonical, item, STICKY)
            update = updateParentSlotStickyLocked(canonical, item)
        }
        update?.let { emitUpdates(listOf(it), onUpdate) }
    }

    private fun updateParentSlotStickyLocked(
        canonical: String,
        item: ListItem,
    ): Update? {
        val parent = parentKey(canonical)
        val slot = parent?.let { slots[it] }
        val oldItems = slot?.items
        return if (parent != null && slot != null && oldItems != null) {
            updateParentSlotStickyInSlotLocked(parent, slot, canonical, item, oldItems)
        } else {
            null
        }
    }

    private fun updateParentSlotStickyInSlotLocked(
        parent: String,
        slot: Slot,
        canonical: String,
        item: ListItem,
        oldItems: List<ListItem>,
    ): Update? {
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
        return if (contentChanged(oldItems, updated)) {
            setSlotItemsLocked(slot, updated)
            val waiters = drainSlotWaitersLocked(slot)
            if (waiters.isEmpty()) {
                null
            } else {
                Update(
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
    }

    @Suppress("LongMethod")
    fun removeItem(shortDocumentId: String): List<String> {
        val canonical = canonicalId(shortDocumentId) ?: return emptyList()
        val remoteName = DocumentIds.getRemoteName(canonical)
        val parentKey = parentKey(canonical)
        val descendantPrefix = "$canonical/"
        val removedIds = HashSet<String>()
        removedIds.add(canonical)
        val pendingUpdates = ArrayList<Update>()
        val pendingWaiters = ArrayList<BlockingWaiter>()
        synchronized(lock) {
            if (parentKey != null) {
                val slot = slots[parentKey]
                if (slot != null) {
                    touchLocked(slot)
                    val oldItems = slot.items
                    if (oldItems != null) {
                        val filtered =
                            oldItems.filterNot {
                                itemKey(remoteName, it) == canonical ||
                                    it.name == DocumentIds.getChildName(canonical)
                            }
                        if (filtered.size != oldItems.size) {
                            setSlotItemsLocked(slot, filtered)
                        }
                    }
                    invalidateSlotLoadLocked(
                        parentKey,
                        slot,
                        oldItems != null,
                        pendingUpdates,
                        pendingWaiters,
                    )
                }
            }
            val iterator = slots.keys.iterator()
            while (iterator.hasNext()) {
                val key = iterator.next()
                if (key == canonical || key.startsWith(descendantPrefix)) {
                    removedIds.add(key)
                    val slot = slots[key]!!
                    collectSlotItemIds(slot, canonical, descendantPrefix, removedIds)
                    iterator.remove()
                    slot.version++
                    slot.loading = false
                    totalCachedItems -= slot.items?.size ?: 0
                    collectSlotWaitersLocked(
                        key,
                        slot,
                        slot.items != null,
                        pendingUpdates,
                        pendingWaiters,
                    )
                }
            }
            removedIds.addAll(state.keysWithPrefix(canonical))
            state.remove(canonical)
            state.removeWithPrefix(descendantPrefix)
            trimCacheLocked()
        }
        completeInvalidatedWaiters(pendingUpdates, pendingWaiters)
        return removedIds.sorted()
    }

    private fun collectSlotItemIds(
        slot: Slot,
        canonical: String,
        descendantPrefix: String,
        removedIds: MutableSet<String>,
    ) {
        for (item in slot.items.orEmpty()) {
            val itemId = itemKey(slot.remoteName, item) ?: continue
            if (itemId == canonical || itemId.startsWith(descendantPrefix)) {
                removedIds.add(itemId)
            }
        }
    }

    fun clearCache() {
        val pendingUpdates = ArrayList<Update>()
        val pendingWaiters = ArrayList<BlockingWaiter>()
        synchronized(lock) {
            for ((key, slot) in slots) {
                slot.version++
                slot.loading = false
                totalCachedItems -= slot.items?.size ?: 0
                collectSlotWaitersLocked(
                    key,
                    slot,
                    slot.items != null,
                    pendingUpdates,
                    pendingWaiters,
                )
            }
            slots.clear()
            totalCachedItems = 0
            state.clearCache()
        }
        completeInvalidatedWaiters(pendingUpdates, pendingWaiters)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun launchLoad(spec: LoadSpec) {
        val finished = AtomicBoolean(false)
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                val current =
                    synchronized(lock) {
                        val slot = slots[spec.request.key]
                        slot != null &&
                            slot.id == spec.slotId &&
                            slot.version == spec.version &&
                            slot.loading
                    }
                if (!current) {
                    finished.set(true)
                    return@launch
                }
                val result =
                    try {
                        val items = loadItems(spec.request)
                        currentCoroutineContext().ensureActive()
                        Result.success(items)
                    } catch (e: CancellationException) {
                        finished.set(true)
                        cancelLoad(spec.request.key, spec.slotId, spec.version)
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                if (finished.compareAndSet(false, true)) {
                    completeLoad(spec, result)
                }
            }
        job.invokeOnCompletion {
            if (finished.compareAndSet(false, true)) {
                cancelLoad(spec.request.key, spec.slotId, spec.version)
            }
        }
        job.start()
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
        spec: LoadSpec,
        result: Result<List<ListItem>>,
    ) {
        var pendingUpdates = ArrayList<Update>()
        var pendingWaiters = ArrayList<BlockingWaiter>()
        var blockingSnapshot: Snapshot? = null
        var discarded = false
        synchronized(lock) {
            val slot = slots[spec.request.key]
            if (slot == null || slot.id != spec.slotId || slot.version != spec.version) {
                discarded = true
            } else {
                slot.loading = false
                val waiters = drainSlotWaitersLocked(slot)
                val waitersToComplete = slot.blockingWaiters.toList()
                slot.blockingWaiters.clear()
                if (result.isSuccess) {
                    val items = result.getOrThrow()
                    val (update, snapshot) = completeSuccessLocked(spec, slot, items, waiters)
                    pendingUpdates = arrayListOf(update)
                    blockingSnapshot = snapshot
                } else {
                    val error = loadError(result.exceptionOrNull())
                    val (update, snapshot) = completeFailureLocked(spec, slot, error, waiters)
                    pendingUpdates = arrayListOf(update)
                    blockingSnapshot = snapshot
                }
                trimCacheLocked(protectedKey = spec.request.key)
                pendingWaiters = ArrayList(waitersToComplete)
            }
        }
        if (discarded) {
            runCatching { onLoadDiscarded?.invoke(spec.request.key) }
            return
        }
        blockingSnapshot?.let { snapshot ->
            pendingWaiters.forEach { it.complete(snapshot) }
        }
        emitUpdates(pendingUpdates, onUpdate)
    }

    private fun completeSuccessLocked(
        spec: LoadSpec,
        slot: Slot,
        items: List<ListItem>,
        waiters: Set<Uri>,
    ): Pair<Update, Snapshot.Ready> {
        val oldItems = slot.items
        val mergedItems = mergeStickyChildrenLocked(spec.request.key, spec.request.remoteName, items)
        val changed = contentChanged(oldItems, mergedItems)
        updateCacheLocked(state, spec.request.remoteName, oldItems, items)
        setSlotItemsLocked(slot, mergedItems)
        slot.error = null
        val update =
            Update(
                key = spec.request.key,
                notificationUris = if (changed || oldItems == null) waiters else emptySet(),
                changed = changed,
                error = null,
                hadCachedItems = oldItems != null,
            )
        return update to Snapshot.Ready(mergedItems)
    }

    private fun mergeStickyChildrenLocked(
        directoryKey: String,
        remoteName: String,
        remoteItems: List<ListItem>,
    ): List<ListItem> {
        val stickies = state.getStickies()
        if (stickies.isEmpty()) return remoteItems
        val merged = remoteItems.toMutableList()
        val existingIds = remoteItems.mapNotNullTo(HashSet()) { itemKey(remoteName, it) }
        val existingNames = remoteItems.mapNotNullTo(HashSet()) { it.name }
        for ((key, node) in stickies) {
            val item = node.item ?: continue
            val isChild = parentKey(key) == directoryKey
            val notPresent = key !in existingIds && item.name !in existingNames
            if (isChild && notPresent) {
                merged.add(item)
            }
        }
        return merged
    }

    private fun completeFailureLocked(
        spec: LoadSpec,
        slot: Slot,
        error: LoadError,
        waiters: Set<Uri>,
    ): Pair<Update, Snapshot.Failed> {
        val hadCache = slot.items != null
        if (!hadCache) {
            slot.error = error
        }
        val update =
            Update(
                key = spec.request.key,
                notificationUris = if (hadCache) emptySet() else waiters,
                changed = false,
                error = error,
                hadCachedItems = hadCache,
            )
        return update to Snapshot.Failed(error)
    }

    private fun cancelLoad(
        key: String,
        slotId: Long,
        version: Long,
    ) {
        var blockedWaiters = emptyList<BlockingWaiter>()
        synchronized(lock) {
            val slot = slots[key]
            if (slot != null && slot.id == slotId && slot.version == version) {
                slot.loading = false
                slot.waiters.clear()
                blockedWaiters = slot.blockingWaiters.toList()
                slot.blockingWaiters.clear()
            }
        }
        blockedWaiters.forEach { it.complete(Snapshot.Failed(LoadError.ServiceUnavailable)) }
    }

    private fun removeBlockingWaiter(
        key: String,
        waiter: BlockingWaiter,
    ) {
        synchronized(lock) {
            slots[key]?.blockingWaiters?.remove(waiter)
        }
    }

    private fun cancelBlockingWaiter(
        key: String,
        waiter: BlockingWaiter,
    ) {
        val pendingUpdates = ArrayList<Update>()
        val pendingWaiters = ArrayList<BlockingWaiter>()
        synchronized(lock) {
            val slot = slots[key]
            if (slot != null && slot.blockingWaiters.remove(waiter)) {
                removeSlotWaiterLocked(slot, waiter.notificationUri)
                if (slot.blockingWaiters.isEmpty()) {
                    invalidateSlotLoadLocked(
                        key,
                        slot,
                        slot.items != null,
                        pendingUpdates,
                        pendingWaiters,
                    )
                }
            }
        }
        pendingWaiters.forEach { it.complete(Snapshot.Failed(LoadError.ServiceUnavailable)) }
        emitUpdates(pendingUpdates, onUpdate)
        waiter.complete(Snapshot.Failed(LoadError.Cancelled))
    }

    private fun slotForLocked(request: Request): Slot =
        slots[request.key]
            ?: Slot(++nextSlotId, request.remoteName).also { slots[request.key] = it }

    private fun touchLocked(slot: Slot) {
        slot.lastAccess = ++accessClock
    }

    private fun setSlotItemsLocked(
        slot: Slot,
        items: List<ListItem>?,
    ) {
        totalCachedItems -= slot.items?.size ?: 0
        slot.items = items
        totalCachedItems += items?.size ?: 0
    }

    private fun trimCacheLocked(protectedKey: String? = null) {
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

    private fun invalidateSlotLoadLocked(
        key: String,
        slot: Slot,
        hadCachedItems: Boolean,
        pendingUpdates: MutableList<Update>,
        pendingWaiters: MutableList<BlockingWaiter>,
    ) {
        slot.version++
        if (slot.loading) {
            slot.loading = false
            collectSlotWaitersLocked(
                key,
                slot,
                hadCachedItems,
                pendingUpdates,
                pendingWaiters,
            )
        }
    }

    private fun collectSlotWaitersLocked(
        key: String,
        slot: Slot,
        hadCachedItems: Boolean,
        pendingUpdates: MutableList<Update>,
        pendingWaiters: MutableList<BlockingWaiter>,
    ) {
        val waiters = drainSlotWaitersLocked(slot)
        pendingWaiters.addAll(slot.blockingWaiters)
        slot.blockingWaiters.clear()
        if (waiters.isNotEmpty()) {
            pendingUpdates.add(
                Update(
                    key = key,
                    notificationUris = waiters,
                    changed = true,
                    error = null,
                    hadCachedItems = hadCachedItems,
                ),
            )
        }
    }

    private fun completeInvalidatedWaiters(
        pendingUpdates: List<Update>,
        pendingWaiters: List<BlockingWaiter>,
    ) {
        pendingWaiters.forEach { it.complete(Snapshot.Failed(LoadError.ServiceUnavailable)) }
        emitUpdates(pendingUpdates, onUpdate)
    }

    companion object {
        private const val DEFAULT_MAX_SLOTS = 64
        private const val DEFAULT_MAX_CACHED_ITEMS = 4096
        const val DEFAULT_RESOLVE_TIMEOUT_MS = 10_000L
    }
}

private fun addSlotWaiterLocked(
    slot: Slot,
    uri: Uri,
) {
    slot.waiters[uri] = (slot.waiters[uri] ?: 0) + 1
}

private fun removeSlotWaiterLocked(
    slot: Slot,
    uri: Uri,
) {
    val count = slot.waiters[uri]
    if (count != null) {
        if (count <= 1) {
            slot.waiters.remove(uri)
        } else {
            slot.waiters[uri] = count - 1
        }
    }
}

private fun drainSlotWaitersLocked(slot: Slot): Set<Uri> {
    val waiters = slot.waiters.keys.toSet()
    slot.waiters.clear()
    return waiters
}

private class Slot(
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
}

private class BlockingWaiter(
    val notificationUri: Uri,
) {
    private val latch = CountDownLatch(1)

    @Volatile
    private var result: ProviderDirectoryLoader.Snapshot? = null

    @Synchronized
    fun complete(snapshot: ProviderDirectoryLoader.Snapshot) {
        if (result == null) {
            result = snapshot
            latch.countDown()
        }
    }

    fun resultOrNull(): ProviderDirectoryLoader.Snapshot? = result

    fun await(timeoutMillis: Long): ProviderDirectoryLoader.Snapshot? =
        if (latch.await(timeoutMillis, TimeUnit.MILLISECONDS)) result else null
}

private data class LoadSpec(
    val request: ProviderDirectoryLoader.Request,
    val slotId: Long,
    val version: Long,
)

internal class DirectoryLoadException(
    val error: ProviderDirectoryLoader.LoadError,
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

internal fun itemKey(
    remoteName: String,
    item: ListItem,
): String? {
    val path = item.path ?: item.name ?: return null
    return runCatching { DocumentIds.getItemDocumentId(remoteName, path) }.getOrNull()
}
