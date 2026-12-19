package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.util.FLog

private const val TAG = "VirtualContentProvider"

internal data class ReservedDocument(
    val shortId: String,
    val childName: String,
    val item: ListItem,
    val mutationToken: Long = 0L,
)

internal data class SourceDocument(
    val rooted: String,
    val shortId: String,
    val item: ListItem,
) {
    val isDirectory: Boolean get() = item.isDir
}

internal fun rejectDirectoryDescendantTarget(
    sourceShortId: String,
    isDirectory: Boolean,
    targetParentShortId: String,
) {
    if (!isDirectory) return
    require(targetParentShortId != sourceShortId && !targetParentShortId.startsWith("$sourceShortId/")) {
        "Cannot move or copy a directory into itself or a descendant"
    }
}

internal class MutationTarget(
    private val cache: ProviderDocumentCache,
    private val permissions: DocumentPermissionManager,
    private val notifier: DocumentNotifier,
    private val reserved: ReservedDocument,
) {
    fun finishDirectory(
        sourceShortId: String,
        targetRooted: String,
    ) {
        var removed = listOf(sourceShortId)
        safely { removed = cache.removeTree(sourceShortId) }
        safely { retainTarget(cache, reserved) }
        for (oldShortId in removed) {
            safely { permissions.revoke(DocumentIds.getRootedDocumentId(oldShortId)) }
        }
        notifyMovedTree(notifier, removed, sourceShortId, targetRooted)
    }

    fun finishFile(
        sourceShortId: String,
        sourceRooted: String,
        targetRooted: String,
        revokeSource: Boolean,
    ) {
        safely { cache.remove(sourceShortId) }
        safely { retainTarget(cache, reserved) }
        if (revokeSource) {
            safely { permissions.revoke(sourceRooted) }
        }
        safely { notifier.notifyDocument(sourceRooted) }
        safely { notifier.notifyDocument(targetRooted) }
    }

    fun retainAndNotify(targetRooted: String) {
        safely { retainTarget(cache, reserved) }
        safely { notifier.notifyDocument(targetRooted) }
    }
}

internal fun chooseUniqueChild(
    cache: ProviderDocumentCache,
    rootedParent: String,
    safeName: String,
    excludeShortId: String? = null,
): Pair<String, String> {
    var childName = safeName
    var shortId = canonicalTargetId(rootedParent, childName)
    var noConflictId = 2
    while (shortId != excludeShortId && cache.findItem(shortId) != null) {
        childName = "$safeName (${noConflictId++})"
        shortId = canonicalTargetId(rootedParent, childName)
    }
    return childName to shortId
}

private fun canonicalTargetId(
    rootedParent: String,
    childName: String,
): String = DocumentIds.getCanonicalDocumentId(DocumentIds.getTargetByChild(rootedParent, childName))

internal fun reserveUniqueTargetLocked(
    cache: ProviderDocumentCache,
    rootedParent: String,
    safeName: String,
    sourceItem: ListItem?,
    excludeShortId: String? = null,
): ReservedDocument? {
    val (childName, shortId) = chooseUniqueChild(cache, rootedParent, safeName, excludeShortId)
    if (shortId == excludeShortId) {
        return null
    }
    val item =
        ListItem().apply {
            path = DocumentIds.getRclonePath(shortId)
            name = childName
            lastModified = sourceItem?.lastModified ?: System.currentTimeMillis()
            mimeType = sourceItem?.mimeType
            size = sourceItem?.size ?: 0L
            isDir = sourceItem?.isDir == true
        }
    cache.putSticky(shortId, item)
    return ReservedDocument(shortId, childName, item)
}

private fun retainTarget(
    cache: ProviderDocumentCache,
    reserved: ReservedDocument,
) {
    cache.putSticky(reserved.shortId, reserved.item)
}

internal fun notifyMovedTree(
    notifier: DocumentNotifier,
    removedShortIds: List<String>,
    sourceShortId: String,
    targetRootedId: String,
) {
    val source = DocumentIds.getCanonicalDocumentId(sourceShortId)
    val target = DocumentIds.getCanonicalDocumentId(targetRootedId)
    for (rawOldId in removedShortIds.distinct()) {
        val oldId =
            runCatching { DocumentIds.getCanonicalDocumentId(rawOldId) }
                .getOrDefault(rawOldId)
        val newId =
            when {
                oldId == source -> target
                oldId.startsWith("$source/") -> target + oldId.removePrefix(source)
                else -> oldId
            }
        safely { notifier.notifyDocument(DocumentIds.getRootedDocumentId(oldId)) }
        safely { notifier.notifyDocument(DocumentIds.getRootedDocumentId(newId)) }
    }
}

@Suppress("TooGenericExceptionCaught")
internal fun safely(action: () -> Unit) {
    try {
        action()
    } catch (e: Exception) {
        runCatching { FLog.e(TAG, "Provider operation callback failed", e) }
    }
}

internal fun sanitizeName(displayName: String): String {
    if (!displayName.contains("/")) {
        return displayName
    }
    val normalized = displayName.toCharArray()
    for (i in normalized.indices) {
        if (normalized[i] == '/') {
            normalized[i] = '_'
        }
    }
    return String(normalized)
}
