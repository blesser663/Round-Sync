package ca.pkay.rcloneexplorer.Services

import android.app.IntentService
import android.content.Intent
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog

class ThumbnailsLoadingService : IntentService("ca.pkay.rcexplorer.ThumbnailLoadingService") {

    private lateinit var rclone: Rclone
    private var process: Process? = null

    companion object {
        private const val TAG = "ThumbnailsLoadingSvc"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.ThumbnailsLoadingService.REMOTE_ARG"
        const val HIDDEN_PATH = "ca.pkay.rcexplorer.ThumbnailsLoadingService.HIDDEN_PATH"
        const val SERVER_PORT = "ca.pkay.rcexplorer.ThumbnailsLoadingService.PORT"
    }

    override fun onCreate() {
        super.onCreate()
        rclone = Rclone(this)
    }

    override fun onHandleIntent(intent: Intent?) {
        if (intent == null) {
            return
        }

        val remote: RemoteItem? = intent.getParcelableExtra(REMOTE_ARG)
        val hiddenPath = "/" + intent.getStringExtra(HIDDEN_PATH) + '/' + remote!!.name
        val serverPort = intent.getIntExtra(SERVER_PORT, 29179)
        FLog.d(TAG, "onHandleIntent: hiddenPath=%s", hiddenPath)
        val runningProcess = rclone.serve(
            Rclone.SERVE_PROTOCOL_HTTP, serverPort, false, null, null, remote!!, "", hiddenPath
        )
        process = runningProcess
        if (runningProcess != null) {
            try {
                if (PreferenceManager.getDefaultSharedPreferences(this)
                        .getBoolean(getString(R.string.pref_key_logs), false)
                ) {
                    Thread { rclone.logErrorOutput(runningProcess) }.start()
                }
                runningProcess.waitFor()
            } catch (e: InterruptedException) {
                FLog.e(TAG, "onHandleIntent: error waiting for process", e)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        process?.destroy()
    }
}
