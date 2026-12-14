package ca.pkay.rcloneexplorer.Fragments

import ca.pkay.rcloneexplorer.appContainer
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.Dialogs.RemotePropertiesDialog
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.RemotesRecyclerViewAdapter
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfig
import ca.pkay.rcloneexplorer.util.ActivityHelper
import com.leinardi.android.speeddial.SpeedDialView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.ArrayList
import java.util.Collections
import java.util.HashSet
import jp.wasabeef.recyclerview.animators.LandingAnimator

class RemotesFragment : Fragment(), RemotesRecyclerViewAdapter.OnRemoteOptionsClick {

    private val createRemoteLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        onRemoteListChanged()
    }

    private val recreateRemoteLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        onRemoteRecreated()
    }

    private val editRemoteLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        onRemoteListChanged()
    }

    private var rclone: Rclone? = null
    private var recyclerViewAdapter: RemotesRecyclerViewAdapter? = null
    private var remotes: MutableList<RemoteItem>? = null
    private var remoteClickListener: OnRemoteClickListener? = null
    private var pinToDrawerListener: AddRemoteToNavDrawer? = null
    private var hostContext: Context? = null

    interface OnRemoteClickListener {
        fun onRemoteClick(remote: RemoteItem)
    }

    interface AddRemoteToNavDrawer {
        fun addRemoteToNavDrawer()
        fun removeRemoteFromNavDrawer()
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (context == null) {
            return
        }

        setHasOptionsMenu(true)

        rclone = requireContext().appContainer.rclone
        remotes = filterRemotes()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        if (!rclone!!.isCompatible()) {
            return getSpecialView(inflater, container, true)
        }
        if (!rclone!!.isConfigFileCreated() || rclone!!.remotes.isEmpty()) {
            return getSpecialView(inflater, container, false)
        }

        //ActivityHelper.applyTheme(this.context);
        val view = inflater.inflate(R.layout.fragment_remotes_list, container, false)

        val context = view.context
        val recyclerView = view.findViewById<RecyclerView>(R.id.remotes_list)
        recyclerView.setItemAnimator(LandingAnimator())
        recyclerView.layoutManager = LinearLayoutManager(context)
        recyclerViewAdapter = RemotesRecyclerViewAdapter(remotes!!, remoteClickListener, this)
        recyclerView.adapter = recyclerViewAdapter

        val speedDialView = view.findViewById<SpeedDialView>(R.id.fab_fragment_remote_list)
        speedDialView.setOnChangeListener(object : SpeedDialView.OnChangeListener {
            override fun onMainActionSelected(): Boolean {
                val intent = Intent(context, RemoteConfig::class.java)
                ActivityHelper.launchSafely(createRemoteLauncher, context, intent)
                return false
            }

            override fun onToggleChanged(isOpen: Boolean) {}
        })

        return view
    }

    // Prepares special views if rclone does not work or does not have a config file
    private fun getSpecialView(inflater: LayoutInflater, container: ViewGroup?, wrongAbi: Boolean): View {
        val view = inflater.inflate(R.layout.empty_state_config_file, container, false)
        if (wrongAbi) {
            val speedDialView = view.findViewById<SpeedDialView>(R.id.fab_empty_config)
            speedDialView.visibility = View.GONE
            val btn = view.findViewById<Button>(R.id.empty_state_btn)
            btn.visibility = View.GONE
            val textView = view.findViewById<TextView>(R.id.empty_state_message)
            val abis = Build.SUPPORTED_ABIS
            if (abis.size >= 2 && (abis[0] == "arm64-v8a" || abis[0] == "x86" || abis[0] == "x86_64")) {
                for (i in 1 until abis.size) {
                    if (abis[i] == "armeabi-v7a" || abis[i] == "armeabi") {
                        textView.setText(R.string.abi_not_supported_arm_downgrade)
                        return view
                    }
                }
            }
            textView.setText(R.string.abi_not_supported)
            return view
        }
        view.findViewById<View>(R.id.empty_state_btn).setOnClickListener {
            val externalConfig: Uri? = rclone!!.searchExternalConfig()
            if (null != externalConfig) {
                if (activity != null) {
                    (activity as MainActivity).askUseExternalConfig(externalConfig)
                }
            } else {
                if (activity != null) {
                    (activity as MainActivity).importConfigFile()
                }
            }
        }

        val speedDialView = view.findViewById<SpeedDialView>(R.id.fab_empty_config)
        speedDialView.setOnChangeListener(object : SpeedDialView.OnChangeListener {
            override fun onMainActionSelected(): Boolean {
                val intent = Intent(hostContext, RemoteConfig::class.java)
                ActivityHelper.launchSafely(recreateRemoteLauncher, hostContext, intent)
                return false
            }

            override fun onToggleChanged(isOpen: Boolean) {}
        })
        return view
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.remote_fragment_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_hidden_remotes -> {
                showHiddenRemotesDialog()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun onRemoteListChanged() {
        remotes = rclone?.remotes?.toMutableList() ?: return
        filterRemotes()
        recyclerViewAdapter?.newData(remotes!!)
        if (remotes!!.size == 1) {
            val hostContext = hostContext
            val currentRemotes = remotes
            if (hostContext != null && currentRemotes != null) {
                lifecycleScope.launch {
                    AppShortcutsHelper.populateAppShortcuts(hostContext.applicationContext, currentRemotes)
                }
            }
        }
    }

    private fun onRemoteRecreated() {
        remotes = rclone?.remotes?.toMutableList() ?: return
        filterRemotes()
        recyclerViewAdapter = RemotesRecyclerViewAdapter(remotes!!, remoteClickListener, this)
        refreshFragment()
        if (remotes!!.size == 1) {
            val hostContext = hostContext
            val currentRemotes = remotes
            if (hostContext != null && currentRemotes != null) {
                lifecycleScope.launch {
                    AppShortcutsHelper.populateAppShortcuts(hostContext.applicationContext, currentRemotes)
                }
            }
        }
    }

    private fun refreshFragment() {
        if (fragmentManager == null || isStateSaved) {
            return
        }

        val fragmentTransaction: FragmentTransaction = requireFragmentManager().beginTransaction()
        fragmentTransaction.detach(this)
        fragmentTransaction.attach(this)
        fragmentTransaction.commit()
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        if (context is OnRemoteClickListener) {
            remoteClickListener = context
        } else {
            throw RuntimeException(context.toString() + " must implement OnRemoteClickListener")
        }
        if (context is AddRemoteToNavDrawer) {
            pinToDrawerListener = context
        } else {
            throw RuntimeException(context.toString() + " must implement AddRemoteToNavDrawer")
        }
    }

    override fun onDetach() {
        super.onDetach()
        hostContext = null
        remoteClickListener = null
        pinToDrawerListener = null
    }

    override fun onRemoteOptionsClicked(view: View, remoteItem: RemoteItem) {
        showRemoteMenu(view, remoteItem)
    }

    private fun showRemoteMenu(view: View, remoteItem: RemoteItem) {
        val popupMenu = PopupMenu(hostContext!!, view)
        popupMenu.menuInflater.inflate(R.menu.remote_options, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            val itemID = item.itemId

            if (itemID == R.id.action_remote_properties) {
                showRemotePropertiesDialog(remoteItem)
            } else if (itemID == R.id.action_edit_remote) {
                val intent = Intent(hostContext, RemoteConfig::class.java)
                intent.putExtra(RemoteConfig.CONFIG_EDIT_TARGET, remoteItem.name)
                ActivityHelper.launchSafely(editRemoteLauncher, hostContext, intent)
            } else if (itemID == R.id.action_delete) {
                deleteRemote(remoteItem)
            } else if (itemID == R.id.action_remote_rename) {
                renameRemote(remoteItem)
            } else if (itemID == R.id.action_pin) {
                if (remoteItem.isPinned) {
                    unPinRemote(remoteItem)
                } else {
                    pinRemote(remoteItem)
                }
            } else if (itemID == R.id.action_favorite) {
                if (remoteItem.isDrawerPinned) {
                    unpinFromDrawer(remoteItem)
                } else {
                    pinToDrawer(remoteItem)
                }
            } else if (itemID == R.id.action_add_to_home_screen) {
                AppShortcutsHelper.addRemoteToHomeScreen(hostContext!!, remoteItem)
            } else {
                return@setOnMenuItemClickListener false
            }

            true
        }
        popupMenu.show()

        val pinAction = popupMenu.menu.findItem(R.id.action_pin)
        if (remoteItem.isPinned) {
            pinAction.setTitle(R.string.unpin_from_the_top)
        } else {
            pinAction.setTitle(R.string.pin_to_the_top)
        }
        if (!AppShortcutsHelper.isRequestPinShortcutSupported(hostContext!!)) {
            val addToHomeScreenAction = popupMenu.menu.findItem(R.id.action_add_to_home_screen)
            addToHomeScreenAction.isVisible = false
        }

        val favoriteAction = popupMenu.menu.findItem(R.id.action_favorite)
        if (remoteItem.isDrawerPinned) {
            favoriteAction.setTitle(R.string.unpin_from_drawer)
        } else {
            favoriteAction.setTitle(R.string.pin_to_drawer)
        }
    }

    private fun refreshRemotes() {
        remotes = filterRemotes()
        if (null != recyclerViewAdapter) {
            recyclerViewAdapter!!.newData(remotes!!)
        }
    }

    private fun filterRemotes(): MutableList<RemoteItem> {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val hiddenRemotes: Set<String>? =
            sharedPreferences.getStringSet(getString(R.string.shared_preferences_hidden_remotes), HashSet())
        remotes = rclone!!.remotes.toMutableList()
        if (hiddenRemotes != null && hiddenRemotes.isNotEmpty()) {
            val toBeHidden = ArrayList<RemoteItem>()
            for (remoteItem in remotes!!) {
                if (hiddenRemotes.contains(remoteItem.name)) {
                    toBeHidden.add(remoteItem)
                }
            }
            remotes!!.removeAll(toBeHidden)
        }
        RemoteItem.prepareDisplay(hostContext!!, remotes!!)
        Collections.sort(remotes!!)
        return remotes!!
    }

    private fun showRemotePropertiesDialog(remoteItem: RemoteItem) {
        val dialog = RemotePropertiesDialog.newInstance(remoteItem, ActivityHelper.isDarkTheme(requireActivity()))
        if (fragmentManager != null) {
            dialog.show(childFragmentManager, "remote properties")
        }
    }

    private fun showHiddenRemotesDialog() {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val hiddenRemotes = sharedPreferences.getStringSet(
            getString(R.string.shared_preferences_hidden_remotes), HashSet()
        )

        val builder = AlertDialog.Builder(hostContext!!)

        builder.setTitle(R.string.select_remotes_to_hide)
        val remotes = ArrayList(rclone!!.remotes)
        RemoteItem.prepareDisplay(hostContext!!, remotes)
        Collections.sort(remotes)
        val remoteDisplayNames = Array<CharSequence>(remotes.size) { "" }
        val remoteIds = Array(remotes.size) { "" }
        for (i in remoteDisplayNames.indices) {
            remoteDisplayNames[i] = remotes[i].displayName
            remoteIds[i] = remotes[i].name
        }

        val userSelected = ArrayList<String>()
        val checkedItems = BooleanArray(remoteDisplayNames.size)

        for (i in remoteIds.indices) {
            val remoteId = remoteIds[i]
            if (hiddenRemotes!!.contains(remoteId)) {
                userSelected.add(remoteId)
                checkedItems[i] = true
            }
        }

        builder.setMultiChoiceItems(remoteDisplayNames, checkedItems) { dialog, which, isChecked ->
            if (isChecked) {
                userSelected.add(remoteIds[which])
            } else {
                userSelected.remove(remoteIds[which])
            }
        }

        builder.setNegativeButton(R.string.cancel, null)
        builder.setPositiveButton(R.string.select) { dialog, which ->
            val editor = PreferenceManager.getDefaultSharedPreferences(hostContext!!).edit()
            editor.remove(getString(R.string.shared_preferences_hidden_remotes))

            if (userSelected.isEmpty()) {
                editor.apply()
                refreshRemotes()
                return@setPositiveButton
            }

            val updatedHiddenRemotesIds: Set<String> = HashSet(userSelected)

            editor.putStringSet(getString(R.string.shared_preferences_hidden_remotes), updatedHiddenRemotesIds)
            editor.apply()
            refreshRemotes()
        }

        builder.show()
    }

    private fun pinRemote(remoteItem: RemoteItem) {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val editor = sharedPreferences.edit()

        val stringSet = sharedPreferences.getStringSet(
            getString(R.string.shared_preferences_pinned_remotes), HashSet()
        )
        val pinnedRemotes = HashSet(stringSet) // bug in android means that we have to create a copy
        pinnedRemotes.add(remoteItem.name)
        remoteItem.pin(true)

        editor.putStringSet(getString(R.string.shared_preferences_pinned_remotes), pinnedRemotes)
        editor.apply()

        val from = remotes!!.indexOf(remoteItem)
        Collections.sort(remotes!!)
        val to = remotes!!.indexOf(remoteItem)
        recyclerViewAdapter!!.moveDataItem(remotes!!, from, to)
    }

    private fun unPinRemote(remoteItem: RemoteItem) {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val editor = sharedPreferences.edit()

        val stringSet = sharedPreferences.getStringSet(
            getString(R.string.shared_preferences_pinned_remotes), HashSet()
        )
        val pinnedRemotes = HashSet(stringSet)
        if (pinnedRemotes.contains(remoteItem.name)) {
            pinnedRemotes.remove(remoteItem.name)
        }
        remoteItem.pin(false)

        editor.putStringSet(getString(R.string.shared_preferences_pinned_remotes), pinnedRemotes)
        editor.apply()

        val from = remotes!!.indexOf(remoteItem)
        Collections.sort(remotes!!)
        val to = remotes!!.indexOf(remoteItem)
        recyclerViewAdapter!!.moveDataItem(remotes!!, from, to)
    }

    private fun pinToDrawer(remoteItem: RemoteItem) {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val editor = sharedPreferences.edit()

        val stringSet = sharedPreferences.getStringSet(
            getString(R.string.shared_preferences_drawer_pinned_remotes), HashSet()
        )
        val pinnedRemotes = HashSet(stringSet) // bug in android means that we have to create a copy
        pinnedRemotes.add(remoteItem.name)
        remoteItem.setDrawerPinned(true)

        editor.putStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), pinnedRemotes)
        editor.apply()

        pinToDrawerListener!!.addRemoteToNavDrawer()
    }

    private fun unpinFromDrawer(remoteItem: RemoteItem) {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val editor = sharedPreferences.edit()

        val stringSet = sharedPreferences.getStringSet(
            getString(R.string.shared_preferences_drawer_pinned_remotes), HashSet()
        )
        val pinnedRemotes = HashSet(stringSet)
        if (pinnedRemotes.contains(remoteItem.name)) {
            pinnedRemotes.remove(remoteItem.name)
        }
        remoteItem.setDrawerPinned(false)

        editor.putStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), pinnedRemotes)
        editor.apply()

        pinToDrawerListener!!.removeRemoteFromNavDrawer()
    }

    private fun renameRemote(remoteItem: RemoteItem) {
        val builder = AlertDialog.Builder(hostContext!!)

        val pref = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val remoteNameEdit = EditText(hostContext!!)
        val initialText = remoteItem.displayName
        remoteNameEdit.setText(initialText)
        builder.setView(remoteNameEdit)
        builder.setNegativeButton(R.string.cancel, null)
        builder.setPositiveButton(R.string.select) { dialog, which ->
            val displayName = remoteNameEdit.text.toString()
            val renamedRemotes = pref.getStringSet(getString(R.string.pref_key_renamed_remotes), HashSet())
            renamedRemotes!!.add(remoteItem.name)
            pref.edit()
                .putString(getString(R.string.pref_key_renamed_remote_prefix, remoteItem.name), displayName)
                .putStringSet(getString(R.string.pref_key_renamed_remotes), renamedRemotes)
                .apply()
            remoteItem.displayName = displayName
            refreshRemotes()
        }
        builder.setTitle(R.string.rename_remote)
        builder.show()
    }

    private fun deleteRemote(remoteItem: RemoteItem) {
        val builder = AlertDialog.Builder(hostContext!!)
        builder.setTitle(R.string.delete_remote_title)
        builder.setMessage(remoteItem.displayName)
        builder.setNegativeButton(R.string.cancel, null)
        builder.setPositiveButton(R.string.delete) { dialog, which ->
            deleteRemoteConfirmed(remoteItem)
        }
        builder.show()
    }

    private fun deleteRemoteConfirmed(remoteItem: RemoteItem) {
        val appContext = (hostContext ?: return).applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                rclone?.deleteRemote(remoteItem.name)
            }
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)
            val editor = sharedPreferences.edit()

            val pinnedRemotes = sharedPreferences.getStringSet(
                appContext.getString(R.string.shared_preferences_pinned_remotes), HashSet()
            )
            if (pinnedRemotes!!.contains(remoteItem.name)) {
                pinnedRemotes.remove(remoteItem.name)
                editor.putStringSet(appContext.getString(R.string.shared_preferences_pinned_remotes), HashSet(pinnedRemotes))
                editor.apply()
            }

            val hiddenRemotes = sharedPreferences.getStringSet(
                appContext.getString(R.string.shared_preferences_hidden_remotes), HashSet()
            )
            if (hiddenRemotes!!.contains(remoteItem.name)) {
                hiddenRemotes.remove(remoteItem.name)
                editor.putStringSet(appContext.getString(R.string.shared_preferences_hidden_remotes), HashSet(hiddenRemotes))
                editor.apply()
            }

            lifecycleScope.launch {
                AppShortcutsHelper.removeAppShortcut(appContext, remoteItem.name)
            }

            val drawerPinnedRemote = sharedPreferences.getStringSet(
                appContext.getString(R.string.shared_preferences_drawer_pinned_remotes), HashSet()
            )
            if (drawerPinnedRemote!!.contains(remoteItem.name)) {
                drawerPinnedRemote.remove(remoteItem.name)
                editor.putStringSet(appContext.getString(R.string.shared_preferences_drawer_pinned_remotes), HashSet(drawerPinnedRemote))
                editor.apply()
                pinToDrawerListener?.removeRemoteFromNavDrawer()
            }

            recyclerViewAdapter?.removeItem(remoteItem)

            if (rclone?.remotes?.isEmpty() == true) {
                refreshFragment()
            }
        }
    }

    companion object {
        @JvmStatic
        fun newInstance(): RemotesFragment {
            return RemotesFragment()
        }
    }
}
