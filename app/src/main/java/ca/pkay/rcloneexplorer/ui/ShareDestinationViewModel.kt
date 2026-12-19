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
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ShareDestinationViewModel(
    private val sortDispatcher: CoroutineDispatcher = Dispatchers.Default,
    now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val directoryObject = DirectoryObject(now)
    private val current = MutableStateFlow(ShareDestinationUiState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<ShareDestinationEffect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow().onEach(::markEffectConsumed)

    private var initialized = false
    private var sortJob: Job? = null
    private var sortGeneration = 0L
    private var replayPendingEffect = false
    private var pendingEffectConsumed = false
    private var pendingLoad: ShareDestinationEffect.LoadDirectory? = null
    private var pendingMakeDirectory: ShareDestinationEffect.MakeDirectory? = null

    fun initialize(initial: ShareDestinationInitialState) {
        if (initialized) return
        initialized = true
        val normalizedPath =
            ShareDestinationLogic.normalizePath(initial.remoteName, initial.path)
        val stack =
            initial.pathStack
                ?.map { ShareDestinationLogic.normalizePath(initial.remoteName, it) }
                ?: ShareDestinationLogic.buildPathStack(initial.remoteName, normalizedPath)
        val breadcrumbs = ShareDestinationLogic.breadcrumbs(initial.remoteName, normalizedPath)
        val restoredItems = initial.items
        if (initial.initialized || restoredItems.isNotEmpty()) {
            directoryObject.set(normalizedPath, restoredItems)
        } else {
            directoryObject.setPath(normalizedPath)
        }
        current.value =
            ShareDestinationUiState(
                remoteName = initial.remoteName,
                currentPath = normalizedPath,
                pathStack = stack,
                breadcrumbs = breadcrumbs,
                items = restoredItems,
                loading = initial.loadDirectory,
                initialized = initial.initialized,
                sortOrder = initial.sortOrder,
                startAtRoot = initial.startAtRoot,
            )
        if (initial.loadDirectory) {
            emitLoadDirectory(
                remoteName = initial.remoteName,
                path = normalizedPath,
                startAtRoot = initial.startAtRoot,
            )
        }
    }

    /** Marks an in-flight view-bound operation for replay after the view is recreated. */
    fun onViewDestroyed() {
        replayPendingEffect = true
    }

    /** Re-emits unfinished listing or folder creation work to a recreated view. */
    fun onViewAvailable() {
        if (!replayPendingEffect) return
        replayPendingEffect = false
        val snapshot = current.value
        val pendingEffect = pendingMakeDirectory ?: pendingLoad
        if (!snapshot.loading || pendingEffect == null || !pendingEffectConsumed) return
        if (pendingEffect is ShareDestinationEffect.LoadDirectory) {
            pendingLoad = pendingEffect
        }
        pendingEffectConsumed = false
        effectsChannel.trySend(pendingEffect)
    }

    private fun markEffectConsumed(effect: ShareDestinationEffect) {
        if (effect == pendingMakeDirectory || effect == pendingLoad) {
            pendingEffectConsumed = true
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
        pendingLoad = null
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
        pendingMakeDirectory = null
        if (pathWhenStarted != snapshot.currentPath) {
            directoryObject.removePathFromCache(pathWhenStarted)
            return
        }
        cancelSort()
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(ShareDestinationEffect.CancelListing)
        emitLoadDirectory(
            remoteName = snapshot.remoteName,
            path = snapshot.currentPath,
            startAtRoot = snapshot.startAtRoot,
        )
    }

    fun onMakeDirectoryCancelled(pathWhenStarted: String) {
        val snapshot = current.value
        pendingMakeDirectory = null
        if (pathWhenStarted != snapshot.currentPath) {
            directoryObject.removePathFromCache(pathWhenStarted)
            return
        }
        cancelSort()
        directoryObject.removePathFromCache(snapshot.currentPath)
        pendingLoad =
            ShareDestinationEffect.LoadDirectory(
                remoteName = snapshot.remoteName,
                path = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            )
        pendingEffectConsumed = true
        current.value = snapshot.copy(loading = true)
    }

    private fun refresh() {
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        cancelSort()
        pendingMakeDirectory = null
        pendingLoad = null
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(ShareDestinationEffect.CancelListing)
        emitLoadDirectory(
            remoteName = snapshot.remoteName,
            path = snapshot.currentPath,
            startAtRoot = snapshot.startAtRoot,
        )
    }

    private fun emitLoadDirectory(
        remoteName: String,
        path: String,
        startAtRoot: Boolean,
        silent: Boolean = false,
    ) {
        val effect =
            ShareDestinationEffect.LoadDirectory(
                remoteName = remoteName,
                path = path,
                startAtRoot = startAtRoot,
                silent = silent,
            )
        pendingLoad = effect
        pendingEffectConsumed = false
        effectsChannel.trySend(effect)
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
        val normalizedPath = ShareDestinationLogic.normalizePath(snapshot.remoteName, path)
        if (snapshot.currentPath == normalizedPath) return
        val stack =
            if (normalizedPath == ShareDestinationLogic.rootPath(snapshot.remoteName)) {
                emptyList()
            } else {
                ShareDestinationLogic.buildPathStack(snapshot.remoteName, normalizedPath)
            }
        navigateTo(normalizedPath, stack)
    }

    private fun navigateTo(
        path: String,
        stack: List<String>,
    ) {
        val snapshot = current.value
        val normalizedPath = ShareDestinationLogic.normalizePath(snapshot.remoteName, path)
        cancelSort()
        pendingMakeDirectory = null
        pendingLoad = null
        effectsChannel.trySend(ShareDestinationEffect.CancelListing)
        val breadcrumbs = ShareDestinationLogic.breadcrumbs(snapshot.remoteName, normalizedPath)
        if (directoryObject.isPathInCache(normalizedPath) && directoryObject.isContentValid(normalizedPath)) {
            directoryObject.restoreFromCache(normalizedPath)
            val cached = directoryObject.directoryContent
            val (sorted, updatedToken) =
                ShareDestinationLogic.sortByLegacyToken(cached, snapshot.sortOrder)
            directoryObject.setContent(sorted, refreshTimestamp = false)
            current.value =
                snapshot.copy(
                    currentPath = normalizedPath,
                    pathStack = stack,
                    breadcrumbs = breadcrumbs,
                    items = sorted,
                    loading = false,
                    initialized = true,
                    sortOrder = updatedToken,
                )
        } else {
            directoryObject.setPath(normalizedPath)
            current.value =
                snapshot.copy(
                    currentPath = normalizedPath,
                    pathStack = stack,
                    breadcrumbs = breadcrumbs,
                    items = emptyList(),
                    loading = true,
                    initialized = false,
                )
            emitLoadDirectory(
                remoteName = snapshot.remoteName,
                path = normalizedPath,
                startAtRoot = snapshot.startAtRoot,
            )
        }
    }

    private fun createFolder(input: String) {
        val snapshot = current.value
        if (pendingMakeDirectory != null) return
        val newPath =
            ShareDestinationLogic.newFolderPath(
                snapshot.remoteName,
                snapshot.currentPath,
                input,
                snapshot.startAtRoot,
            ) ?: return
        pendingLoad = null
        val effect =
            ShareDestinationEffect.MakeDirectory(
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            )
        pendingMakeDirectory = effect
        pendingEffectConsumed = false
        current.value = snapshot.copy(loading = true)
        effectsChannel.trySend(effect)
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
                directoryObject.setContent(sorted, refreshTimestamp = false)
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
        pendingMakeDirectory = null
        pendingLoad = null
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
        emitLoadDirectory(
            remoteName = snapshot.remoteName,
            path = rootPath,
            startAtRoot = root,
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
        effectsChannel.trySend(
            ShareDestinationEffect.DestinationSelected(
                snapshot.currentPath,
                snapshot.startAtRoot,
            ),
        )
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
