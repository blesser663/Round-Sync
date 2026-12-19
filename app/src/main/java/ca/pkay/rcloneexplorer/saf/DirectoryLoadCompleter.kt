package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem

internal data class LoadCompletion(
    val discarded: Boolean,
    val pendingUpdates: List<ProviderDirectoryLoader.Update>,
    val pendingWaiters: List<BlockingWaiter>,
    val blockingSnapshot: ProviderDirectoryLoader.Snapshot?,
)

/**
 * Applies a directory load result to the slot cache and virtual state.
 * Slot mutation happens under the cache monitor; waiter completion and update
 * emission stay with the caller so no callbacks run while locked.
 */
internal class DirectoryLoadCompleter(
    private val cache: DirectorySlotCache,
    private val state: VirtualFileState,
) {
    fun complete(
        spec: LoadSpec,
        result: Result<List<ListItem>>,
    ): LoadCompletion {
        var pendingUpdates = ArrayList<ProviderDirectoryLoader.Update>()
        var pendingWaiters = ArrayList<BlockingWaiter>()
        var blockingSnapshot: ProviderDirectoryLoader.Snapshot? = null
        var discarded = false
        cache.locked {
            val slot = cache.slotForKeyLocked(spec.request.key)
            if (slot == null || slot.id != spec.slotId || slot.version != spec.version) {
                discarded = true
            } else {
                slot.loading = false
                val waiters = slot.drainWaiters()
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
                cache.trimLocked(protectedKey = spec.request.key)
                pendingWaiters = ArrayList(waitersToComplete)
            }
        }
        return LoadCompletion(
            discarded = discarded,
            pendingUpdates = pendingUpdates,
            pendingWaiters = pendingWaiters,
            blockingSnapshot = blockingSnapshot,
        )
    }

    private fun completeSuccessLocked(
        spec: LoadSpec,
        slot: DirectorySlot,
        items: List<ListItem>,
        waiters: Set<Uri>,
    ): Pair<ProviderDirectoryLoader.Update, ProviderDirectoryLoader.Snapshot.Ready> {
        val oldItems = slot.items
        val mergedItems = mergeStickyChildrenLocked(spec.request.key, spec.request.remoteName, items)
        val changed = contentChanged(oldItems, mergedItems)
        updateCacheLocked(state, spec.request.remoteName, oldItems, items)
        cache.setSlotItemsLocked(slot, mergedItems)
        slot.error = null
        val update =
            ProviderDirectoryLoader.Update(
                key = spec.request.key,
                notificationUris = if (changed || oldItems == null) waiters else emptySet(),
                changed = changed,
                error = null,
                hadCachedItems = oldItems != null,
            )
        return update to ProviderDirectoryLoader.Snapshot.Ready(mergedItems)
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
        slot: DirectorySlot,
        error: ProviderDirectoryLoader.LoadError,
        waiters: Set<Uri>,
    ): Pair<ProviderDirectoryLoader.Update, ProviderDirectoryLoader.Snapshot.Failed> {
        val hadCache = slot.items != null
        if (!hadCache) {
            slot.error = error
        }
        val update =
            ProviderDirectoryLoader.Update(
                key = spec.request.key,
                notificationUris = if (hadCache) emptySet() else waiters,
                changed = false,
                error = error,
                hadCachedItems = hadCache,
            )
        return update to ProviderDirectoryLoader.Snapshot.Failed(error)
    }
}
