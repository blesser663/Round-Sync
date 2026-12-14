package ca.pkay.rcloneexplorer.Activities

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.MarkdownView

class ContributorActivity : AboutScreen(R.layout.activity_contributors) {
    override fun bindContent() {
        findViewById<MarkdownView>(R.id.markdownView).loadAsset("contributors.md")
    }
}
