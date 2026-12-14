package ca.pkay.rcloneexplorer.Activities

import ca.pkay.rcloneexplorer.appContainer
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Fragments.ShareRemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.ArrayList

class SharingActivity : AppCompatActivity(), ShareRemotesFragment.OnRemoteClickListener,
    ShareFragment.OnShareDestinationSelected {

    companion object {
        private const val TAG = "SharingActivity"
    }

    private var fragment: Fragment? = null
    private lateinit var uploadList: ArrayList<String>
    @Volatile private var isDataReady = false
    private var uploadJob: Job? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        setContentView(R.layout.activity_sharing)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val currentFragment = fragment
                if (currentFragment is ShareFragment && currentFragment.onBackButtonPressed()) {
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })

        val rclone = appContainer.rclone
        uploadList = ArrayList()

        val shareIntent = intent
        val action = shareIntent.action
        val type = shareIntent.type

        if (Intent.ACTION_SEND == action && type != null) {
            copyFile(shareIntent)
        } else if (Intent.ACTION_SEND_MULTIPLE == action && type != null) {
            copyFiles(shareIntent)
        } else {
            finish()
            return
        }

        if (rclone.isConfigEncrypted() || !rclone.isConfigFileCreated() || rclone.remotes.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.app_not_configured)
                .setMessage(R.string.open_app_to_configure)
                .setPositiveButton(R.string.ok) { _, _ -> finish() }
                .show()
        } else {
            startRemotesFragment()
        }
    }

    private fun startRemotesFragment() {
        val remotesFragment = ShareRemotesFragment.newInstance()
        fragment = remotesFragment
        val fragmentManager = supportFragmentManager

        for (i in 0 until fragmentManager.backStackEntryCount) {
            fragmentManager.popBackStack()
        }

        fragmentManager.beginTransaction().replace(R.id.flFragment, remotesFragment).commit()
    }

    override fun onRemoteClick(remote: RemoteItem) {
        startRemote(remote)
    }

    private fun startRemote(remoteItem: RemoteItem) {
        val shareFragment = ShareFragment.newInstance(remoteItem)
        fragment = shareFragment
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.flFragment, shareFragment)
        transaction.addToBackStack(null)
        transaction.commit()
    }

    override fun onShareDestinationSelected(remote: RemoteItem, path: String?) {
        uploadJob?.cancel()
        val dialog = LoadingDialog()
            .setTitle(R.string.loading)
            .setNegativeButton(R.string.cancel)
            .setOnNegativeListener { uploadJob?.cancel() }
        uploadJob = lifecycleScope.launch {
            dialog.show(supportFragmentManager, "loading dialog")
            try {
                while (!isDataReady) {
                    delay(100)
                }
                for (uploadFile in uploadList) {
                    EphemeralTaskManager.queueUpload(this@SharingActivity, remote, uploadFile, path!!)
                }
                finish()
            } finally {
                Dialogs.dismissSilently(dialog)
            }
        }
    }

    private fun copyFile(intent: Intent) {
        val uri: Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM)
        if (uri == null) {
            finish()
            return
        }
        copyUris(listOf(uri))
    }

    private fun copyFiles(intent: Intent) {
        val uris: ArrayList<Uri>? = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        if (uris == null) {
            finish()
            return
        }
        copyUris(uris)
    }

    private fun copyUris(uris: List<Uri>) {
        isDataReady = false
        lifecycleScope.launch {
            val (success, copied) = withContext(Dispatchers.IO) { copyToCache(uris) }
            uploadList.addAll(copied)
            if (!success) {
                Toasty.error(
                    this@SharingActivity,
                    getString(R.string.error_retrieving_files),
                    Toast.LENGTH_LONG,
                    true
                ).show()
                finish()
            }
            isDataReady = true
        }
    }

    private fun copyToCache(uris: List<Uri>): Pair<Boolean, List<String>> {
        var success = true
        val copied = ArrayList<String>()
        for (uri in uris) {
            if (uri.scheme == null || uri.path == null) {
                FLog.w(TAG, "Can't copy invalid uri %s", uri)
                success = false
                continue
            }

            val fileName: String
            try {
                fileName = resolveName(uri)
            } catch (e: SecurityException) {
                success = false
                continue
            }
            // todo: encrypt external cache
            val cacheDir = externalCacheDir
            if (cacheDir == null) {
                success = false
                continue
            }
            val outFile = File(cacheDir, fileName)
            try {
                contentResolver.openInputStream(uri).use { input ->
                    FileOutputStream(outFile).use { output ->
                        if (null == input) {
                            success = false
                        } else {
                            copied.add(outFile.absolutePath)
                            val buf = ByteArray(4096)
                            var len = input.read(buf)
                            while (len > 0) {
                                output.write(buf, 0, len)
                                len = input.read(buf)
                            }
                            output.flush()
                        }
                    }
                }
            } catch (e: IOException) {
                FLog.e(TAG, "Copy error: ", e)
                success = false
            }
        }
        return success to copied
    }

    private fun resolveName(uri: Uri): String {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    val name = cursor.getString(index)
                    if (null != name) {
                        return name
                    }
                }
            }
        }
        val segments = uri.pathSegments
        if (segments.size >= 1) {
            return segments[segments.size - 1]
        }
        return "unnamed"
    }
}
