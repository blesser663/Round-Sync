package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.rclone.RcloneRemoteDeleteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface RemoteListDialog {
    data object HiddenRemotes : RemoteListDialog

    data class Rename(
        val remote: RemoteListItem,
    ) : RemoteListDialog

    data class Delete(
        val remote: RemoteListItem,
    ) : RemoteListDialog
}

internal sealed interface RemoteListEffect {
    data object AddToNavDrawer : RemoteListEffect

    data object RemoveFromNavDrawer : RemoteListEffect
}

internal sealed interface RemoteDeleteError {
    val remoteName: String

    data class Failed(
        override val remoteName: String,
        val message: String,
    ) : RemoteDeleteError

    data class ReferencedByTasks(
        override val remoteName: String,
        val taskIds: List<Long>,
    ) : RemoteDeleteError
}

@Suppress("TooManyFunctions")
internal class RemoteListViewModel(
    private val store: RemoteListStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val loadError: Boolean = false,
        val compatible: Boolean = true,
        val configFileCreated: Boolean = true,
        val abis: List<String> = emptyList(),
        val remotes: List<RemoteListItem> = emptyList(),
        val allRemotes: List<RemoteListItem> = emptyList(),
        val hiddenRemoteNames: Set<String> = emptySet(),
        val supportsHomeScreenShortcuts: Boolean = false,
        val dialog: RemoteListDialog? = null,
        val deleteError: RemoteDeleteError? = null,
        val deleting: Boolean = false,
    )

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()

    private val effectChannel = Channel<RemoteListEffect>(Channel.UNLIMITED)
    val effects = effectChannel.receiveAsFlow()

    private var refreshJob: Job? = null
    private var refreshGeneration = 0L

    fun refresh(populateShortcutsWhenSingle: Boolean = false) {
        refreshJob?.cancel()
        val generation = ++refreshGeneration
        current.update { it.copy(loading = true, loadError = false) }
        refreshJob =
            viewModelScope.launch {
                val configuration =
                    try {
                        withContext(ioDispatcher) { store.loadConfiguration() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                if (generation != refreshGeneration) return@launch
                if (configuration == null) {
                    current.update { it.copy(loading = false, loadError = true) }
                    return@launch
                }
                val allRemotes = sortRemotes(configuration.remotes.map { it.toListItem() })
                val visible = visibleRemotes(allRemotes, configuration.hiddenRemoteNames)
                current.update { state ->
                    val preservedDeleteError =
                        when (val dialog = state.dialog) {
                            is RemoteListDialog.Delete -> {
                                state.deleteError?.takeIf { it.remoteName == dialog.remote.name }
                            }

                            else -> {
                                null
                            }
                        }
                    state.copy(
                        loading = false,
                        loadError = false,
                        compatible = configuration.compatible,
                        configFileCreated = configuration.configFileCreated,
                        abis = configuration.abis,
                        remotes = visible,
                        allRemotes = allRemotes,
                        hiddenRemoteNames = configuration.hiddenRemoteNames,
                        supportsHomeScreenShortcuts = configuration.supportsHomeScreenShortcuts,
                        deleteError = preservedDeleteError,
                    )
                }
                if (populateShortcutsWhenSingle && visible.size == 1) {
                    try {
                        withContext(ioDispatcher) {
                            store.populateShortcuts(visible.map { it.toRemoteItem() })
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Remote list was loaded; shortcut population is best-effort.
                    }
                }
            }
    }

    fun togglePinned(remote: RemoteListItem) {
        val pinned = !remote.isPinned
        viewModelScope.launch {
            withContext(ioDispatcher) {
                store.setRemotePinned(remote.name, pinned)
            }
            current.replaceRemote(remote.copy(isPinned = pinned))
        }
    }

    fun toggleDrawerPinned(remote: RemoteListItem) {
        val pinned = !remote.isDrawerPinned
        viewModelScope.launch {
            withContext(ioDispatcher) {
                store.setRemoteDrawerPinned(remote.name, pinned)
            }
            current.replaceRemote(remote.copy(isDrawerPinned = pinned))
            effectChannel.trySend(
                if (pinned) RemoteListEffect.AddToNavDrawer else RemoteListEffect.RemoveFromNavDrawer,
            )
        }
    }

    fun renameRemote(
        remote: RemoteListItem,
        displayName: String,
    ) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                store.renameRemote(remote.name, displayName)
            }
            current.replaceRemote(remote.copy(displayName = displayName), dismissDialog = true)
        }
    }

    // Rethrows cancellation across nested coroutine scopes and maps any store failure to a
    // user-visible delete error instead of crashing the remote list.
    @Suppress("ThrowsCount", "TooGenericExceptionCaught")
    fun deleteRemote(remote: RemoteListItem) {
        if (!beginDelete()) return
        viewModelScope.launch {
            try {
                val wasDrawerPinned = remote.isDrawerPinned
                val deleteError =
                    withContext(ioDispatcher) {
                        try {
                            store.deleteRemote(remote.name)
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: RemoteInUseException) {
                            RemoteDeleteError.ReferencedByTasks(remote.name, e.taskIds)
                        } catch (e: RcloneRemoteDeleteException) {
                            RemoteDeleteError.Failed(
                                remote.name,
                                e.message ?: "Could not delete remote '${remote.name}'",
                            )
                        } catch (e: Exception) {
                            RemoteDeleteError.Failed(
                                remote.name,
                                e.message ?: "Could not delete remote '${remote.name}'",
                            )
                        }
                    }
                if (deleteError != null) {
                    current.update { it.copy(deleteError = deleteError, deleting = false) }
                    return@launch
                }
                current.update { state ->
                    val remaining = state.allRemotes.filterNot { it.name == remote.name }
                    val remainingAll = sortRemotes(remaining)
                    state.copy(
                        remotes = visibleRemotes(remainingAll, state.hiddenRemoteNames - remote.name),
                        allRemotes = remainingAll,
                        hiddenRemoteNames = state.hiddenRemoteNames - remote.name,
                        dialog = null,
                        deleteError = null,
                        deleting = false,
                    )
                }
                if (wasDrawerPinned) {
                    effectChannel.trySend(RemoteListEffect.RemoveFromNavDrawer)
                }
                withContext(ioDispatcher) {
                    try {
                        store.removeShortcut(remote.name)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Remote deletion already succeeded; shortcut cleanup is best-effort.
                    }
                }
            } catch (e: CancellationException) {
                current.update { it.copy(deleting = false) }
                throw e
            }
        }
    }

    private fun beginDelete(): Boolean {
        while (true) {
            val state = current.value
            if (state.deleting) return false
            if (current.compareAndSet(state, state.copy(deleteError = null, deleting = true))) {
                return true
            }
        }
    }

    fun setHiddenRemotes(selectedNames: Set<String>) {
        val normalized = normalizeHiddenRemotes(current.value.allRemotes, selectedNames)
        viewModelScope.launch {
            withContext(ioDispatcher) {
                store.setHiddenRemotes(normalized)
            }
            current.update { state ->
                state.copy(
                    hiddenRemoteNames = normalized,
                    remotes = visibleRemotes(state.allRemotes, normalized),
                    dialog = null,
                )
            }
        }
    }

    fun showHiddenRemotesDialog() {
        current.update { it.copy(dialog = RemoteListDialog.HiddenRemotes, deleteError = null) }
    }

    fun showRenameDialog(remote: RemoteListItem) {
        current.update { it.copy(dialog = RemoteListDialog.Rename(remote), deleteError = null) }
    }

    fun showDeleteDialog(remote: RemoteListItem) {
        current.update { state ->
            if (state.deleting) {
                state
            } else {
                state.copy(dialog = RemoteListDialog.Delete(remote), deleteError = null)
            }
        }
    }

    fun dismissDialog() {
        current.update { state ->
            if (state.deleting) state else state.copy(dialog = null, deleteError = null)
        }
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

private fun MutableStateFlow<RemoteListViewModel.UiState>.replaceRemote(
    updated: RemoteListItem,
    dismissDialog: Boolean = false,
) {
    update { state ->
        val allRemotes = sortRemotes(state.allRemotes.map { if (it.name == updated.name) updated else it })
        state.copy(
            remotes = visibleRemotes(allRemotes, state.hiddenRemoteNames),
            allRemotes = allRemotes,
            dialog = if (dismissDialog) null else state.dialog,
        )
    }
}
