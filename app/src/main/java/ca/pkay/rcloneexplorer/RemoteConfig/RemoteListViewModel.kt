package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.RemoteItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface RemoteListDialog {
    data object HiddenRemotes : RemoteListDialog

    data class Rename(
        val remote: RemoteItem,
    ) : RemoteListDialog

    data class Delete(
        val remote: RemoteItem,
    ) : RemoteListDialog
}

internal sealed interface RemoteListEffect {
    data object AddToNavDrawer : RemoteListEffect

    data object RemoveFromNavDrawer : RemoteListEffect
}

internal class RemoteListViewModel(
    private val store: RemoteListStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val compatible: Boolean = true,
        val configFileCreated: Boolean = true,
        val abis: List<String> = emptyList(),
        val remotes: List<RemoteItem> = emptyList(),
        val allRemotes: List<RemoteItem> = emptyList(),
        val hiddenRemoteNames: Set<String> = emptySet(),
        val supportsHomeScreenShortcuts: Boolean = false,
        val dialog: RemoteListDialog? = null,
    )

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()

    private val effectFlow = MutableSharedFlow<RemoteListEffect>(extraBufferCapacity = 1)
    val effects = effectFlow.asSharedFlow()

    private var refreshJob: Job? = null

    fun refresh(populateShortcutsWhenSingle: Boolean = false) {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                val configuration = withContext(ioDispatcher) { store.loadConfiguration() }
                val visible = visibleRemotes(configuration.remotes, configuration.hiddenRemoteNames)
                current.update { state ->
                    state.copy(
                        loading = false,
                        compatible = configuration.compatible,
                        configFileCreated = configuration.configFileCreated,
                        abis = configuration.abis,
                        remotes = visible,
                        allRemotes = configuration.remotes.sorted(),
                        hiddenRemoteNames = configuration.hiddenRemoteNames,
                        supportsHomeScreenShortcuts = configuration.supportsHomeScreenShortcuts,
                    )
                }
                if (populateShortcutsWhenSingle && visible.size == 1) {
                    withContext(ioDispatcher) { store.populateShortcuts(visible) }
                }
            }
    }

    fun togglePinned(remote: RemoteItem) {
        val pinned = !remote.isPinned
        store.setRemotePinned(remote.name, pinned)
        remote.pin(pinned)
        current.update { state ->
            state.copy(
                remotes = visibleRemotes(state.allRemotes, state.hiddenRemoteNames),
                allRemotes = state.allRemotes.sorted(),
            )
        }
    }

    fun toggleDrawerPinned(remote: RemoteItem) {
        val pinned = !remote.isDrawerPinned
        store.setRemoteDrawerPinned(remote.name, pinned)
        remote.setDrawerPinned(pinned)
        current.update { state ->
            state.copy(
                remotes = visibleRemotes(state.allRemotes, state.hiddenRemoteNames),
                allRemotes = state.allRemotes.sorted(),
            )
        }
        effectFlow.tryEmit(
            if (pinned) RemoteListEffect.AddToNavDrawer else RemoteListEffect.RemoveFromNavDrawer,
        )
    }

    fun renameRemote(
        remote: RemoteItem,
        displayName: String,
    ) {
        store.renameRemote(remote.name, displayName)
        remote.displayName = displayName
        current.update { state ->
            state.copy(
                remotes = visibleRemotes(state.allRemotes, state.hiddenRemoteNames),
                allRemotes = state.allRemotes.sorted(),
                dialog = null,
            )
        }
    }

    fun deleteRemote(remote: RemoteItem) {
        current.update { it.copy(dialog = null) }
        viewModelScope.launch {
            val wasDrawerPinned = remote.isDrawerPinned
            withContext(ioDispatcher) {
                store.deleteRemote(remote.name)
                store.removeShortcut(remote.name)
            }
            if (wasDrawerPinned) {
                effectFlow.emit(RemoteListEffect.RemoveFromNavDrawer)
            }
            current.update { state ->
                val remaining = state.allRemotes.filterNot { it.name == remote.name }
                state.copy(
                    remotes = visibleRemotes(remaining, state.hiddenRemoteNames - remote.name),
                    allRemotes = remaining.sorted(),
                    hiddenRemoteNames = state.hiddenRemoteNames - remote.name,
                )
            }
        }
    }

    fun setHiddenRemotes(selectedNames: Set<String>) {
        val normalized = normalizeHiddenRemotes(current.value.allRemotes, selectedNames)
        store.setHiddenRemotes(normalized)
        current.update { state ->
            state.copy(
                hiddenRemoteNames = normalized,
                remotes = visibleRemotes(state.allRemotes, normalized),
                dialog = null,
            )
        }
    }

    fun showHiddenRemotesDialog() {
        current.update { it.copy(dialog = RemoteListDialog.HiddenRemotes) }
    }

    fun showRenameDialog(remote: RemoteItem) {
        current.update { it.copy(dialog = RemoteListDialog.Rename(remote)) }
    }

    fun showDeleteDialog(remote: RemoteItem) {
        current.update { it.copy(dialog = RemoteListDialog.Delete(remote)) }
    }

    fun dismissDialog() {
        current.update { it.copy(dialog = null) }
    }

    companion object {
        fun factory(context: Context) =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return RemoteListViewModel(AndroidRemoteListStore(context)) as T
                }
            }
    }
}
