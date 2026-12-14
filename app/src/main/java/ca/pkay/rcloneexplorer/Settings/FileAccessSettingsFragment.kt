package ca.pkay.rcloneexplorer.Settings

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper
import ca.pkay.rcloneexplorer.Services.RcdService
import ca.pkay.rcloneexplorer.VirtualContentProvider
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.file.SafConstants

class FileAccessSettingsFragment : Fragment() {

    private lateinit var fileAccessAll: ViewGroup
    private lateinit var safEnabledView: View
    private lateinit var safEnabledSwitch: Switch
    private lateinit var vcpEnabledContainer: View
    private lateinit var vcpEnabledSwitch: Switch
    private lateinit var vcpDeclareLocalContainer: View
    private lateinit var vcpDeclareLocalSwitch: Switch
    private lateinit var permissionList: PermissionListAdapter
    private lateinit var addPermissionBtn: Button
    private lateinit var listView: RecyclerView
    private lateinit var addButtonContainer: View
    private lateinit var refreshLaContainer: View
    private lateinit var refreshLaSwitch: Switch
    private lateinit var openAllFilesPerm: View
    private lateinit var vcpGrantAllContainer: View
    private lateinit var vcpGrantAllSwitch: Switch
    private lateinit var rclone: Rclone

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.settings_fragment_file_access_settings, container, false)

        permissionList =
            PermissionListAdapter(requireContext().contentResolver.persistedUriPermissions)
        listView = view.findViewById(R.id.file_permission_list)
        listView.adapter = permissionList
        addButtonContainer = view.findViewById(R.id.permission_add_container)

        getViews(view)
        setDefaultStates()
        setClickListeners()

        activity?.setTitle(getString(R.string.pref_header_file_access))

        return view
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        rclone = Rclone(context)
    }

    private fun getViews(view: View) {
        safEnabledView = view.findViewById(R.id.enable_saf_view)
        safEnabledSwitch = view.findViewById(R.id.enable_saf_switch)
        fileAccessAll = view.findViewById(R.id.file_access_settings_all)
        addPermissionBtn = view.findViewById(R.id.permission_add_button)
        refreshLaContainer = view.findViewById(R.id.enable_refresh_la_container)
        refreshLaSwitch = view.findViewById(R.id.enable_refresh_la_switch)
        openAllFilesPerm = view.findViewById(R.id.open_all_files_setting_container)
        vcpEnabledContainer = view.findViewById(R.id.enable_saf_vcp_view)
        vcpEnabledSwitch = view.findViewById(R.id.enable_saf_vcp_switch)
        vcpDeclareLocalContainer = view.findViewById(R.id.vcp_declare_local_container)
        vcpDeclareLocalSwitch = view.findViewById(R.id.vcp_declare_local_switch)
        vcpGrantAllContainer = view.findViewById(R.id.vcp_grant_all_container)
        vcpGrantAllSwitch = view.findViewById(R.id.vcp_grant_all_switch)
    }

    private fun setDefaultStates() {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val safEnabled = sharedPreferences.getBoolean(getString(R.string.pref_key_enable_saf), false)
        safEnabledSwitch.isChecked = safEnabled
        val refreshLaEnabled =
            sharedPreferences.getBoolean(getString(R.string.pref_key_refresh_local_aliases), true)
        refreshLaSwitch.isChecked = refreshLaEnabled
        if (!safEnabled) {
            listView.visibility = View.GONE
            addButtonContainer.visibility = View.GONE
        }
        val vcpEnabled = sharedPreferences.getBoolean(getString(R.string.pref_key_enable_vcp), false)
        vcpEnabledSwitch.isChecked = vcpEnabled
        val vcpDeclareLocal =
            sharedPreferences.getBoolean(getString(R.string.pref_key_vcp_declare_local), true)
        vcpDeclareLocalSwitch.isChecked = vcpDeclareLocal
        val vcpGrantAll = sharedPreferences.getBoolean(getString(R.string.pref_key_vcp_grant_all), false)
        vcpGrantAllSwitch.isChecked = vcpGrantAll
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            openAllFilesPerm.visibility = View.GONE
        }
    }

    private fun setClickListeners() {
        safEnabledView.setOnClickListener { safEnabledSwitch.isChecked = !safEnabledSwitch.isChecked }
        safEnabledSwitch.setOnCheckedChangeListener { _, isChecked -> setSafEnabled(isChecked) }
        addPermissionBtn.setOnClickListener { addRoot() }
        refreshLaContainer.setOnClickListener { refreshLaSwitch.isChecked = !refreshLaSwitch.isChecked }
        refreshLaSwitch.setOnCheckedChangeListener { _, isChecked -> setRefreshLa(isChecked) }
        openAllFilesPerm.setOnClickListener { openAndroidRAllFilesSettings() }
        vcpEnabledContainer.setOnClickListener {
            vcpEnabledSwitch.isChecked = !vcpEnabledSwitch.isChecked
        }
        vcpEnabledSwitch.setOnCheckedChangeListener { _, isChecked -> setVcpEnabled(isChecked) }
        vcpDeclareLocalContainer.setOnClickListener {
            vcpDeclareLocalSwitch.isChecked = !vcpDeclareLocalSwitch.isChecked
        }
        vcpDeclareLocalSwitch.setOnCheckedChangeListener { _, isChecked ->
            setDeclareLocalEnabled(isChecked)
        }
        vcpGrantAllContainer.setOnClickListener {
            vcpGrantAllSwitch.isChecked = !vcpGrantAllSwitch.isChecked
        }
        vcpGrantAllSwitch.setOnCheckedChangeListener { _, isChecked -> setGrantAllEnabled(isChecked) }
    }

    private fun setSafEnabled(isChecked: Boolean) {
        if (isChecked) {
            listView.visibility = View.VISIBLE
            addButtonContainer.visibility = View.VISIBLE
            createSafRemote()
        } else {
            listView.visibility = View.GONE
            addButtonContainer.visibility = View.GONE
            rclone.deleteRemote(SafConstants.SAF_REMOTE_NAME)
        }
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val editor = sharedPreferences.edit()
        editor.putBoolean(getString(R.string.pref_key_enable_saf), isChecked)
        editor.apply()
    }

    private fun setRefreshLa(isChecked: Boolean) {
        val pref = PreferenceManager.getDefaultSharedPreferences(requireContext())
        pref.edit().putBoolean(getString(R.string.pref_key_refresh_local_aliases), isChecked)
            .remove(getString(R.string.pref_key_accessible_storage_locations)).apply()
    }

    @SuppressLint("InlinedApi")
    private fun openAndroidRAllFilesSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
        intent.data = Uri.fromParts("package", BuildConfig.APPLICATION_ID, null)
        ActivityHelper.tryStartActivityForResult(this, intent, onAllFilesSettingOpened)
    }

    private fun setVcpEnabled(isChecked: Boolean) {
        if (!isChecked) {
            val stopIntent = Intent(requireContext(), RcdService::class.java)
            stopIntent.action = RcdService.ACTION_STOP_FOREGROUND
            requireContext().startService(stopIntent)
        }
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val editor = sharedPreferences.edit()
        editor.putBoolean(getString(R.string.pref_key_enable_vcp), isChecked).apply()
        val rootUri = VirtualContentProvider.getRootUri()
        requireContext().contentResolver.notifyChange(rootUri, null)
    }

    private fun setDeclareLocalEnabled(isChecked: Boolean) {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val editor = sharedPreferences.edit()
        editor.putBoolean(getString(R.string.pref_key_vcp_declare_local), isChecked).apply()
    }

    private fun setGrantAllEnabled(isChecked: Boolean) {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val editor = sharedPreferences.edit()
        editor.putBoolean(getString(R.string.pref_key_vcp_grant_all), isChecked).apply()
    }

    private fun createSafRemote() {
        RemoteConfigHelper.enableSaf(requireContext())
    }

    fun addRoot() {
        val treeOpenIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        treeOpenIntent.addFlags(
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        ActivityHelper.tryStartActivityForResult(this, treeOpenIntent, onDocumentTreeOpened)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when (requestCode) {
            onDocumentTreeOpened -> onTreeResult(resultCode, data)
            onAllFilesSettingOpened -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    Environment.isExternalStorageManager()
                ) {
                    Toasty.success(
                        requireContext(),
                        "You can now access all local storage",
                        Toast.LENGTH_LONG,
                        true
                    ).show()
                } else {
                    Toasty.info(
                        requireContext(),
                        "Manage files not granted",
                        Toast.LENGTH_LONG,
                        true
                    ).show()
                }
            }
        }
    }

    @SuppressLint("WrongConstant") // i am not sure why the flags are not recognized, so we ignore it
    private fun onTreeResult(resultCode: Int, data: Intent?) {
        if (Activity.RESULT_OK == resultCode) {
            val intent = data!!
            val uri = intent.data
            if (null == uri || uri.authority == BuildConfig.VCP_AUTHORITY) {
                Toasty.error(
                    requireContext(),
                    getString(R.string.saf_uri_permission_error),
                    Toast.LENGTH_LONG,
                    true
                ).show()
                return
            }
            val takeFlags = intent.flags
            val contentResolver = requireContext().contentResolver
            for (uriPermission in contentResolver.persistedUriPermissions) {
                if (uri.toString().startsWith(uriPermission.uri.toString())) {
                    // granted uri is less specific than already granted ones, reject
                    Toasty.error(
                        requireContext(),
                        getString(R.string.saf_uri_permission_already_added),
                        Toast.LENGTH_LONG,
                        true
                    ).show()
                    return
                }
            }
            if (ANDROID_AUTHORITY != uri.authority) {
                val msg = "Third party providers are not tested well, proceed with caution."
                Toasty.warning(requireContext(), msg, Toast.LENGTH_LONG, true).show()
            }
            contentResolver.takePersistableUriPermission(
                uri,
                (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION) and takeFlags
            )
            permissionList.updatePermissions(
                requireContext().contentResolver.persistedUriPermissions
            )
            Toasty.normal(
                requireContext(),
                getString(R.string.saf_uri_permission_added),
                Toast.LENGTH_SHORT
            ).show()
        } else if (Activity.RESULT_CANCELED == resultCode) {
            Toasty.normal(
                requireContext(),
                getString(R.string.saf_uri_permission_cancelled),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private class PermissionsViewHolder(
        itemView: View,
        adapter: PermissionListAdapter
    ) : RecyclerView.ViewHolder(itemView) {

        val text: TextView = itemView.findViewById(R.id.permission_path)
        var permission: UriPermission? = null

        init {
            itemView.findViewById<View>(R.id.permission_remove)
                .setOnClickListener { adapter.remove(adapterPosition) }
        }
    }

    private inner class PermissionListAdapter(
        private var permissions: MutableList<UriPermission>
    ) : RecyclerView.Adapter<PermissionsViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, i: Int): PermissionsViewHolder {
            val v = LayoutInflater.from(requireContext())
                .inflate(R.layout.fragment_permission_item, parent, false)
            return PermissionsViewHolder(v, this)
        }

        override fun onBindViewHolder(holder: PermissionsViewHolder, position: Int) {
            holder.permission = permissions[position]
            val authority = holder.permission!!.uri.authority
            var permissionLabel = holder.permission!!.uri.path!!
            if (permissionLabel.startsWith("/tree/")) {
                permissionLabel = permissionLabel.substring(6)
            }
            if (ANDROID_AUTHORITY != authority) {
                permissionLabel = "$authority ($permissionLabel)"
            } else if ("primary:" == permissionLabel) {
                permissionLabel =
                    getString(R.string.pref_saf_permission_label_primary, permissionLabel)
            } else {
                permissionLabel =
                    getString(R.string.pref_saf_permission_label_external, permissionLabel)
            }
            holder.text.text = permissionLabel
        }

        override fun getItemCount(): Int {
            return permissions.size
        }

        fun add(permission: UriPermission) {
            permissions.add(permission)
            notifyDataSetChanged()
        }

        fun remove(index: Int) {
            val permission = permissions[index]
            requireContext().contentResolver.releasePersistableUriPermission(
                permission.uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            permissions.removeAt(index)
            notifyDataSetChanged()
        }

        fun updatePermissions(newPermissions: MutableList<UriPermission>) {
            permissions = newPermissions
            notifyDataSetChanged()
        }
    }

    companion object {
        const val onDocumentTreeOpened = 1001
        private const val onAllFilesSettingOpened = 1002
        private const val ANDROID_AUTHORITY = "com.android.externalstorage.documents"

        @JvmStatic
        fun newInstance(): FileAccessSettingsFragment {
            return FileAccessSettingsFragment()
        }
    }
}
