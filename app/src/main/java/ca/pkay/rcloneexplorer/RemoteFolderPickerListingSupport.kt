package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import java.util.Locale

internal data class PickerPreparedDirectory(
    val sorted: List<FileItem>,
    val visible: List<FileItem>,
    val sortOrder: Int,
)

internal data class PickerSortSelection(
    val sortById: Int,
    val sortOrderId: Int,
    val fallbackSortOrder: Int,
)

internal data class PickerListingRequest(
    val source: List<FileItem>,
    val explicitSelection: PickerSortSelection?,
    val initialQuery: String?,
    val sortOrder: Int,
    val sortOnLoad: Boolean,
)

internal object RemoteFolderPickerListingSupport {
    private val indexLock = Any()
    private var searchIndex: DirectoryOrganizer.SearchKeyIndex<FileItem>? = null

    fun queryFor(state: RemoteFolderPickerViewModel.UiState): String? =
        if (state.searchMode) state.searchString.orEmpty() else null

    fun prepareListing(
        request: PickerListingRequest,
        cancellationCheck: () -> Unit,
    ): Pair<List<FileItem>, PickerPreparedDirectory> {
        cancellationCheck()
        val items = request.source.toList()
        val prepared =
            when {
                request.explicitSelection != null -> {
                    sortForSelection(items, request.explicitSelection, request.initialQuery, cancellationCheck)
                }

                request.sortOnLoad -> {
                    prepareSorted(items, request.sortOrder, request.initialQuery, cancellationCheck)
                }

                else -> {
                    PickerPreparedDirectory(
                        sorted = items,
                        visible = filterList(items, request.initialQuery, cancellationCheck),
                        sortOrder = request.sortOrder,
                    )
                }
            }
        return items to prepared
    }

    fun sortForSelection(
        source: List<FileItem>,
        selection: PickerSortSelection,
        query: String?,
        cancellationCheck: () -> Unit,
    ): PickerPreparedDirectory {
        cancellationCheck()
        val mutable = source.toMutableList()
        val updatedSortOrder =
            ExplorerSorting.sortByDialogSelection(
                mutable,
                selection.sortById,
                selection.sortOrderId,
            )
        val sorted = mutable.toList()
        return PickerPreparedDirectory(
            sorted = sorted,
            visible = filterList(sorted, query, cancellationCheck),
            sortOrder = updatedSortOrder ?: selection.fallbackSortOrder,
        )
    }

    fun prepareSorted(
        source: List<FileItem>,
        sortOrder: Int,
        query: String?,
        cancellationCheck: () -> Unit,
    ): PickerPreparedDirectory {
        cancellationCheck()
        val mutable = source.toMutableList()
        val updatedSortOrder = ExplorerSorting.sortCurrent(mutable, sortOrder)
        val sorted = mutable.toList()
        return PickerPreparedDirectory(
            sorted = sorted,
            visible = filterList(sorted, query, cancellationCheck),
            sortOrder = updatedSortOrder,
        )
    }

    fun filterList(
        source: List<FileItem>,
        query: String?,
        cancellationCheck: () -> Unit,
    ): List<FileItem> {
        if (query.isNullOrEmpty()) return ArrayList(source)
        val index = searchIndexFor(source, cancellationCheck)
        return index.filter(query, cancellationCheck)
    }

    fun searchIndexFor(
        source: List<FileItem>,
        cancellationCheck: () -> Unit,
    ): DirectoryOrganizer.SearchKeyIndex<FileItem> {
        synchronized(indexLock) {
            val locale = Locale.getDefault()
            val cached = searchIndex
            if (cached != null && cached.locale == locale && sameItems(cached.items, source)) {
                return cached
            }
            val built = DirectoryOrganizer.searchIndex(source, locale, cancellationCheck)
            searchIndex = built
            return built
        }
    }

    fun sameItems(
        left: List<FileItem>,
        right: List<FileItem>,
    ): Boolean =
        left === right ||
            (
                left.size == right.size &&
                    left.indices.all { index -> left[index] === right[index] }
            )
}
