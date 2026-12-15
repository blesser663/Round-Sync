package ca.pkay.rcloneexplorer.Settings

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper
import ca.pkay.rcloneexplorer.Services.RcdService
import ca.pkay.rcloneexplorer.VirtualContentProvider
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setEnableSaf
import ca.pkay.rcloneexplorer.preferences.setEnableVcp
import ca.pkay.rcloneexplorer.preferences.setRefreshLocalAliases
import ca.pkay.rcloneexplorer.preferences.setVcpDeclareLocal
import ca.pkay.rcloneexplorer.preferences.setVcpGrantAll
import ca.pkay.rcloneexplorer.ui.FileAccessSettingsActions
import ca.pkay.rcloneexplorer.ui.FileAccessSettingsScreen
import ca.pkay.rcloneexplorer.ui.SafPermissionItem
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.file.SafConstants
import kotlinx.coroutines.launch

class FileAccessSettingsFragment : Fragment() {
    private lateinit var rclone: Rclone
    private lateinit var settingsStore: SettingsStore
    private var snapshot by mutableStateOf<SettingsSnapshot?>(null)
    private var permissions by mutableStateOf<List<SafPermissionItem>>(emptyList())

    private val treeOpenLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onTreeResult(result.resultCode, result.data)
        }

    private val allFilesLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                Environment.isExternalStorageManager()
            ) {
                Toasty
                    .success(
                        requireContext(),
                        "You can now access all local storage",
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            } else {
                Toasty
                    .info(
                        requireContext(),
                        "Manage files not granted",
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }
        }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        val container = context.appContainer
        rclone = container.rclone
        settingsStore = container.settingsStore
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        activity?.setTitle(getString(R.string.pref_header_file_access))
        updatePermissions()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    val current = snapshot
                    if (current != null) {
                        FileAccessSettingsScreen(
                            snapshot = current,
                            permissions = permissions,
                            showAllFilesOption = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
                            actions =
                                FileAccessSettingsActions(
                                    onSafEnabledChange = ::setSafEnabled,
                                    onAddPermission = ::addRoot,
                                    onRemovePermission = ::removePermission,
                                    onRefreshLocalAliasesChange = ::setRefreshLa,
                                    onOpenAllFilesSettings = ::openAndroidRAllFilesSettings,
                                    onVcpEnabledChange = ::setVcpEnabled,
                                    onVcpDeclareLocalChange = ::setDeclareLocalEnabled,
                                    onVcpGrantAllChange = ::setGrantAllEnabled,
                                ),
                        )
                    }
                }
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
                settingsStore.settings.collect { snapshot = it }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissions()
    }

    private fun updatePermissions() {
        if (context == null) return
        permissions =
            requireContext().contentResolver.persistedUriPermissions.map { permission ->
                SafPermissionItem(
                    uri = permission.uri,
                    label = permissionLabel(permission.uri),
                )
            }
    }

    private fun permissionLabel(uri: Uri): String {
        val authority = uri.authority
        var permissionLabel = uri.path.orEmpty()
        if (permissionLabel.startsWith("/tree/")) {
            permissionLabel = permissionLabel.substring(6)
        }
        return if (ANDROID_AUTHORITY != authority) {
            "$authority ($permissionLabel)"
        } else if ("primary:" == permissionLabel) {
            getString(R.string.pref_saf_permission_label_primary, permissionLabel)
        } else {
            getString(R.string.pref_saf_permission_label_external, permissionLabel)
        }
    }

    private fun removePermission(uri: Uri) {
        requireContext().contentResolver.releasePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        updatePermissions()
    }

    private fun setSafEnabled(isChecked: Boolean) {
        lifecycleScope.launch {
            if (isChecked) {
                if (!createSafRemote()) return@launch
            } else {
                rclone.deleteRemote(SafConstants.SAF_REMOTE_NAME)
            }
            settingsStore.setEnableSaf(isChecked)
        }
    }

    private fun setRefreshLa(isChecked: Boolean) {
        lifecycleScope.launch {
            settingsStore.setRefreshLocalAliases(isChecked)
            PreferenceManager
                .getDefaultSharedPreferences(requireContext())
                .edit()
                .remove(getString(R.string.pref_key_accessible_storage_locations))
                .apply()
        }
    }

    @SuppressLint("InlinedApi")
    private fun openAndroidRAllFilesSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
        intent.data = Uri.fromParts("package", BuildConfig.APPLICATION_ID, null)
        ActivityHelper.launchSafely(allFilesLauncher, requireContext(), intent)
    }

    private fun setVcpEnabled(isChecked: Boolean) {
        lifecycleScope.launch {
            if (!isChecked) {
                requireContext().stopService(Intent(requireContext(), RcdService::class.java))
            }
            settingsStore.setEnableVcp(isChecked)
            val rootUri = VirtualContentProvider.getRootUri()
            requireContext().contentResolver.notifyChange(rootUri, null)
        }
    }

    private fun setDeclareLocalEnabled(isChecked: Boolean) {
        lifecycleScope.launch { settingsStore.setVcpDeclareLocal(isChecked) }
    }

    private fun setGrantAllEnabled(isChecked: Boolean) {
        lifecycleScope.launch { settingsStore.setVcpGrantAll(isChecked) }
    }

    private suspend fun createSafRemote(): Boolean {
        val context = requireContext()
        val success = RemoteConfigHelper.enableSaf(context)
        val message = if (success) R.string.remote_creation_success else R.string.error_creating_remote
        if (success) {
            Toasty.success(context, context.getString(message), Toast.LENGTH_SHORT, true).show()
        } else {
            Toasty.error(context, context.getString(message), Toast.LENGTH_SHORT, true).show()
        }
        return success
    }

    fun addRoot() {
        val treeOpenIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        treeOpenIntent.addFlags(
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
        ActivityHelper.launchSafely(treeOpenLauncher, requireContext(), treeOpenIntent)
    }

    private fun onTreeResult(
        resultCode: Int,
        data: Intent?,
    ) {
        when {
            Activity.RESULT_OK == resultCode -> {
                addTreePermission(data)
            }

            Activity.RESULT_CANCELED == resultCode -> {
                Toasty
                    .normal(
                        requireContext(),
                        getString(R.string.saf_uri_permission_cancelled),
                        Toast.LENGTH_SHORT,
                    ).show()
            }
        }
    }

    private fun addTreePermission(data: Intent?) {
        val intent = data ?: return
        val uri = intent.data
        val rejectionRes =
            when {
                uri == null || uri.authority == BuildConfig.VCP_AUTHORITY -> {
                    R.string.saf_uri_permission_error
                }

                hasPermissionAlreadyAdded(uri) -> {
                    R.string.saf_uri_permission_already_added
                }

                else -> {
                    null
                }
            }
        if (uri != null && rejectionRes == null) {
            grantTreePermission(uri, intent.flags)
        } else if (rejectionRes != null) {
            Toasty
                .error(
                    requireContext(),
                    getString(rejectionRes),
                    Toast.LENGTH_LONG,
                    true,
                ).show()
        }
    }

    private fun hasPermissionAlreadyAdded(uri: Uri): Boolean {
        val contentResolver = requireContext().contentResolver
        for (uriPermission in contentResolver.persistedUriPermissions) {
            if (uri.toString().startsWith(uriPermission.uri.toString())) {
                return true
            }
        }
        return false
    }

    @SuppressLint("WrongConstant") // i am not sure why the flags are not recognized, so we ignore it
    private fun grantTreePermission(
        uri: Uri,
        takeFlags: Int,
    ) {
        if (ANDROID_AUTHORITY != uri.authority) {
            val msg = "Third party providers are not tested well, proceed with caution."
            Toasty.warning(requireContext(), msg, Toast.LENGTH_LONG, true).show()
        }
        val contentResolver = requireContext().contentResolver
        contentResolver.takePersistableUriPermission(
            uri,
            (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ) and takeFlags,
        )
        updatePermissions()
        Toasty
            .normal(
                requireContext(),
                getString(R.string.saf_uri_permission_added),
                Toast.LENGTH_SHORT,
            ).show()
    }

    companion object {
        private const val ANDROID_AUTHORITY = "com.android.externalstorage.documents"

        @JvmStatic
        fun newInstance(): FileAccessSettingsFragment = FileAccessSettingsFragment()
    }
}
