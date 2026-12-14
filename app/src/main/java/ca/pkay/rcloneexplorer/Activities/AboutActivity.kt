package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.TextView
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration

class AboutActivity : AboutScreen(R.layout.activity_about) {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun bindContent() {
        findViewById<TextView>(R.id.version_number).text = BuildConfig.VERSION_NAME
        findViewById<TextView>(R.id.rclone_version).text = Rclone(this).getRcloneVersion()
        fun screen(id: Int, target: Class<out AboutScreen>) {
            findViewById<View>(id).setOnClickListener { startActivity(Intent(this, target)) }
        }
        fun link(id: Int, url: Int) {
            findViewById<View>(id).setOnClickListener { openLink(getString(url)) }
        }
        screen(R.id.changelog, ChangelogActivity::class.java)
        screen(R.id.contributors, ContributorActivity::class.java)
        screen(R.id.open_source_libraries, AboutLibsActivity::class.java)
        link(R.id.star_on_github, R.string.github_app_url)
        link(R.id.report_bug, R.string.github_issue_url)
        link(R.id.author_github_link, R.string.github_author_url)
        link(R.id.maintainer_github_link, R.string.github_maintainer_url)
        link(R.id.old_maintainer_github_link, R.string.github_maintainer_url)
    }
}
