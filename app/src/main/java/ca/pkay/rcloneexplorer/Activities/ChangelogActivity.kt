package ca.pkay.rcloneexplorer.Activities

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.MarkdownActivity

class ChangelogActivity : MarkdownActivity() {
    override val titleRes = R.string.title_activity_changelog

    override val assetPath = "changelog.md"
}
