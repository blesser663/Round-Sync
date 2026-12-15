package ca.pkay.rcloneexplorer.rcd

import android.content.Context
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import java.util.ArrayList

/** Builds the native environment for the rclone rcd child process. */
internal object RcdEnvironment {
    fun build(context: Context): Array<String> {
        val environmentValues = ArrayList<String>()
        val settings = SettingsStore(context).current()

        if (settings.useProxy) {
            val noProxy = settings.noProxyHosts
            val protocol = settings.proxyProtocol
            val host = settings.proxyHost
            val user = settings.proxyUsername
            val pass = settings.proxyPassword
            val port = settings.proxyPort
            var auth = ""
            if (!(user + pass).isEmpty()) {
                auth = "$user:$pass@"
            }
            val url = "$protocol://$auth$host:$port"
            // per https://golang.org/pkg/net/http/#ProxyFromEnvironment
            environmentValues.add("http_proxy=$url")
            environmentValues.add("https_proxy=$url")
            environmentValues.add("no_proxy=$noProxy")
        }

        // if TMPDIR is not set, golang uses /data/local/tmp which is only
        // accessible for the shell user
        val tmpDir = context.cacheDir.absolutePath
        environmentValues.add("TMPDIR=$tmpDir")

        // ignore chtimes errors
        // ref: https://github.com/rclone/rclone/issues/2446
        environmentValues.add("RCLONE_LOCAL_NO_SET_MODTIME=true")
        return environmentValues.toTypedArray()
    }
}
