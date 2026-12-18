package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Activities.AboutContent
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AboutContentTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    @Test
    fun aboutContentKeepsRequiredLabelsAndActions() {
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
        var changelogClicks = 0
        var contributorsClicks = 0
        var librariesClicks = 0
        activity.composeView.setContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                AboutContent(
                    versionName = "3.0.0",
                    onOpenLink = {},
                    onChangelog = { changelogClicks++ },
                    onContributors = { contributorsClicks++ },
                    onLibraries = { librariesClicks++ },
                    rcloneVersionOverride = "1.71.0",
                )
            }
        }
        flushComposeTasks(24)

        val nodes = activity.composeView.semanticsNodes(merged = true)
        val texts = nodes.flatMap { it.textValues() }
        val labels =
            listOf(
                activity.getString(R.string.app_version),
                activity.getString(R.string.rclone_version),
                activity.getString(R.string.changelog),
                activity.getString(R.string.license_and_contributors),
                activity.getString(R.string.credits_libraries),
                activity.getString(R.string.star_on_github),
                activity.getString(R.string.report_a_bug),
                activity.getString(R.string.maintainer_name),
                activity.getString(R.string.old_maintainer_name),
                activity.getString(R.string.author_name),
                "3.0.0",
                "1.71.0",
            )
        for (label in labels) {
            assertTrue("Missing About content: $label", texts.contains(label))
        }

        assertTrue(nodes.first { it.hasText(activity.getString(R.string.changelog)) }.click())
        assertTrue(
            nodes
                .first { it.hasText(activity.getString(R.string.license_and_contributors)) }
                .click(),
        )
        assertTrue(
            nodes.first { it.hasText(activity.getString(R.string.credits_libraries)) }.click(),
        )
        assertEquals(1, changelogClicks)
        assertEquals(1, contributorsClicks)
        assertEquals(1, librariesClicks)
    }
}
