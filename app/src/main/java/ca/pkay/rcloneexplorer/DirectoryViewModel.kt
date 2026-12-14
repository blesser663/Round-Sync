package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared listing implementation. Each browser owns its own request and UI state. */
class DirectoryViewModel : ViewModel() {
    data class Listing(
        val remote: String,
        val path: String,
        val silent: Boolean,
        val loading: Boolean = true,
        val items: List<FileItem>? = null
    )

    private var running: Job? = null
    private var request: ProcessRequest? = null
    private val current = MutableStateFlow<Listing?>(null)
    val state = current.asStateFlow()

    fun load(rclone: Rclone, remote: RemoteItem, path: String, root: Boolean, silent: Boolean) {
        cancel()
        val pending = Listing(remote.name, path, silent)
        current.value = pending
        val handle = ProcessRequest()
        request = handle
        running = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                rclone.listDirectory(remote, path, root, handle)
            }
            if (request === handle) current.value = pending.copy(loading = false, items = result)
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
