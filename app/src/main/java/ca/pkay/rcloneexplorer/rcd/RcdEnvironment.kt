package ca.pkay.rcloneexplorer.rcd

import android.content.Context
import android.os.Build
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.proxyEnvironmentSettings
import java.util.ArrayList

/** Builds the native environment for the rclone rcd child process. */
internal object RcdEnvironment {
    fun build(context: Context): Array<String> {
        val environmentValues = ArrayList<String>()
        val settings = SettingsStore(context).proxyEnvironmentSettings()

        if (settings != null) {
            val noProxy = settings.noProxyHosts
            val protocol = settings.protocol
            val host = settings.host
            val user = settings.username
            val pass = settings.password
            val port = settings.port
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

        // Android 6 and older can reject chtimes on shared storage (rclone issues
        // #2446 and #4471). Keep the workaround scoped to affected OS versions:
        // the flag disables local modtime precision, which makes ordinary syncs
        // fall back to size-only checks.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            environmentValues.add("RCLONE_LOCAL_NO_SET_MODTIME=true")
        }
        return environmentValues.toTypedArray()
    }
}
