@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ShareDestinationViewModel(
    private val sortDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val directoryObject = DirectoryObject()
    private val current = MutableStateFlow(ShareDestinationUiState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<ShareDestinationEffect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    private var initialized = false
    private var sortJob: Job? = null
    private var sortGeneration = 0L

    fun initialize(initial: ShareDestinationInitialState) {
        if (initialized) return
        initialized = true
        val stack =
            initial.pathStack
                ?: ShareDestinationLogic.buildPathStack(initial.remoteName, initial.path)
        val breadcrumbs = ShareDestinationLogic.breadcrumbs(initial.remoteName, initial.path)
        val restoredItems = initial.items
        if (restoredItems.isEmpty()) {
            directoryObject.setPath(initial.path)
        } else {
            directoryObject.set(initial.path, restoredItems)
        }
        current.value =
            ShareDestinationUiState(
                remoteName = initial.remoteName,
                currentPath = initial.path,
                pathStack = stack,
                breadcrumbs = breadcrumbs,
                items = restoredItems,
                loading = initial.loadDirectory,
                initialized = restoredItems.isNotEmpty(),
                sortOrder = initial.sortOrder,
                startAtRoot = initial.startAtRoot,
            )
        if (initial.loadDirectory) {
            effectsChannel.trySend(
                ShareDestinationEffect.LoadDirectory(
                    remoteName = initial.remoteName,
                    path = initial.path,
                    startAtRoot = initial.startAtRoot,
                ),
            )
        }
    }

    fun onEvent(event: ShareDestinationEvent) {
        when (event) {
            ShareDestinationEvent.Refresh -> refresh()
            is ShareDestinationEvent.DirectoryClicked -> openDirectory(event.path)
            ShareDestinationEvent.NavigateUp -> navigateUp()
            is ShareDestinationEvent.BreadcrumbClicked -> navigateToBreadcrumb(event.path)
            ShareDestinationEvent.Confirm -> confirm()
            ShareDestinationEvent.Cancel -> effectsChannel.trySend(ShareDestinationEffect.Finish)
            ShareDestinationEvent.NewFolder -> effectsChannel.trySend(ShareDestinationEffect.ShowNewFolderDialog)
            is ShareDestinationEvent.NewFolderNameSubmitted -> createFolder(event.input)
            is ShareDestinationEvent.SortSelected -> sortSelected(event.sortById, event.sortOrderId)
            is ShareDestinationEvent.GoToRoot -> goTo(root = true, isSetAsDefault = event.isSetAsDefault)
            is ShareDestinationEvent.GoToHome -> goTo(root = false, isSetAsDefault = event.isSetAsDefault)
        }
    }

    fun onBackPressed(): Boolean {
        if (current.value.pathStack.isEmpty()) return false
        onEvent(ShareDestinationEvent.NavigateUp)
        return true
    }

    fun onDirectoryLoaded(
        path: String,
        items: List<FileItem>?,
    ) {
        val snapshot = current.value
        if (path != snapshot.currentPath) return
        cancelSort()
        if (items == null) {
            val (_, updatedToken) =
                ShareDestinationLogic.sortByLegacyToken(emptyList<FileItem>(), snapshot.sortOrder)
            directoryObject.set(snapshot.currentPath, emptyList())
            current.value =
                snapshot.copy(
                    items = emptyList(),
                    loading = false,
                    initialized = true,
                    sortOrder = updatedToken,
                )
            effectsChannel.trySend(ShareDestinationEffect.ShowDirectoryError)
            return
        }
        val generation = sortGeneration
        sortJob =
            viewModelScope.launch {
                val (sorted, updatedToken) =
                    withContext(sortDispatcher) {
                        ShareDestinationLogic.sortByLegacyToken(items, snapshot.sortOrder)
                    }
                if (generation != sortGeneration) return@launch
                val latest = current.value
                if (latest.currentPath != path) return@launch
                directoryObject.set(path, sorted)
                current.value =
                    latest.copy(
                        items = sorted,
                        loading = false,
                        initialized = true,
                        sortOrder = updatedToken,
                    )
            }
    }

    fun onMakeDirectoryFinished(pathWhenStarted: String) {
        val snapshot = current.value
        if (pathWhenStarted != snapshot.currentPath) {
            directoryObject.removePathFromCache(pathWhenStarted)
            return
        }
        cancelSort()
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(ShareDestinationEffect.CancelListing)
        effectsChannel.trySend(
            ShareDestinationEffect.LoadDirectory(
                remoteName = snapshot.remoteName,
                path = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
    }

    private fun refresh() {
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        cancelSort()
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(ShareDestinationEffect.CancelListing)
        effectsChannel.trySend(
            ShareDestinationEffect.LoadDirectory(
                remoteName = snapshot.remoteName,
                path = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
    }

    private fun openDirectory(path: String) {
        val snapshot = current.value
        val stack = snapshot.pathStack + snapshot.currentPath
        navigateTo(path, stack)
    }

    private fun navigateUp() {
        val snapshot = current.value
        if (snapshot.pathStack.isEmpty()) return
        val path = snapshot.pathStack.last()
        val stack = snapshot.pathStack.dropLast(1)
        navigateTo(path, stack)
    }

    private fun navigateToBreadcrumb(path: String) {
        val snapshot = current.value
        if (snapshot.currentPath == path) return
        val stack =
            if (path == ShareDestinationLogic.rootPath(snapshot.remoteName)) {
                emptyList()
            } else {
                ShareDestinationLogic.buildPathStack(snapshot.remoteName, path)
            }
        navigateTo(path, stack)
    }

    private fun navigateTo(
        path: String,
        stack: List<String>,
    ) {
        val snapshot = current.value
        cancelSort()
        effectsChannel.trySend(ShareDestinationEffect.CancelListing)
        val breadcrumbs = ShareDestinationLogic.breadcrumbs(snapshot.remoteName, path)
        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            val cached = directoryObject.directoryContent.toList()
            val (sorted, updatedToken) =
                ShareDestinationLogic.sortByLegacyToken(cached, snapshot.sortOrder)
            directoryObject.setContent(sorted)
            current.value =
                snapshot.copy(
                    currentPath = path,
                    pathStack = stack,
                    breadcrumbs = breadcrumbs,
                    items = sorted,
                    loading = false,
                    initialized = true,
                    sortOrder = updatedToken,
                )
        } else {
            directoryObject.setPath(path)
            current.value =
                snapshot.copy(
                    currentPath = path,
                    pathStack = stack,
                    breadcrumbs = breadcrumbs,
                    items = emptyList(),
                    loading = true,
                    initialized = false,
                )
            effectsChannel.trySend(
                ShareDestinationEffect.LoadDirectory(
                    remoteName = snapshot.remoteName,
                    path = path,
                    startAtRoot = snapshot.startAtRoot,
                ),
            )
        }
    }

    private fun createFolder(input: String) {
        val snapshot = current.value
        val newPath =
            ShareDestinationLogic.newFolderPath(snapshot.remoteName, snapshot.currentPath, input)
                ?: return
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(
            ShareDestinationEffect.MakeDirectory(
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
            ),
        )
    }

    private fun sortSelected(
        sortById: Int,
        sortOrderId: Int,
    ) {
        val snapshot = current.value
        if (snapshot.items.isEmpty()) return
        cancelSort()
        val generation = sortGeneration
        sortJob =
            viewModelScope.launch {
                val (sorted, updatedToken) =
                    withContext(sortDispatcher) {
                        ShareDestinationLogic.sortByDialogSelection(snapshot.items, sortById, sortOrderId)
                    }
                if (generation != sortGeneration) return@launch
                val latest = current.value
                if (latest.currentPath != snapshot.currentPath) return@launch
                val nextSortOrder = updatedToken ?: latest.sortOrder
                directoryObject.setContent(sorted)
                current.value =
                    latest.copy(
                        items = sorted,
                        sortOrder = nextSortOrder,
                    )
                effectsChannel.trySend(ShareDestinationEffect.SaveSortOrder(nextSortOrder))
            }
    }

    private fun goTo(
        root: Boolean,
        isSetAsDefault: Boolean,
    ) {
        val snapshot = current.value
        val rootPath = ShareDestinationLogic.rootPath(snapshot.remoteName)
        cancelSort()
        directoryObject.clear()
        directoryObject.setPath(rootPath)
        current.value =
            snapshot.copy(
                currentPath = rootPath,
                pathStack = emptyList(),
                breadcrumbs = ShareDestinationLogic.breadcrumbs(snapshot.remoteName, rootPath),
                items = emptyList(),
                loading = true,
                initialized = false,
                startAtRoot = root,
            )
        effectsChannel.trySend(ShareDestinationEffect.CancelListing)
        effectsChannel.trySend(
            ShareDestinationEffect.LoadDirectory(
                remoteName = snapshot.remoteName,
                path = rootPath,
                startAtRoot = root,
            ),
        )
        effectsChannel.trySend(
            ShareDestinationEffect.SaveGoToPreference(
                startAtRoot = root,
                isSetAsDefault = isSetAsDefault,
            ),
        )
    }

    private fun confirm() {
        val snapshot = current.value
        effectsChannel.trySend(ShareDestinationEffect.DestinationSelected(snapshot.currentPath))
    }

    private fun cancelSort() {
        sortJob?.cancel()
        sortJob = null
        sortGeneration++
    }

    override fun onCleared() {
        cancelSort()
        super.onCleared()
    }
}
