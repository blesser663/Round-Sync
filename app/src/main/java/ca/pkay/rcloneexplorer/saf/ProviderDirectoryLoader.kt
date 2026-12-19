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

    private val slotCache = DirectorySlotCache(state, limits)
    private val loadCompleter = DirectoryLoadCompleter(slotCache, state)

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
        var snapshot: Snapshot = Snapshot.Loading
        slotCache.locked {
            val slot = slotCache.slotForRequestLocked(request)
            slotCache.touchLocked(slot)
            slot.addWaiter(request.notificationUri)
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
                            slot.removeWaiter(request.notificationUri)
                        }
                        Snapshot.Ready(cached)
                    }

                    slot.loading -> {
                        Snapshot.Loading
                    }

                    slot.error != null -> {
                        val failure = slot.error!!
                        slot.error = null
                        slot.removeWaiter(request.notificationUri)
                        Snapshot.Failed(failure)
                    }

                    !active -> {
                        slot.removeWaiter(request.notificationUri)
                        Snapshot.Failed(LoadError.ServiceUnavailable)
                    }

                    else -> {
                        slot.loading = true
                        load = LoadSpec(request, slot.id, slot.version)
                        Snapshot.Loading
                    }
                }
            slotCache.trimLocked(protectedKey = request.key)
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
        slotCache.locked {
            val slot = slotCache.slotForRequestLocked(request)
            slotCache.touchLocked(slot)
            slot.addWaiter(request.notificationUri)
            active = scope.isActive
            val pendingWaiter = BlockingWaiter(request.notificationUri)
            waiter = pendingWaiter
            if (!active) {
                slot.removeWaiter(request.notificationUri)
            } else {
                slot.blockingWaiters.add(pendingWaiter)
                if (!slot.loading) {
                    slot.loading = true
                    slot.error = null
                    load = LoadSpec(request, slot.id, slot.version)
                }
            }
            slotCache.trimLocked(protectedKey = request.key)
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
                slotCache.locked {
                    load != null &&
                        slotCache.slotForKeyLocked(load.request.key)?.let {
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
        slotCache.locked {
            val slot = slotCache.slotForKeyLocked(request.key)
            if (slot == null) {
                racedResult = waiter.resultOrNull()
            } else {
                val wasPending = slot.blockingWaiters.remove(waiter)
                if (!wasPending) {
                    racedResult = waiter.resultOrNull()
                } else {
                    slot.removeWaiter(waiter.notificationUri)
                    if (slot.blockingWaiters.isEmpty()) {
                        slot.invalidateLoad(
                            request.key,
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
        val parent = parentKey(canonical) ?: return null
        return slotCache.findInReadySlot(
            parent = parent,
            canonical = canonical,
            remoteName = DocumentIds.getRemoteName(canonical),
            childName = DocumentIds.getChildName(canonical),
        ) {
            onFindInReadySlotBeforeStatePut?.invoke()
        }
    }

    fun putSticky(
        shortDocumentId: String,
        item: ListItem,
    ) {
        val canonical = canonicalId(shortDocumentId) ?: return
        var update: Update? = null
        slotCache.locked {
            onPutStickyBeforeStatePut?.invoke()
            state.put(canonical, item, STICKY)
            update = slotCache.updateParentSlotStickyLocked(canonical, item)
        }
        update?.let { emitUpdates(listOf(it), onUpdate) }
    }

    fun removeItem(shortDocumentId: String): List<String> {
        val canonical = canonicalId(shortDocumentId) ?: return emptyList()
        val removal = slotCache.removeTree(canonical)
        completeInvalidatedWaiters(removal.pendingUpdates, removal.pendingWaiters)
        return removal.removedIds
    }

    fun clearCache() {
        val invalidation = slotCache.clearCache()
        completeInvalidatedWaiters(invalidation.pendingUpdates, invalidation.pendingWaiters)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun launchLoad(spec: LoadSpec) {
        val finished = AtomicBoolean(false)
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                val current =
                    slotCache.locked {
                        val slot = slotCache.slotForKeyLocked(spec.request.key)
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
        val completion = loadCompleter.complete(spec, result)
        if (completion.discarded) {
            runCatching { onLoadDiscarded?.invoke(spec.request.key) }
            return
        }
        completion.blockingSnapshot?.let { snapshot ->
            completion.pendingWaiters.forEach { it.complete(snapshot) }
        }
        emitUpdates(completion.pendingUpdates, onUpdate)
    }

    private fun cancelLoad(
        key: String,
        slotId: Long,
        version: Long,
    ) {
        var blockedWaiters = emptyList<BlockingWaiter>()
        slotCache.locked {
            val slot = slotCache.slotForKeyLocked(key)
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
        slotCache.locked {
            slotCache.slotForKeyLocked(key)?.blockingWaiters?.remove(waiter)
        }
    }

    private fun cancelBlockingWaiter(
        key: String,
        waiter: BlockingWaiter,
    ) {
        val pendingUpdates = ArrayList<Update>()
        val pendingWaiters = ArrayList<BlockingWaiter>()
        slotCache.locked {
            val slot = slotCache.slotForKeyLocked(key)
            if (slot != null && slot.blockingWaiters.remove(waiter)) {
                slot.removeWaiter(waiter.notificationUri)
                if (slot.blockingWaiters.isEmpty()) {
                    slot.invalidateLoad(key, slot.items != null, pendingUpdates, pendingWaiters)
                }
            }
        }
        pendingWaiters.forEach { it.complete(Snapshot.Failed(LoadError.ServiceUnavailable)) }
        emitUpdates(pendingUpdates, onUpdate)
        waiter.complete(Snapshot.Failed(LoadError.Cancelled))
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
