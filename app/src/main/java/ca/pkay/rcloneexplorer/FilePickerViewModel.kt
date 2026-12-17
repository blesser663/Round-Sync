package ca.pkay.rcloneexplorer

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerLogic
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"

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

class FilePickerViewModel internal constructor(
    application: Application,
    private val sortPreference: FilePickerSortPreference,
    private val lister: (String) -> List<FilePickerEntry>? = FilePickerLogic::listDirectoryOrNull,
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
        val sortOrder = sortPreference.read()
        var newState =
            FilePickerLogic.initialState(
                FilePickerState(
                    rootPath = root,
                    currentPath = currentPath,
                    storageRoots = if (roots.isEmpty()) listOf(initialRoot) else roots,
                    destinationPickerType = destinationPickerType,
                    sortOrder = sortOrder,
                ),
                lister = lister,
            )
        if (newState.listingError == null && !savedSelection.isNullOrEmpty()) {
            newState = newState.copy(selectedPaths = savedSelection)
        }
        current.value = newState
    }

    fun openDirectory(path: String) {
        current.value = FilePickerLogic.openDirectory(current.value, path, lister)
    }

    fun navigateTo(path: String) {
        current.value = FilePickerLogic.navigateTo(current.value, path, lister)
    }

    fun navigateUp() {
        current.value = FilePickerLogic.navigateUp(current.value, lister)
    }

    fun switchStorage(path: String) {
        current.value = FilePickerLogic.switchStorage(current.value, path, lister)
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
        sortPreference.write(updated.sortOrder)
    }

    fun createFolder(name: String) {
        current.value = FilePickerLogic.createFolder(current.value, name, lister)
    }

    fun complete() {
        val state = current.value
        if (state.listingError != null) return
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
}
