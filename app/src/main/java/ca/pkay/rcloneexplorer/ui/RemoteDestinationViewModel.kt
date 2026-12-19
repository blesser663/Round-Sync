@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import androidx.lifecycle.ViewModel
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

internal class RemoteDestinationViewModel(
    now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val directoryObject = DirectoryObject(now)
    private val current = MutableStateFlow(RemoteDestinationUiState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<RemoteDestinationEffect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    private var initialized = false

    fun initialize(initial: RemoteDestinationInitialState) {
        if (initialized) return
        initialized = true
        val root = RemoteDestinationLogic.rootPath(initial.remoteName)
        val stack =
            if (initial.path == root) {
                emptyList()
            } else {
                RemoteDestinationLogic.buildPathStack(initial.remoteName, initial.path)
            }
        val items = RemoteDestinationLogic.sort(initial.items, initial.sortOrder)
        if (items.isEmpty()) {
            directoryObject.setPath(initial.path)
        } else {
            directoryObject.set(initial.path, items)
        }
        current.value =
            RemoteDestinationUiState(
                remoteName = initial.remoteName,
                currentPath = initial.path,
                pathStack = stack,
                items = items,
                loading = initial.loadDirectory,
                previousDirLabel = initial.previousDirLabel?.takeIf { it.trim().isNotEmpty() },
                sortOrder = initial.sortOrder,
                startAtRoot = initial.startAtRoot,
                initialized = items.isNotEmpty(),
            )
        if (initial.loadDirectory) {
            effectsChannel.trySend(
                RemoteDestinationEffect.LoadDirectory(
                    remoteName = initial.remoteName,
                    path = initial.path,
                    startAtRoot = initial.startAtRoot,
                ),
            )
        }
    }

    fun onEvent(event: RemoteDestinationEvent) {
        when (event) {
            RemoteDestinationEvent.Refresh -> refresh()
            is RemoteDestinationEvent.DirectoryClicked -> openDirectory(event.path)
            RemoteDestinationEvent.NavigateUp -> navigateUp()
            RemoteDestinationEvent.Confirm -> confirm()
            RemoteDestinationEvent.Cancel -> effectsChannel.trySend(RemoteDestinationEffect.Dismiss)
            RemoteDestinationEvent.NewFolder -> effectsChannel.trySend(RemoteDestinationEffect.ShowNewFolderDialog)
            is RemoteDestinationEvent.GoToRoot -> goTo(root = true, isSetAsDefault = event.isSetAsDefault)
            is RemoteDestinationEvent.GoToHome -> goTo(root = false, isSetAsDefault = event.isSetAsDefault)
        }
    }

    fun createFolder(input: String) {
        val snapshot = current.value
        val newPath =
            RemoteDestinationLogic.newFolderPath(
                snapshot.remoteName,
                snapshot.currentPath,
                input,
                snapshot.startAtRoot,
            ) ?: return
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(
            RemoteDestinationEffect.MakeDirectory(
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
    }

    fun onDirectoryLoaded(
        path: String,
        items: List<FileItem>?,
    ) {
        val snapshot = current.value
        if (path != snapshot.currentPath) return
        if (items == null) {
            directoryObject.set(snapshot.currentPath, emptyList())
            current.value = snapshot.copy(items = emptyList(), loading = false, initialized = true)
            effectsChannel.trySend(RemoteDestinationEffect.ShowDirectoryError)
        } else {
            val sorted = RemoteDestinationLogic.sort(items, snapshot.sortOrder)
            directoryObject.set(snapshot.currentPath, sorted)
            current.value = snapshot.copy(items = sorted, loading = false, initialized = true)
        }
    }

    fun onMakeDirectoryFinished(pathWhenStarted: String) {
        val snapshot = current.value
        if (pathWhenStarted != snapshot.currentPath) {
            directoryObject.removePathFromCache(pathWhenStarted)
            return
        }
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(RemoteDestinationEffect.CancelListing)
        effectsChannel.trySend(
            RemoteDestinationEffect.LoadDirectory(
                remoteName = snapshot.remoteName,
                path = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
    }

    private fun refresh() {
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(RemoteDestinationEffect.CancelListing)
        effectsChannel.trySend(
            RemoteDestinationEffect.LoadDirectory(
                remoteName = snapshot.remoteName,
                path = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
    }

    private fun openDirectory(path: String) {
        val snapshot = current.value
        val stack = snapshot.pathStack + snapshot.currentPath
        val previousLabel = RemoteDestinationLogic.previousLabelForDirectory(snapshot.currentPath)
        navigateTo(path, stack, previousLabel)
    }

    private fun navigateUp() {
        val snapshot = current.value
        if (snapshot.pathStack.isEmpty()) {
            effectsChannel.trySend(RemoteDestinationEffect.Dismiss)
            return
        }
        val path = snapshot.pathStack.last()
        val stack = snapshot.pathStack.dropLast(1)
        val previousLabel = RemoteDestinationLogic.previousLabel(stack)
        navigateTo(path, stack, previousLabel)
    }

    private fun navigateTo(
        path: String,
        stack: List<String>,
        previousLabel: String?,
    ) {
        val snapshot = current.value
        effectsChannel.trySend(RemoteDestinationEffect.CancelListing)
        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            val sorted = RemoteDestinationLogic.sort(directoryObject.directoryContent, snapshot.sortOrder)
            directoryObject.setContent(sorted, refreshTimestamp = false)
            current.value =
                snapshot.copy(
                    currentPath = path,
                    pathStack = stack,
                    items = sorted,
                    loading = false,
                    previousDirLabel = previousLabel,
                    initialized = true,
                )
        } else {
            directoryObject.setPath(path)
            current.value =
                snapshot.copy(
                    currentPath = path,
                    pathStack = stack,
                    items = emptyList(),
                    loading = true,
                    previousDirLabel = previousLabel,
                    initialized = false,
                )
            effectsChannel.trySend(
                RemoteDestinationEffect.LoadDirectory(
                    remoteName = snapshot.remoteName,
                    path = path,
                    startAtRoot = snapshot.startAtRoot,
                ),
            )
        }
    }

    private fun goTo(
        root: Boolean,
        isSetAsDefault: Boolean,
    ) {
        val snapshot = current.value
        val rootPath = RemoteDestinationLogic.rootPath(snapshot.remoteName)
        directoryObject.clear()
        directoryObject.setPath(rootPath)
        current.value =
            snapshot.copy(
                currentPath = rootPath,
                pathStack = emptyList(),
                items = emptyList(),
                loading = true,
                previousDirLabel = null,
                startAtRoot = root,
                initialized = false,
            )
        effectsChannel.trySend(RemoteDestinationEffect.CancelListing)
        effectsChannel.trySend(
            RemoteDestinationEffect.LoadDirectory(
                remoteName = snapshot.remoteName,
                path = rootPath,
                startAtRoot = root,
            ),
        )
        effectsChannel.trySend(RemoteDestinationEffect.SaveGoToPreference(root, isSetAsDefault))
    }

    private fun confirm() {
        val snapshot = current.value
        effectsChannel.trySend(
            RemoteDestinationEffect.DestinationSelected(
                snapshot.currentPath,
                snapshot.startAtRoot,
            ),
        )
        effectsChannel.trySend(RemoteDestinationEffect.Dismiss)
    }
}
