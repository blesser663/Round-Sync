@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.ui.RemoteDestinationEffect
import ca.pkay.rcloneexplorer.ui.RemoteDestinationEvent
import ca.pkay.rcloneexplorer.ui.RemoteDestinationInitialState
import ca.pkay.rcloneexplorer.ui.RemoteDestinationLogic
import ca.pkay.rcloneexplorer.ui.RemoteDestinationScreen
import ca.pkay.rcloneexplorer.ui.RemoteDestinationUiState
import ca.pkay.rcloneexplorer.ui.RemoteDestinationViewModel
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.LargeParcel
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.ArrayList

class RemoteDestinationDialog :
    DialogFragment(),
    InputDialog.OnPositive,
    GoToDialog.Callbacks {
    interface OnDestinationSelectedListener {
        fun onDestinationSelected(path: String) {
            onDestinationSelected(path, false)
        }

        fun onDestinationSelected(
            path: String,
            startAtRoot: Boolean,
        ) {
            onDestinationSelected(path)
        }
    }

    private val savedRemoteKey = "ca.pkay.rcexplorer.RemoteDestinationDialog.REMOTE"
    private val savedPathKey = "ca.pkay.rcexplorer.RemoteDestinationDialog.PATH"
    private val savedContentKey = "ca.pkay.rcexplorer.RemoteDestinationDialog.CONTENT"
    private val savedPreviousDirTextKey = "ca.pkay.rcexplorer.RemoteDestinationDialog.PREVIOUS_DIR_TEXT"
    private val savedTitleKey = "ca.pkay.rcexplorer.RemoteDestinationDialog.TITLE"
    private val savedStartAtRootKey = "ca.pkay.rcexplorer.RemoteDestinationDialog.START_AT_ROOT"

    private lateinit var remote: RemoteItem
    private lateinit var rclone: Rclone
    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private val viewModel by lazy { ViewModelProvider(this)[RemoteDestinationViewModel::class.java] }
    private var newDirJob: Job? = null
    private var title = 0
    private var listener: OnDestinationSelectedListener? = null
    private var uiState by mutableStateOf(RemoteDestinationUiState())

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is OnDestinationSelectedListener) {
            listener = context
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (parentFragment != null) {
            listener = parentFragment as OnDestinationSelectedListener
        }
        if (savedInstanceState != null) {
            remote = savedInstanceState.getParcelable<RemoteItem>(savedRemoteKey)!!
            title = savedInstanceState.getInt(savedTitleKey)
        }
        rclone = requireContext().appContainer.rclone
        val isSftp = remote.isRemoteType(RemoteItem.SFTP)
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        val goToDefaultSet =
            isSftp &&
                sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        var startAtRoot = false
        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }
        val initial =
            if (savedInstanceState != null) {
                restoredInitialState(savedInstanceState, sortOrder, startAtRoot)
            } else {
                freshInitialState(sortOrder, startAtRoot, goToDefaultSet)
            }
        viewModel.initialize(initial)
        if (!isSftp && viewModel.state.value.startAtRoot) {
            viewModel.onEvent(RemoteDestinationEvent.GoToHome(isSetAsDefault = false))
        }
        uiState = viewModel.state.value
        if (isSftp && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        }
        return createComposeDialog()
    }

    private fun freshInitialState(
        sortOrder: Int,
        startAtRoot: Boolean,
        goToDefaultSet: Boolean,
    ): RemoteDestinationInitialState {
        val path = RemoteDestinationLogic.rootPath(remote.name)
        val showGoToFirst = remote.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet
        return RemoteDestinationInitialState(
            remoteName = remote.name,
            path = path,
            sortOrder = sortOrder,
            startAtRoot = startAtRoot,
            loadDirectory = !showGoToFirst,
        )
    }

    @Suppress("DEPRECATION")
    private fun restoredInitialState(
        savedInstanceState: Bundle,
        sortOrder: Int,
        startAtRoot: Boolean,
    ): RemoteDestinationInitialState {
        val path = savedInstanceState.getString(savedPathKey) ?: RemoteDestinationLogic.rootPath(remote.name)
        val restoredContent =
            if (savedInstanceState.containsKey(savedContentKey)) {
                savedInstanceState.getParcelableArrayList<FileItem>(savedContentKey).orEmpty()
            } else {
                emptyList()
            }
        val restoredStartAtRoot =
            if (remote.isRemoteType(RemoteItem.SFTP) && savedInstanceState.containsKey(savedStartAtRootKey)) {
                savedInstanceState.getBoolean(savedStartAtRootKey, false)
            } else {
                startAtRoot
            }
        return RemoteDestinationInitialState(
            remoteName = remote.name,
            path = path,
            items = restoredContent,
            previousDirLabel = savedInstanceState.getString(savedPreviousDirTextKey),
            sortOrder = sortOrder,
            startAtRoot = restoredStartAtRoot,
            loadDirectory = restoredContent.isEmpty(),
        )
    }

    private fun createComposeDialog(): Dialog {
        val dialog =
            RemoteDestinationBackDialog(requireContext(), R.style.DialogThemeFullScreen) {
                viewModel.onEvent(RemoteDestinationEvent.NavigateUp)
            }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                viewModel.onEvent(RemoteDestinationEvent.NavigateUp)
                true
            } else {
                false
            }
        }
        val composeView =
            ComposeView(requireContext()).apply {
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                setContent {
                    RoundSyncHostTheme {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background)
                                    .windowInsetsPadding(WindowInsets.safeDrawing),
                        ) {
                            RemoteDestinationScreen(
                                state = uiState,
                                onEvent = viewModel::onEvent,
                            )
                        }
                    }
                }
            }
        dialog.setContentView(composeView)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowCompat.setDecorFitsSystemWindows(this, false)
        }
        return dialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::remote.isInitialized) return
        outState.putParcelable(savedRemoteKey, remote)
        val state = viewModel.state.value
        outState.putString(savedPathKey, state.currentPath)
        val content = ArrayList(state.items)
        outState.putParcelableArrayList(savedContentKey, content)
        outState.putString(savedPreviousDirTextKey, state.previousDirLabel.orEmpty())
        outState.putInt(savedTitleKey, title)
        outState.putBoolean(savedStartAtRootKey, state.startAtRoot)
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(savedContentKey)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.state.collect { uiState = it } }
                launch { viewModel.effects.collect { handleEffect(it) } }
                launch { observeDirectory() }
            }
        }
    }

    private suspend fun observeDirectory() {
        listing.state.collect { result ->
            if (result == null || result.loading) return@collect
            if (!::remote.isInitialized) return@collect
            val currentPath = viewModel.state.value.currentPath
            if (result.remote == remote.name && result.path == currentPath) {
                viewModel.onDirectoryLoaded(result.path, result.items)
            }
        }
    }

    private fun handleEffect(effect: RemoteDestinationEffect) {
        when (effect) {
            RemoteDestinationEffect.CancelListing -> {
                listing.cancel()
            }

            is RemoteDestinationEffect.LoadDirectory -> {
                loadDirectory(effect)
            }

            is RemoteDestinationEffect.DestinationSelected -> {
                listener?.onDestinationSelected(effect.path, effect.startAtRoot)
            }

            RemoteDestinationEffect.Dismiss -> {
                dismiss()
            }

            RemoteDestinationEffect.ShowDirectoryError -> {
                showDirectoryError()
            }

            is RemoteDestinationEffect.MakeDirectory -> {
                makeDirectory(effect)
            }

            RemoteDestinationEffect.ShowNewFolderDialog -> {
                showNewFolderDialog()
            }

            is RemoteDestinationEffect.SaveGoToPreference -> {
                saveGoToPreference(effect)
            }
        }
    }

    private fun loadDirectory(effect: RemoteDestinationEffect.LoadDirectory) {
        if (!::rclone.isInitialized || !::remote.isInitialized) return
        if (effect.remoteName != remote.name) return
        val startAtRoot = effect.startAtRoot && remote.isRemoteType(RemoteItem.SFTP)
        listing.load(rclone, remote, effect.path, startAtRoot, effect.silent)
    }

    private fun showDirectoryError() {
        if (!isAdded) return
        Toasty
            .error(
                requireContext(),
                getString(R.string.error_getting_dir_content),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    private fun makeDirectory(effect: RemoteDestinationEffect.MakeDirectory) {
        if (!::rclone.isInitialized || !::remote.isInitialized) return
        newDirJob?.cancel()
        newDirJob =
            lifecycleScope.launch {
                val result =
                    withContext(Dispatchers.IO) {
                        rclone.makeDirectory(remote, effect.newPath, effect.startAtRoot)
                    }
                if (!isAdded) return@launch
                if (result) {
                    Toasty
                        .success(
                            requireContext(),
                            getString(R.string.make_directory_success),
                            Toast.LENGTH_SHORT,
                            true,
                        ).show()
                } else {
                    Toasty
                        .error(
                            requireContext(),
                            getString(R.string.error_mkdir),
                            Toast.LENGTH_SHORT,
                            true,
                        ).show()
                }
                viewModel.onMakeDirectoryFinished(effect.pathWhenStarted)
            }
    }

    @Suppress("DEPRECATION")
    private fun showNewFolderDialog() {
        if (fragmentManager != null) {
            InputDialog()
                .setTitle(R.string.create_new_folder)
                .setMessage(R.string.type_new_folder_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
                .show(childFragmentManager, "input dialog")
        }
    }

    private fun saveGoToPreference(effect: RemoteDestinationEffect.SaveGoToPreference) {
        if (!::remote.isInitialized || !remote.isRemoteType(RemoteItem.SFTP)) return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val editor = sharedPreferences.edit()
        if (effect.isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), effect.startAtRoot)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    private fun showSFTPgoToDialog() {
        GoToDialog().show(childFragmentManager, "go to dialog")
    }

    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        viewModel.createFolder(input)
    }

    override fun onRootClicked(isSetAsDefault: Boolean) {
        viewModel.onEvent(RemoteDestinationEvent.GoToRoot(isSetAsDefault))
    }

    override fun onHomeClicked(isSetAsDefault: Boolean) {
        viewModel.onEvent(RemoteDestinationEvent.GoToHome(isSetAsDefault))
    }

    fun setTitle(title: Int): RemoteDestinationDialog {
        this.title = title
        return this
    }

    fun setRemote(remote: RemoteItem): RemoteDestinationDialog {
        this.remote = remote
        return this
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        listing.cancel()
        newDirJob?.cancel()
    }

    override fun onDestroyView() {
        listing.cancel()
        super.onDestroyView()
    }

    companion object {
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
    }
}

@Suppress("DEPRECATION")
private class RemoteDestinationBackDialog(
    context: Context,
    themeResId: Int,
    private val onBack: () -> Unit,
) : Dialog(context, themeResId) {
    override fun onBackPressed() {
        onBack()
    }
}
