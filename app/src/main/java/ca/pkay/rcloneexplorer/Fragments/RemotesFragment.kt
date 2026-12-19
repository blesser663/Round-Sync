package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.Dialogs.RemotePropertiesDialog
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfig
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListEffect
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.RemoteConfig.toRemoteItem
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.shell.ConfigImportHost
import ca.pkay.rcloneexplorer.ui.RemoteListEvent
import ca.pkay.rcloneexplorer.ui.RemoteListScreen
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import kotlinx.coroutines.launch

class RemotesFragment() : Fragment() {
    private var searchExternalConfig: suspend (Context) -> Uri? = { context ->
        context.appContainer.rclone.searchExternalConfigCancellable()
    }

    private val importRunner by lazy {
        ExternalConfigImportRunner(searchExternalConfig)
    }

    internal constructor(searchExternalConfig: suspend (Context) -> Uri?) : this() {
        this.searchExternalConfig = searchExternalConfig
    }

    private val remoteConfigLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            viewModel.refresh(populateShortcutsWhenSingle = true)
        }

    private val editRemoteLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            viewModel.refresh(populateShortcutsWhenSingle = true)
        }

    private var uiState by mutableStateOf(RemoteListViewModel.UiState())
    private var remoteClickListener: OnRemoteClickListener? = null
    private var pinToDrawerListener: AddRemoteToNavDrawer? = null

    private val viewModel: RemoteListViewModel by lazy {
        ViewModelProvider(
            this,
            RemoteListViewModel.factory(requireContext().applicationContext),
        )[RemoteListViewModel::class.java]
    }

    interface OnRemoteClickListener {
        fun onRemoteClick(remote: RemoteItem)
    }

    interface AddRemoteToNavDrawer {
        fun addRemoteToNavDrawer()

        fun removeRemoteFromNavDrawer()
    }

    private val onEvent: (RemoteListEvent) -> Unit = { event ->
        when (event) {
            is RemoteListEvent.Open -> {
                remoteClickListener?.onRemoteClick(event.remote.toRemoteItem())
            }

            RemoteListEvent.AddRemote -> {
                val intent = Intent(requireContext(), RemoteConfig::class.java)
                ActivityHelper.launchSafely(remoteConfigLauncher, requireContext(), intent)
            }

            RemoteListEvent.RetryLoad -> {
                viewModel.refresh()
            }

            RemoteListEvent.ImportConfiguration -> {
                importConfiguration()
            }

            is RemoteListEvent.Edit -> {
                val intent = Intent(requireContext(), RemoteConfig::class.java)
                intent.putExtra(RemoteConfig.CONFIG_EDIT_TARGET, event.remote.name)
                ActivityHelper.launchSafely(editRemoteLauncher, requireContext(), intent)
            }

            is RemoteListEvent.Properties -> {
                showRemotePropertiesDialog(event.remote.toRemoteItem())
            }

            is RemoteListEvent.TogglePin -> {
                viewModel.togglePinned(event.remote)
            }

            is RemoteListEvent.ToggleDrawerPin -> {
                viewModel.toggleDrawerPinned(event.remote)
            }

            is RemoteListEvent.AddToHomeScreen -> {
                AppShortcutsHelper.addRemoteToHomeScreen(requireContext(), event.remote.toRemoteItem())
            }

            is RemoteListEvent.ShowRenameDialog -> {
                viewModel.showRenameDialog(event.remote)
            }

            is RemoteListEvent.ShowDeleteDialog -> {
                viewModel.showDeleteDialog(event.remote)
            }

            is RemoteListEvent.RenameConfirmed -> {
                viewModel.renameRemote(event.remote, event.displayName)
            }

            is RemoteListEvent.DeleteConfirmed -> {
                viewModel.deleteRemote(event.remote)
            }

            is RemoteListEvent.SetHiddenRemotes -> {
                viewModel.setHiddenRemotes(event.names)
            }

            RemoteListEvent.DismissDialog -> {
                viewModel.dismissDialog()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    RemoteListScreen(
                        state = uiState,
                        onEvent = onEvent,
                    )
                }
            }
        }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collect { state ->
                        uiState = state
                    }
                }
                launch {
                    viewModel.effects.collect { effect ->
                        when (effect) {
                            RemoteListEffect.AddToNavDrawer -> pinToDrawerListener?.addRemoteToNavDrawer()
                            RemoteListEffect.RemoveFromNavDrawer -> pinToDrawerListener?.removeRemoteFromNavDrawer()
                        }
                    }
                }
            }
        }
        viewModel.refresh()
    }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.remote_fragment_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_hidden_remotes -> {
                viewModel.showHiddenRemotesDialog()
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is OnRemoteClickListener) {
            remoteClickListener = context
        } else {
            error("$context must implement OnRemoteClickListener")
        }
        if (context is AddRemoteToNavDrawer) {
            pinToDrawerListener = context
        } else {
            error("$context must implement AddRemoteToNavDrawer")
        }
    }

    override fun onDetach() {
        super.onDetach()
        remoteClickListener = null
        pinToDrawerListener = null
    }

    private fun importConfiguration() {
        if (activity !is ConfigImportHost) return
        val appContext = requireContext().applicationContext
        val owner = viewLifecycleOwner
        importRunner.run(
            scope = owner.lifecycleScope,
            appContext = appContext,
            isHostReady = {
                isAdded &&
                    owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                    activity is ConfigImportHost
            },
            onResult = { externalConfig ->
                val host = activity as? ConfigImportHost
                if (host != null) {
                    if (externalConfig != null) {
                        host.askUseExternalConfig(externalConfig)
                    } else {
                        host.importConfigFile()
                    }
                }
            },
        )
    }

    private fun showRemotePropertiesDialog(remoteItem: RemoteItem) {
        val dialog =
            RemotePropertiesDialog.newInstance(remoteItem, ActivityHelper.isDarkTheme(requireActivity()))
        val fragmentManager = childFragmentManager
        if (!fragmentManager.isStateSaved) {
            dialog.show(fragmentManager, "remote properties")
        }
    }

    companion object {
        @JvmStatic
        fun newInstance(): RemotesFragment = RemotesFragment()
    }
}
