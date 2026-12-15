package ca.pkay.rcloneexplorer.rcd

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import java.util.ArrayList

/** Builds the native environment for the rclone rcd child process. */
internal object RcdEnvironment {
    fun build(context: Context): Array<String> {
        val environmentValues = ArrayList<String>()
        val pref: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

        val proxyEnabled =
            pref.getBoolean(context.getString(R.string.pref_key_use_proxy), false)
        if (proxyEnabled) {
            val noProxy =
                pref.getString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
            val protocol =
                pref.getString(context.getString(R.string.pref_key_proxy_protocol), "http")
            val host = pref.getString(context.getString(R.string.pref_key_proxy_host), "localhost")
            val user =
                pref.getString(context.getString(R.string.pref_key_proxy_username), "user")
            val pass =
                pref.getString(context.getString(R.string.pref_key_proxy_password), "pass")
            val port = pref.getInt(context.getString(R.string.pref_key_proxy_port), 8080)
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
