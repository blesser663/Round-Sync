package ca.pkay.rcloneexplorer

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerError
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerListing
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerListingError
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerLogic
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
private const val FILE_PICKER_TAG = "FilePickerViewModel"

internal interface FilePickerSortPreference {
    fun read(): Int

    fun write(sortOrder: Int)
}

private class SharedPreferencesSortPreference(
    application: Application,
) : FilePickerSortPreference {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(application)

    override fun read(): Int = preferences.getInt(SHARED_PREFS_SORT_ORDER, SortOrder.ALPHA_ASCENDING)

    override fun write(sortOrder: Int) {
        preferences
            .edit()
            .putInt(SHARED_PREFS_SORT_ORDER, sortOrder)
            .apply()
    }
}

private sealed interface ListingResult {
    data class Success(
        val listing: FilePickerListing,
    ) : ListingResult

    data class Failure(
        val path: String,
    ) : ListingResult

    data object Ignored : ListingResult
}

private data class InitializationOutcome(
    val state: FilePickerState,
    val result: ListingResult,
    val selectedPaths: List<String>,
)

private fun matchesRoot(
    path: String?,
    root: String,
): Boolean =
    when {
        path == null -> {
            false
        }

        path == root -> {
            true
        }

        else -> {
            val prefix = if (root.endsWith("/")) root else "$root/"
            path.startsWith(prefix)
        }
    }

private fun resolveStorageRoots(
    destinationPickerType: Boolean,
    storageRootsProvider: (Boolean) -> List<String>,
    fallbackRootProvider: () -> String,
): List<String> {
    val discovered =
        try {
            storageRootsProvider(destinationPickerType).toList()
        } catch (e: IOException) {
            FLog.w(FILE_PICKER_TAG, "Failed to discover storage roots", e)
            emptyList()
        } catch (e: SecurityException) {
            FLog.w(FILE_PICKER_TAG, "Failed to discover storage roots", e)
            emptyList()
        }
    return discovered.ifEmpty { listOf(fallbackRootProvider()) }
}

private fun createDirectory(
    parent: String,
    name: String,
): Boolean =
    try {
        File(parent, name).mkdir()
    } catch (e: SecurityException) {
        FLog.w(FILE_PICKER_TAG, "Failed to create folder '$name' in '$parent'", e)
        false
    }

private class FilePickerLoadEnvironment(
    val ioDispatcher: CoroutineDispatcher,
    val directoryLister: (String) -> List<FilePickerEntry>?,
    val storageRootsProvider: (Boolean) -> List<String>,
    val sortPreference: FilePickerSortPreference,
)

private class FilePickerLoader(
    private val current: MutableStateFlow<FilePickerState>,
    private val effects: Channel<FilePickerViewModel.Effect>,
    private val scope: CoroutineScope,
    private val environment: FilePickerLoadEnvironment,
) {
    private var requestGeneration = 0L
    private var loadJob: Job? = null

    fun initialize(
        destinationPickerType: Boolean,
        savedPath: String?,
        savedSelection: List<String>?,
        startingState: FilePickerState,
    ) {
        val generation = nextRequestGeneration()
        loadJob =
            scope.launch {
                val outcome =
                    withContext(environment.ioDispatcher) {
                        resolveInitial(
                            destinationPickerType,
                            savedPath,
                            savedSelection,
                            startingState,
                        )
                    }
                if (generation != requestGeneration) return@launch
                applyInitialResult(outcome)
            }
    }

    fun startDirectoryLoad(target: FilePickerState) {
        val generation = nextRequestGeneration()
        val path = target.currentPath
        val sortOrder = target.sortOrder
        val started =
            target.copy(
                entries = emptyList(),
                selectedPaths = emptyList(),
                listingError = null,
                isLoading = true,
                error = null,
            )
        current.value = started
        loadJob =
            scope.launch {
                val result = withContext(environment.ioDispatcher) { loadListing(path, sortOrder) }
                if (generation != requestGeneration) return@launch
                applyListingResult(started, result)
            }
    }

    fun startSort(
        snapshot: FilePickerState,
        field: SortField,
        ascending: Boolean,
    ) {
        if (!snapshot.actionsEnabled) return
        val sortOrder = FilePickerLogic.sortOrderFor(field, ascending)
        environment.sortPreference.write(sortOrder)
        val generation = nextRequestGeneration()
        val path = snapshot.currentPath
        current.value = snapshot.copy(sortOrder = sortOrder)
        val entries = snapshot.entries
        loadJob =
            scope.launch {
                val listing =
                    withContext(environment.ioDispatcher) {
                        FilePickerLogic.sortListingBySelection(entries, field, ascending)
                    }
                if (generation != requestGeneration || current.value.currentPath != path) {
                    return@launch
                }
                current.value =
                    current.value.copy(
                        entries = listing.entries,
                        sortOrder = listing.sortOrder,
                    )
            }
    }

    fun startCreateFolder(
        snapshot: FilePickerState,
        name: String,
    ) {
        if (!snapshot.actionsEnabled || name.trim().isEmpty()) return
        val generation = nextRequestGeneration()
        val path = snapshot.currentPath
        val sortOrder = snapshot.sortOrder
        val started = snapshot.copy(isLoading = true, error = null)
        current.value = started
        loadJob =
            scope.launch {
                val result =
                    withContext(environment.ioDispatcher) {
                        loadListing(
                            path = path,
                            sortOrder = sortOrder,
                            before = { createDirectory(path, name) },
                        )
                    }
                if (generation != requestGeneration) return@launch
                when (result) {
                    is ListingResult.Success -> {
                        current.value =
                            current.value.copy(
                                entries = result.listing.entries,
                                selectedPaths = emptyList(),
                                sortOrder = result.listing.sortOrder,
                                listingError = null,
                                isLoading = false,
                                error = null,
                            )
                    }

                    is ListingResult.Failure -> {
                        current.value =
                            current.value.copy(
                                entries = emptyList(),
                                selectedPaths = emptyList(),
                                listingError = FilePickerListingError.STORAGE_UNAVAILABLE,
                                isLoading = false,
                                error = FilePickerError(result.path),
                            )
                        effects.trySend(FilePickerViewModel.Effect.ShowDirectoryError)
                    }

                    ListingResult.Ignored -> {
                        current.value =
                            current.value.copy(
                                isLoading = false,
                                error = snapshot.error,
                                listingError = snapshot.listingError,
                            )
                    }
                }
            }
    }

    private fun nextRequestGeneration(): Long {
        requestGeneration += 1
        loadJob?.cancel()
        loadJob = null
        return requestGeneration
    }

    private fun resolveInitial(
        destinationPickerType: Boolean,
        savedPath: String?,
        savedSelection: List<String>?,
        startingState: FilePickerState,
    ): InitializationOutcome {
        val roots = environment.storageRootsProvider(destinationPickerType).toList()
        val initialRoot = roots.first()
        val matchedRoot = roots.firstOrNull { matchesRoot(savedPath, it) }
        val root = matchedRoot ?: initialRoot
        val currentPath = savedPath?.takeIf { matchesRoot(it, root) } ?: root
        val restoredSelection =
            if (savedPath != null && matchedRoot == null) {
                emptyList()
            } else {
                savedSelection.orEmpty()
            }
        val sortOrder = environment.sortPreference.read()
        val base =
            startingState.copy(
                rootPath = root,
                currentPath = currentPath,
                storageRoots = roots,
                sortOrder = sortOrder,
                selectedPaths = emptyList(),
                listingError = null,
                isLoading = true,
                error = null,
            )
        return InitializationOutcome(
            state = base,
            result = loadListing(currentPath, sortOrder),
            selectedPaths = restoredSelection,
        )
    }

    private fun applyInitialResult(outcome: InitializationOutcome) {
        when (val result = outcome.result) {
            is ListingResult.Success -> {
                val listedPaths = result.listing.entries.mapTo(HashSet()) { it.path }
                current.value =
                    outcome.state.copy(
                        entries = result.listing.entries,
                        selectedPaths = outcome.selectedPaths.filter { it in listedPaths },
                        sortOrder = result.listing.sortOrder,
                        listingError = null,
                        isLoading = false,
                        error = null,
                    )
            }

            is ListingResult.Failure -> {
                current.value =
                    outcome.state.copy(
                        entries = emptyList(),
                        selectedPaths = emptyList(),
                        listingError = FilePickerListingError.STORAGE_UNAVAILABLE,
                        isLoading = false,
                        error = FilePickerError(result.path),
                    )
                effects.trySend(FilePickerViewModel.Effect.ShowDirectoryError)
            }

            ListingResult.Ignored -> {
                current.value =
                    outcome.state.copy(
                        entries = emptyList(),
                        selectedPaths = emptyList(),
                        isLoading = false,
                    )
            }
        }
    }

    private fun applyListingResult(
        started: FilePickerState,
        result: ListingResult,
    ) {
        when (result) {
            is ListingResult.Success -> {
                current.value =
                    started.copy(
                        entries = result.listing.entries,
                        sortOrder = result.listing.sortOrder,
                        listingError = null,
                        isLoading = false,
                        error = null,
                    )
            }

            is ListingResult.Failure -> {
                current.value =
                    started.copy(
                        entries = emptyList(),
                        selectedPaths = emptyList(),
                        listingError = FilePickerListingError.STORAGE_UNAVAILABLE,
                        isLoading = false,
                        error = FilePickerError(result.path),
                    )
                effects.trySend(FilePickerViewModel.Effect.ShowDirectoryError)
            }

            ListingResult.Ignored -> {
                current.value = started.copy(isLoading = false)
            }
        }
    }

    private fun loadListing(
        path: String,
        sortOrder: Int,
        before: (() -> Boolean)? = null,
    ): ListingResult =
        try {
            if (before != null && !before()) {
                ListingResult.Ignored
            } else {
                val entries = environment.directoryLister(path)
                if (entries == null) {
                    ListingResult.Failure(path)
                } else {
                    ListingResult.Success(FilePickerLogic.sortListing(entries, sortOrder))
                }
            }
        } catch (e: IOException) {
            FLog.w(FILE_PICKER_TAG, "Failed to list directory '$path'", e)
            ListingResult.Failure(path)
        } catch (e: SecurityException) {
            FLog.w(FILE_PICKER_TAG, "Failed to list directory '$path'", e)
            ListingResult.Failure(path)
        }
}

@Suppress("TooManyFunctions")
class FilePickerViewModel internal constructor(
    application: Application,
    private val sortPreference: FilePickerSortPreference,
    lister: (String) -> List<FilePickerEntry>? = FilePickerLogic::listDirectoryOrNull,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    storageRootsProvider: (Boolean) -> List<String> = { destination ->
        FilePickerStorage.discover(application, destination)
    },
    fallbackRootProvider: () -> String = {
        Environment.getExternalStorageDirectory().absolutePath
    },
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, SharedPreferencesSortPreference(application))

    sealed interface Effect {
        data class ReturnDestination(
            val path: String,
        ) : Effect

        data class ReturnSelection(
            val paths: List<String>,
        ) : Effect

        data object NothingSelected : Effect

        data object ShowDirectoryError : Effect
    }

    private val current = MutableStateFlow(FilePickerState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<Effect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    private var initialized = false
    private val loader =
        FilePickerLoader(
            current = current,
            effects = effectsChannel,
            scope = viewModelScope,
            environment =
                FilePickerLoadEnvironment(
                    ioDispatcher = ioDispatcher,
                    directoryLister = lister,
                    storageRootsProvider = { destination ->
                        resolveStorageRoots(destination, storageRootsProvider, fallbackRootProvider)
                    },
                    sortPreference = sortPreference,
                ),
        )

    fun initialize(
        destinationPickerType: Boolean,
        savedPath: String?,
        savedSelection: List<String>?,
    ) {
        if (initialized) return
        initialized = true
        val startingPath = savedPath.orEmpty()
        val startingState =
            FilePickerState(
                rootPath = startingPath,
                currentPath = startingPath,
                destinationPickerType = destinationPickerType,
                selectedPaths = emptyList(),
                isLoading = true,
            )
        current.value = startingState
        loader.initialize(destinationPickerType, savedPath, savedSelection, startingState)
    }

    fun openDirectory(path: String) {
        loader.startDirectoryLoad(FilePickerLogic.beginDirectoryLoad(current.value, currentPath = path))
    }

    fun navigateTo(path: String) {
        val state = current.value
        val target = FilePickerLogic.navigationTarget(state, path) ?: return
        loader.startDirectoryLoad(FilePickerLogic.beginDirectoryLoad(state, currentPath = target))
    }

    fun navigateUp() {
        val state = current.value
        val parent = FilePickerLogic.parentPath(state) ?: return
        loader.startDirectoryLoad(FilePickerLogic.beginDirectoryLoad(state, currentPath = parent))
    }

    fun switchStorage(path: String) {
        val state = current.value
        if (!initialized || !state.actionsEnabled) return
        loader.startDirectoryLoad(
            FilePickerLogic.beginDirectoryLoad(state, rootPath = path, currentPath = path),
        )
    }

    fun retry() {
        val state = current.value
        val failed = state.listingError != null || state.error != null
        val canRetry =
            initialized &&
                !state.isLoading &&
                failed &&
                state.currentPath.isNotEmpty()
        if (!canRetry) return
        loader.startDirectoryLoad(
            FilePickerLogic.beginDirectoryLoad(state, currentPath = state.currentPath),
        )
    }

    fun toggleSelection(path: String) {
        if (!initialized || !current.value.actionsEnabled) return
        current.value = FilePickerLogic.toggleSelection(current.value, path)
    }

    fun toggleSelectAll() {
        if (!initialized || !current.value.actionsEnabled) return
        current.value = FilePickerLogic.toggleSelectAll(current.value)
    }

    fun sortBySelection(
        field: SortField,
        ascending: Boolean,
    ) {
        if (!initialized || !current.value.actionsEnabled) return
        loader.startSort(current.value, field, ascending)
    }

    fun createFolder(name: String) {
        if (!initialized || !current.value.actionsEnabled) return
        loader.startCreateFolder(current.value, name)
    }

    fun complete() {
        val state = current.value
        if (!initialized || !state.actionsEnabled) return
        val selectedPaths = FilePickerLogic.selectedEntryPaths(state)
        when {
            state.destinationPickerType -> {
                effectsChannel.trySend(Effect.ReturnDestination(state.currentPath))
            }

            selectedPaths.isNotEmpty() -> {
                effectsChannel.trySend(Effect.ReturnSelection(selectedPaths))
            }

            else -> {
                effectsChannel.trySend(Effect.NothingSelected)
            }
        }
    }
}
