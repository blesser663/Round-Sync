package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd.ListItem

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
