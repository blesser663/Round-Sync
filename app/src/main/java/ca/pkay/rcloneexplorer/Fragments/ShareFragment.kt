@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.ui.ShareBreadcrumb
import ca.pkay.rcloneexplorer.ui.ShareDestinationEffect
import ca.pkay.rcloneexplorer.ui.ShareDestinationEvent
import ca.pkay.rcloneexplorer.ui.ShareDestinationInitialState
import ca.pkay.rcloneexplorer.ui.ShareDestinationLogic
import ca.pkay.rcloneexplorer.ui.ShareDestinationSavedState
import ca.pkay.rcloneexplorer.ui.ShareDestinationScreen
import ca.pkay.rcloneexplorer.ui.ShareDestinationUiState
import ca.pkay.rcloneexplorer.ui.ShareDestinationViewModel
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import ca.pkay.rcloneexplorer.util.FLog
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ShareFragment :
    Fragment(),
    BreadcrumbView.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks,
    SortDialog.OnClickListener {
    interface OnShareDestinationSelected {
        fun onShareDestinationSelected(
            remote: RemoteItem,
            path: String?,
        ) {
            onShareDestinationSelected(remote, path, false)
        }

        fun onShareDestinationSelected(
            remote: RemoteItem,
            path: String?,
            startAtRoot: Boolean,
        ) {
            onShareDestinationSelected(remote, path)
        }
    }

    private var listener: OnShareDestinationSelected? = null
    private var remote: RemoteItem? = null
    private var originalToolbarTitle: String? = null
    private lateinit var rclone: Rclone
    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private val shareViewModel by lazy { ViewModelProvider(this)[ShareDestinationViewModel::class.java] }
    private var uiState by mutableStateOf(ShareDestinationUiState())
    private var breadcrumbView: BreadcrumbView? = null
    private var lastBreadcrumbs: List<ShareBreadcrumb>? = null
    private var newDirJob: Job? = null
    private var activeMakeDirectoryPath: String? = null
    private var goToDefaultSet = false
    private var sftpDialogShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val remoteItem = arguments?.getParcelable<RemoteItem>(ARG_REMOTE) ?: return
        remote = remoteItem
        val host = activity ?: return

        val defaultToolbarTitle = host.title?.toString().orEmpty()
        val isSftp = remoteItem.isRemoteType(RemoteItem.SFTP)
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(host)
        goToDefaultSet =
            isSftp &&
            sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        var defaultStartAtRoot = false
        if (goToDefaultSet) {
            defaultStartAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }
        val defaultSortOrder = ExplorerSorting.readSortOrder(sharedPreferences)
        val restored =
            savedInstanceState?.let {
                ShareDestinationSavedState.restore(
                    bundle = it,
                    remoteName = remoteItem.name,
                    defaultSortOrder = defaultSortOrder,
                    defaultStartAtRoot = defaultStartAtRoot,
                    defaultToolbarTitle = defaultToolbarTitle,
                )
            }
        originalToolbarTitle = restored?.toolbarTitle ?: defaultToolbarTitle
        host.setTitle(R.string.select_destination)
        setHasOptionsMenu(true)

        rclone = host.appContainer.rclone
        val initial =
            restored
                ?.initial
                ?.let { if (isSftp) it else it.copy(startAtRoot = false) }
                ?: freshInitialState(remoteItem, defaultSortOrder, defaultStartAtRoot, goToDefaultSet)
        shareViewModel.initialize(initial)
        if (!isSftp && shareViewModel.state.value.startAtRoot) {
            shareViewModel.onEvent(ShareDestinationEvent.GoToHome(isSetAsDefault = false))
        }
        uiState = shareViewModel.state.value
    }

    private fun freshInitialState(
        remoteItem: RemoteItem,
        sortOrder: Int,
        startAtRoot: Boolean,
        goToDefaultSet: Boolean,
    ): ShareDestinationInitialState =
        ShareDestinationLogic.freshInitialState(
            remoteName = remoteItem.name,
            isSftp = remoteItem.isRemoteType(RemoteItem.SFTP),
            goToDefaultSet = goToDefaultSet,
            sortOrder = sortOrder,
            startAtRoot = startAtRoot,
        )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        ComposeView(requireContext()).apply {
            layoutParams =
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    ShareDestinationScreen(
                        state = uiState,
                        onEvent = shareViewModel::onEvent,
                    )
                }
            }
        }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        val host = activity as? FragmentActivity ?: return
        host.setTitle(R.string.select_destination)
        breadcrumbView =
            host.findViewById<BreadcrumbView>(R.id.breadcrumb_view).also { crumbs ->
                crumbs.setOnClickListener(this)
                crumbs.visibility = View.VISIBLE
            }
        lastBreadcrumbs = null
        renderBreadcrumbs(uiState.breadcrumbs)
        if (savedInstanceState == null && !sftpDialogShown && isSftpGoToRequired()) {
            sftpDialogShown = true
            showSFTPgoToDialog()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    shareViewModel.state.collect { state ->
                        uiState = state
                        renderBreadcrumbs(state.breadcrumbs)
                    }
                }
                launch { shareViewModel.effects.collect { handleEffect(it) } }
                launch { observeDirectory() }
            }
        }
        shareViewModel.onViewAvailable()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::rclone.isInitialized) return
        ShareDestinationSavedState.save(outState, shareViewModel.state.value, originalToolbarTitle)
    }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_share_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_sort -> {
                showSortMenu()
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is OnShareDestinationSelected) {
            listener = context
        } else {
            throw RuntimeException(context.toString() + " must implement OnShareDestinationSelected")
        }
    }

    override fun onDetach() {
        listener = null
        super.onDetach()
    }

    override fun onDestroyView() {
        shareViewModel.onViewDestroyed()
        listing.cancel()
        val pendingMakeDirectoryPath = activeMakeDirectoryPath
        newDirJob?.cancel()
        newDirJob = null
        activeMakeDirectoryPath = null
        if (pendingMakeDirectoryPath != null) {
            shareViewModel.onMakeDirectoryCancelled(pendingMakeDirectoryPath)
        }
        breadcrumbView?.clearCrumbs()
        breadcrumbView?.visibility = View.GONE
        breadcrumbView = null
        lastBreadcrumbs = null
        val host = activity
        if (host != null && ::rclone.isInitialized) {
            host.title = originalToolbarTitle ?: getString(R.string.remotes_toolbar_title)
        }
        super.onDestroyView()
    }

    override fun onBreadCrumbClicked(path: String?) {
        val target = path ?: return
        shareViewModel.onEvent(ShareDestinationEvent.BreadcrumbClicked(target))
    }

    override fun onRootClicked(isSetAsDefault: Boolean) {
        shareViewModel.onEvent(ShareDestinationEvent.GoToRoot(isSetAsDefault))
    }

    override fun onHomeClicked(isSetAsDefault: Boolean) {
        shareViewModel.onEvent(ShareDestinationEvent.GoToHome(isSetAsDefault))
    }

    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        shareViewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted(input))
    }

    override fun onPositiveButtonClick(
        sortById: Int,
        sortOrderId: Int,
    ) {
        shareViewModel.onEvent(ShareDestinationEvent.SortSelected(sortById, sortOrderId))
    }

    fun onBackButtonPressed(): Boolean = shareViewModel.onBackPressed()

    private fun isSftpGoToRequired(): Boolean = !goToDefaultSet && remote?.isRemoteType(RemoteItem.SFTP) == true

    private fun showSFTPgoToDialog() {
        GoToDialog().show(childFragmentManager, "go to dialog")
    }

    private fun showSortMenu() {
        val sortDialog =
            SortDialog()
                .setTitle(R.string.sort)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.ok)
                .setSortOrder(shareViewModel.state.value.sortOrder)
        sortDialog.show(childFragmentManager, "sort dialog")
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

    private fun handleEffect(effect: ShareDestinationEffect) {
        when (effect) {
            ShareDestinationEffect.CancelListing -> {
                listing.cancel()
            }

            is ShareDestinationEffect.LoadDirectory -> {
                loadDirectory(effect)
            }

            is ShareDestinationEffect.DestinationSelected -> {
                val remoteItem = remote ?: return
                listener?.onShareDestinationSelected(
                    remoteItem,
                    effect.path,
                    effect.startAtRoot,
                )
            }

            ShareDestinationEffect.Finish -> {
                activity?.finish()
            }

            ShareDestinationEffect.ShowDirectoryError -> {
                showDirectoryError()
            }

            is ShareDestinationEffect.MakeDirectory -> {
                makeDirectory(effect)
            }

            ShareDestinationEffect.ShowNewFolderDialog -> {
                showNewFolderDialog()
            }

            is ShareDestinationEffect.SaveGoToPreference -> {
                saveGoToPreference(effect)
            }

            is ShareDestinationEffect.SaveSortOrder -> {
                saveSortOrder(effect.sortOrder)
            }
        }
    }

    private fun loadDirectory(effect: ShareDestinationEffect.LoadDirectory) {
        val remoteItem = remote ?: return
        if (!::rclone.isInitialized || effect.remoteName != remoteItem.name) return
        val startAtRoot = effect.startAtRoot && remoteItem.isRemoteType(RemoteItem.SFTP)
        listing.load(rclone, remoteItem, effect.path, startAtRoot, effect.silent)
    }

    private fun showDirectoryError() {
        if (!isAdded) return
        val ctx = context ?: return
        Toasty
            .error(
                ctx,
                ctx.getString(R.string.error_getting_dir_content),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun makeDirectory(effect: ShareDestinationEffect.MakeDirectory) {
        if (!::rclone.isInitialized) return
        val remoteItem = remote ?: return
        newDirJob?.cancel()
        activeMakeDirectoryPath = effect.pathWhenStarted
        newDirJob =
            viewLifecycleOwner.lifecycleScope.launch {
                val result =
                    try {
                        rclone.makeDirectoryCancellable(
                            remoteItem,
                            effect.newPath,
                            effect.startAtRoot,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        FLog.e(TAG, "Failed to create directory", e)
                        false
                    }
                if (!isAdded || activeMakeDirectoryPath != effect.pathWhenStarted) {
                    return@launch
                }
                activeMakeDirectoryPath = null
                val ctx = context ?: return@launch
                if (result) {
                    Toasty
                        .success(
                            ctx,
                            ctx.getString(R.string.make_directory_success),
                            Toast.LENGTH_SHORT,
                            true,
                        ).show()
                } else {
                    Toasty
                        .error(
                            ctx,
                            ctx.getString(R.string.error_mkdir),
                            Toast.LENGTH_SHORT,
                            true,
                        ).show()
                }
                shareViewModel.onMakeDirectoryFinished(effect.pathWhenStarted)
            }
    }

    private fun saveGoToPreference(effect: ShareDestinationEffect.SaveGoToPreference) {
        val ctx = context ?: return
        if (remote?.isRemoteType(RemoteItem.SFTP) != true) return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val editor = sharedPreferences.edit()
        if (effect.isSetAsDefault) {
            editor.putBoolean(ctx.getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(ctx.getString(R.string.pref_key_start_at_root), effect.startAtRoot)
        } else {
            editor.putBoolean(ctx.getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    private fun saveSortOrder(sortOrder: Int) {
        val ctx = context ?: return
        ExplorerSorting.writeSortOrder(ctx, sortOrder)
    }

    private suspend fun observeDirectory() {
        listing.state.collect { result ->
            if (result == null || result.loading) return@collect
            val remoteItem = remote ?: return@collect
            if (result.remote != remoteItem.name) return@collect
            val currentPath = shareViewModel.state.value.currentPath
            if (result.path == currentPath) {
                shareViewModel.onDirectoryLoaded(result.path, result.items)
            }
        }
    }

    private fun renderBreadcrumbs(breadcrumbs: List<ShareBreadcrumb>) {
        if (lastBreadcrumbs == breadcrumbs) return
        val crumbs = breadcrumbView ?: return
        crumbs.clearCrumbs()
        breadcrumbs.forEach { crumb -> crumbs.addCrumb(crumb.title, crumb.path) }
        crumbs.visibility = if (breadcrumbs.isEmpty()) View.GONE else View.VISIBLE
        lastBreadcrumbs = breadcrumbs
    }

    companion object {
        private const val TAG = "ShareFragment"
        private const val ARG_REMOTE = "remote_param"

        @JvmStatic
        fun newInstance(remoteItem: RemoteItem): ShareFragment {
            val fragment = ShareFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            fragment.arguments = args
            return fragment
        }
    }
}
