package ca.pkay.rcloneexplorer.Activities

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.MarkdownView

class ChangelogActivity : AboutScreen(R.layout.activity_changelog) {
    override fun bindContent() {
        findViewById<MarkdownView>(R.id.markdownView).loadAsset("changelog.md")
    }
}
