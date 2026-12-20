package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import android.util.Base64
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import java.security.SecureRandom

internal data class RemoteFolderPickerThumbnailParams(
    val auth: String,
    val port: Int,
) {
    companion object {
        const val DEFAULT_PORT = 29179

        fun create(
            allocatePort: (Int, Boolean) -> Int,
            randomBytes: (ByteArray) -> Unit = { bytes -> SecureRandom().nextBytes(bytes) },
        ): RemoteFolderPickerThumbnailParams {
            val values = ByteArray(16)
            randomBytes(values)
            val auth =
                Base64.encodeToString(
                    values,
                    Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE,
                )
            return RemoteFolderPickerThumbnailParams(
                auth = auth,
                port = allocatePort(DEFAULT_PORT, true),
            )
        }
    }
}

data class RemoteFolderPickerBreadcrumb(
    val title: String,
    val path: String,
)

data class RemoteFolderPickerRestoredState(
    val path: String? = null,
    val items: List<FileItem>? = null,
    val searchMode: Boolean = false,
    val searchString: String? = null,
    val selectedItems: List<FileItem> = emptyList(),
    val startAtRoot: Boolean? = null,
)

data class RemoteFolderPickerStartState(
    val remoteName: String,
    val remoteDisplayName: String,
    val initialPath: String = "",
    val sortOrder: Int = 0,
    val startAtRoot: Boolean = false,
    val restored: RemoteFolderPickerRestoredState? = null,
    val loadDirectory: Boolean = true,
)

data class RemoteFolderPickerSnapshot(
    val path: String,
    val items: List<FileItem>,
    val searchMode: Boolean,
    val searchString: String?,
    val selectedItems: List<FileItem>,
    val startAtRoot: Boolean,
)

data class RemoteFolderPickerHostState(
    val searchMode: Boolean = false,
    val searchQuery: String = "",
)

sealed interface RemoteFolderPickerEffect {
    data class LoadDirectory(
        val remoteName: String,
        val path: String,
        val startAtRoot: Boolean,
        val silent: Boolean,
    ) : RemoteFolderPickerEffect

    data object CancelListing : RemoteFolderPickerEffect

    data class DirectorySelected(
        val path: String,
    ) : RemoteFolderPickerEffect

    data object ShowDirectoryError : RemoteFolderPickerEffect

    data object ShowNewFolderDialog : RemoteFolderPickerEffect

    data class MakeDirectory(
        val newPath: String,
        val pathWhenStarted: String,
    ) : RemoteFolderPickerEffect

    data class SaveSortOrder(
        val sortOrder: Int,
    ) : RemoteFolderPickerEffect

    data class SaveGoToPreference(
        val startAtRoot: Boolean,
        val isSetAsDefault: Boolean,
    ) : RemoteFolderPickerEffect

    data object FolderCreated : RemoteFolderPickerEffect

    data object FolderCreationFailed : RemoteFolderPickerEffect
}

/** Pure remote folder picker path, search and restoration rules shared with unit tests. */
internal object RemoteFolderPickerLogic {
    fun rootPath(remoteName: String): String = "//$remoteName"

    fun normalizePath(
        remoteName: String,
        rawPath: String?,
    ): String {
        val segments = rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        val relative =
            if (segments.firstOrNull() == remoteName) {
                segments.drop(1)
            } else {
                segments
            }
        return canonicalPath(remoteName, relative.joinToString("/"))
    }

    /** Resolves a path relative to the remote root, or an already canonical root path. */
    fun canonicalPath(
        remoteName: String,
        rawPath: String?,
    ): String {
        val root = rootPath(remoteName)
        val raw = rawPath.orEmpty()
        if (raw == root) return root
        val prefix = "$root/"
        val relative =
            when {
                raw.startsWith(prefix) -> raw.removePrefix(prefix)
                else -> raw.trimStart('/')
            }
        val segments = relative.split('/').filter { it.isNotEmpty() }
        return if (segments.isEmpty()) root else "$root/${segments.joinToString("/")}"
    }

    /** Rclone expects the root sentinel for root and a relative path for descendants. */
    fun listingPath(
        remoteName: String,
        path: String,
    ): String {
        val root = rootPath(remoteName)
        val prefix = "$root/"
        return if (path.startsWith(prefix)) path.removePrefix(prefix) else path
    }

    /**
     * Rclone makeDirectory renders relative paths from the remote home, or absolute
     * paths from the filesystem root when the picker is in SFTP root mode.
     */
    fun makeDirectoryPath(
        remoteName: String,
        path: String,
        startAtRoot: Boolean = false,
    ): String {
        val root = rootPath(remoteName)
        val prefix = "$root/"
        val relative =
            if (path.startsWith(prefix)) {
                path.removePrefix(prefix)
            } else {
                path.trimStart('/')
            }
        return if (startAtRoot) "/$relative" else relative
    }

    /**
     * Matches the legacy picker result contract: the remote root resolves to
     * `/remoteName`, while descendants are relative to the remote (`/rest`).
     * Paths whose first segment equals the remote name keep the canonical
     * `//remote/...` form so they cannot collide with the legacy root result or
     * be misread as prefixed by the remote name during restoration.
     */
    fun resultPath(
        remoteName: String,
        currentPath: String,
        startAtRoot: Boolean = false,
    ): String {
        val root = rootPath(remoteName)
        val normalized = canonicalPath(remoteName, currentPath)
        if (normalized == root) return if (startAtRoot) "/" else "/$remoteName"
        val relative = normalized.removePrefix("$root/")
        return if (relative == remoteName || relative.startsWith("$remoteName/")) {
            normalized
        } else {
            "/$relative"
        }
    }

    fun newFolderPath(
        remoteName: String,
        currentPath: String,
        input: String,
    ): String? {
        if (input.trim().isEmpty()) return null
        val base = canonicalPath(remoteName, currentPath)
        return "$base/$input"
    }

    fun buildPathStack(
        remoteName: String,
        path: String,
    ): List<String> {
        val root = rootPath(remoteName)
        val prefix = "$root/"
        val stack = mutableListOf<String>()
        if (path.startsWith(prefix)) {
            val segments = path.removePrefix(prefix).split('/').filter { it.isNotEmpty() }
            if (segments.isNotEmpty()) {
                stack.add(root)
                var current = root
                for (index in 0 until segments.size - 1) {
                    current = "$current/${segments[index]}"
                    stack.add(current)
                }
            }
        }
        return stack
    }

    fun breadcrumbs(
        remoteName: String,
        remoteDisplayName: String,
        path: String,
    ): List<RemoteFolderPickerBreadcrumb> {
        val root = rootPath(remoteName)
        val crumbs = mutableListOf(RemoteFolderPickerBreadcrumb(remoteDisplayName, root))
        val prefix = "$root/"
        if (!path.startsWith(prefix)) return crumbs
        var current = root
        for (segment in path.removePrefix(prefix).split('/')) {
            if (segment.isEmpty()) continue
            current = "$current/$segment"
            crumbs.add(RemoteFolderPickerBreadcrumb(segment, current))
        }
        return crumbs
    }

    fun filterItems(
        items: List<FileItem>,
        search: String,
    ): List<FileItem> = DirectoryOrganizer.filter(items, search)
}

internal object RemoteFolderPickerStateBundle {
    private const val SAVED_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
    private const val SAVED_CONTENT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
    private const val SAVED_SEARCH_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
    private const val SAVED_SEARCH_STRING = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
    private const val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
    private const val SAVED_START_AT_BOOT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"

    fun write(
        outState: Bundle,
        snapshot: RemoteFolderPickerSnapshot,
    ) {
        outState.putString(SAVED_PATH, snapshot.path)
        outState.putParcelableArrayList(SAVED_CONTENT, ArrayList(snapshot.items))
        outState.putBoolean(SAVED_SEARCH_MODE, snapshot.searchMode)
        if (snapshot.searchMode && snapshot.searchString != null) {
            outState.putString(SAVED_SEARCH_STRING, snapshot.searchString)
        }
        if (snapshot.selectedItems.isNotEmpty()) {
            outState.putParcelableArrayList(SAVED_SELECTED_ITEMS, ArrayList(snapshot.selectedItems))
        }
        outState.putBoolean(SAVED_START_AT_BOOT, snapshot.startAtRoot)
    }

    @Suppress("DEPRECATION")
    fun read(outState: Bundle?): RemoteFolderPickerRestoredState? =
        outState?.getString(SAVED_PATH)?.let { path ->
            val items =
                if (outState.containsKey(SAVED_CONTENT)) {
                    outState.getParcelableArrayList<FileItem>(SAVED_CONTENT) ?: emptyList()
                } else {
                    null
                }
            RemoteFolderPickerRestoredState(
                path = path,
                items = items,
                searchMode = outState.getBoolean(SAVED_SEARCH_MODE, false),
                searchString = outState.getString(SAVED_SEARCH_STRING),
                selectedItems =
                    outState.getParcelableArrayList<FileItem>(SAVED_SELECTED_ITEMS).orEmpty(),
                startAtRoot =
                    if (outState.containsKey(SAVED_START_AT_BOOT)) {
                        outState.getBoolean(SAVED_START_AT_BOOT)
                    } else {
                        null
                    },
            )
        }

    fun removeContent(outState: Bundle) {
        outState.remove(SAVED_CONTENT)
    }
}
