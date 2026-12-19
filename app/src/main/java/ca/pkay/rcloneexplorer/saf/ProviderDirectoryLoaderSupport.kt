package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal fun loadError(error: Throwable?): ProviderDirectoryLoader.LoadError =
    when (error) {
        is DirectoryLoadException -> error.error
        else -> ProviderDirectoryLoader.LoadError.Unexpected(error?.message)
    }

internal fun updateCacheLocked(
    state: VirtualFileState,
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
            state.removeCached(key)
        }
    }
}

internal fun emitUpdates(
    updates: List<ProviderDirectoryLoader.Update>,
    onUpdate: (ProviderDirectoryLoader.Update) -> Unit,
) {
    for (update in updates) {
        runCatching { onUpdate(update) }
    }
}

internal fun contentChanged(
    oldItems: List<ListItem>?,
    newItems: List<ListItem>,
): Boolean {
    if (oldItems == null) return true
    return signatures(oldItems) != signatures(newItems)
}

private data class ItemSignature(
    val path: String?,
    val name: String?,
    val mimeType: String?,
    val size: Long,
    val lastModified: Long,
    val isDir: Boolean,
)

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

internal fun canonicalId(documentId: String): String? =
    runCatching { DocumentIds.getCanonicalDocumentId(documentId) }.getOrNull()

internal fun parentKey(canonical: String): String? {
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

internal data class LoadSpec(
    val request: ProviderDirectoryLoader.Request,
    val slotId: Long,
    val version: Long,
)

internal class BlockingWaiter(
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

internal class DirectoryLoadException(
    val error: ProviderDirectoryLoader.LoadError,
    cause: Throwable? = null,
) : RuntimeException(error.toString(), cause)
