package ca.pkay.rcloneexplorer.Activities

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.AsyncTask
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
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
    private var isDataReady = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        setContentView(R.layout.activity_sharing)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        val rclone = Rclone(this)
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

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val currentFragment = fragment
        if (currentFragment != null && currentFragment is ShareFragment) {
            if (currentFragment.onBackButtonPressed()) {
                return
            }
        }
        super.onBackPressed()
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
        UploadTask(this, remote, path).execute()
    }

    private fun copyFile(intent: Intent) {
        val uri: Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM)
        if (uri == null) {
            finish()
        }
        isDataReady = false
        CopyFile(this, uri).execute()
    }

    private fun copyFiles(intent: Intent) {
        val uris: ArrayList<Uri>? = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        if (uris == null) {
            finish()
        }
        isDataReady = false
        CopyFile(this, uris).execute()
    }

    @SuppressLint("StaticFieldLeak")
    private inner class UploadTask(
        private val context: Context,
        private val remote: RemoteItem,
        private val path: String?
    ) : AsyncTask<Void, Void, Void>() {

        private var loadingDialog: LoadingDialog? = null

        override fun onPreExecute() {
            super.onPreExecute()
            val dialog = LoadingDialog()
                .setTitle(R.string.loading)
                .setNegativeButton(R.string.cancel)
                .setOnNegativeListener { cancel(true) }
            loadingDialog = dialog
            dialog.show(supportFragmentManager, "loading dialog")
        }

        override fun doInBackground(vararg voids: Void?): Void? {
            while (!isDataReady) {
                try {
                    Thread.sleep(3000)
                } catch (e: InterruptedException) {
                    FLog.e(TAG, "UploadTask/doInBackground: error waiting for data", e)
                }
            }
            return null
        }

        override fun onPostExecute(aVoid: Void?) {
            super.onPostExecute(aVoid)
            Dialogs.dismissSilently(loadingDialog)

            for (uploadFile in uploadList) {
                EphemeralTaskManager.queueUpload(context, remote, uploadFile, path!!)
            }
            finish()
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class CopyFile : AsyncTask<Void, Void, Boolean> {

        private val TAG = "SharingActvty/CopyFile"
        private val context: Context
        private val uris: List<Uri?>?

        constructor(context: Context, uri: Uri?) : super() {
            this.context = context
            uris = listOf(uri)
        }

        constructor(context: Context, uris: ArrayList<Uri>?) : super() {
            this.context = context
            this.uris = uris?.map { it as Uri? }
        }

        override fun doInBackground(vararg voids: Void?): Boolean {
            var success = true
            for (uri in uris!!) {
                if (null == uri || null == uri.scheme || null == uri.path) {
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
                val outFile = File(cacheDir, fileName)
                try {
                    contentResolver.openInputStream(uri).use { input ->
                        FileOutputStream(outFile).use { output ->
                            if (null == input) {
                                success = false
                            } else {
                                uploadList.add(outFile.absolutePath)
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
            return success
        }

        private fun resolveName(uri: Uri): String {
            val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
            contentResolver.query(uri, projection, null, null, null).use { cursor ->
                if (null != cursor && cursor.moveToFirst()) {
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

        override fun onPostExecute(success: Boolean) {
            super.onPostExecute(success)
            if (!success) {
                Toasty.error(
                    context,
                    getString(R.string.error_retrieving_files),
                    Toast.LENGTH_LONG,
                    true
                ).show()
                finish()
            }
            isDataReady = true
        }
    }
}
