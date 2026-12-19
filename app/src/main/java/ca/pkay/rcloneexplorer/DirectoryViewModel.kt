package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessRequest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DirectoryListingError {
    LOCAL_STORAGE_UNAVAILABLE,
}

/** Shared listing implementation. Each browser owns its own request and UI state. */
class DirectoryViewModel(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    data class Listing(
        val remote: String,
        val path: String,
        val silent: Boolean,
        val loading: Boolean = true,
        val items: List<FileItem>? = null,
        val error: DirectoryListingError? = null,
    )

    private var running: Job? = null
    private var request: ProcessRequest? = null
    private val current = MutableStateFlow<Listing?>(null)
    val state = current.asStateFlow()

    fun load(
        rclone: Rclone,
        remote: RemoteItem,
        path: String,
        root: Boolean,
        silent: Boolean,
    ) {
        cancel()
        val pending = Listing(remote.name, path, silent)
        current.value = pending
        val handle = ProcessRequest()
        request = handle
        val job =
            viewModelScope.launch {
                val result =
                    withContext(ioDispatcher) {
                        rclone.listDirectoryOutcome(remote, path, root, handle)
                    }
                if (request === handle) {
                    // Release the process/job references before publishing the completed
                    // listing so finished directory loads do not retain native requests.
                    request = null
                    running = null
                    current.value =
                        pending.copy(
                            loading = false,
                            items = result.items,
                            error =
                                if (result.storageUnavailable) {
                                    DirectoryListingError.LOCAL_STORAGE_UNAVAILABLE
                                } else {
                                    null
                                },
                        )
                }
            }
        // With an immediate/unconfined dispatcher the job can finish before launch
        // returns; only retain it when this load is still the active request.
        if (request === handle) {
            running = job
        }
    }

    fun cancel() {
        running?.cancel()
        request?.cancel()
        request = null
        running = null
        current.value = null
    }

    override fun onCleared() = cancel()
}
