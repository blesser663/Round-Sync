package ca.pkay.rcloneexplorer

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerLogic
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

class FilePickerViewModel(
    application: Application,
) : AndroidViewModel(application) {
    sealed interface Effect {
        data class ReturnDestination(
            val path: String,
        ) : Effect

        data class ReturnSelection(
            val paths: List<String>,
        ) : Effect

        data object NothingSelected : Effect
    }

    private val current = MutableStateFlow(FilePickerState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<Effect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    private var initialized = false

    fun initialize(
        destinationPickerType: Boolean,
        savedPath: String?,
        savedSelection: List<String>?,
    ) {
        if (initialized) return
        initialized = true
        val context = getApplication<Application>()
        val roots = FilePickerStorage.discover(context, destinationPickerType)
        val fallbackRoot = Environment.getExternalStorageDirectory().absolutePath
        val initialRoot = roots.firstOrNull() ?: fallbackRoot
        val root =
            savedPath?.let { path ->
                roots.firstOrNull { path == it || path.startsWith(it) }
            } ?: initialRoot
        val currentPath =
            savedPath?.takeIf { path ->
                path == root || path.startsWith(root.trimEnd('/') + "/")
            } ?: root
        val sortOrder =
            PreferenceManager
                .getDefaultSharedPreferences(context)
                .getInt(SHARED_PREFS_SORT_ORDER, SortOrder.ALPHA_ASCENDING)
        var newState =
            FilePickerLogic.initialState(
                FilePickerState(
                    rootPath = root,
                    currentPath = currentPath,
                    storageRoots = if (roots.isEmpty()) listOf(initialRoot) else roots,
                    destinationPickerType = destinationPickerType,
                    sortOrder = sortOrder,
                ),
            )
        if (!savedSelection.isNullOrEmpty()) {
            newState = newState.copy(selectedPaths = savedSelection)
        }
        current.value = newState
    }

    fun openDirectory(path: String) {
        current.value = FilePickerLogic.openDirectory(current.value, path)
    }

    fun navigateTo(path: String) {
        current.value = FilePickerLogic.navigateTo(current.value, path)
    }

    fun navigateUp() {
        current.value = FilePickerLogic.navigateUp(current.value)
    }

    fun switchStorage(path: String) {
        current.value = FilePickerLogic.switchStorage(current.value, path)
    }

    fun toggleSelection(path: String) {
        current.value = FilePickerLogic.toggleSelection(current.value, path)
    }

    fun toggleSelectAll() {
        current.value = FilePickerLogic.toggleSelectAll(current.value)
    }

    fun sortBySelection(
        field: SortField,
        ascending: Boolean,
    ) {
        val updated = FilePickerLogic.sortBySelection(current.value, field, ascending)
        current.value = updated
        PreferenceManager
            .getDefaultSharedPreferences(getApplication())
            .edit()
            .putInt(SHARED_PREFS_SORT_ORDER, updated.sortOrder)
            .apply()
    }

    fun createFolder(name: String) {
        current.value = FilePickerLogic.createFolder(current.value, name)
    }

    fun complete() {
        val state = current.value
        when {
            state.destinationPickerType -> {
                effectsChannel.trySend(Effect.ReturnDestination(state.currentPath))
            }

            state.hasSelection -> {
                effectsChannel.trySend(Effect.ReturnSelection(state.selectedPaths))
            }

            else -> {
                effectsChannel.trySend(Effect.NothingSelected)
            }
        }
    }

    companion object {
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
    }
}
