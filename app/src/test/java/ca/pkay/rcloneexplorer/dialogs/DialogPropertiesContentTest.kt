package ca.pkay.rcloneexplorer.dialogs

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Dialogs.FilePropertiesDialogContent
import ca.pkay.rcloneexplorer.Dialogs.RemotePropertiesDialogContent
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.ui.FilePropertiesUiState
import ca.pkay.rcloneexplorer.ui.HashKind
import ca.pkay.rcloneexplorer.ui.RemotePropertiesUiState
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DialogPropertiesContentTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchHost(): ShellHostActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

    private fun pump() {
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(24)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    @Suppress("LongMethod")
    fun filePropertiesContentShowsConditionalRowsAndDispatchesHashClicks() {
        val activity = launchHost()
        val remote = RemoteItem("drive", "drive")
        val item =
            FileItem(
                remote,
                "drive:file.txt",
                "file.txt",
                2048,
                "2026-06-01T00:00:00Z",
                "text/plain",
                false,
                false,
            )
        val state =
            mutableStateOf(
                FilePropertiesUiState(
                    item = item,
                    showModifiedTime = true,
                    showSize = true,
                    showHashes = true,
                ),
            )
        val hashClicks = mutableListOf<HashKind>()
        var dismissals = 0
        activity.showContent {
            RoundSyncHostTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    FilePropertiesDialogContent(
                        state = state.value,
                        onHashClick = { hashClicks += it },
                        onDismiss = { dismissals++ },
                    )
                }
            }
        }
        pump()
        var nodes = activity.composeView.semanticsNodes()
        assertTrue(
            nodes.any {
                it.hasText(activity.getString(R.string.properties)) &&
                    it.config.contains(SemanticsProperties.Heading)
            },
        )
        assertTrue(nodes.any { it.hasText("file.txt") })
        assertTrue(nodes.any { it.hasText(item.formattedModTime) })
        assertTrue(nodes.any { it.hasText(item.humanReadableSize) })

        assertTrue(nodes.clickableWithText(activity.getString(R.string.md5)).click())
        pump()
        assertTrue(nodes.clickableWithText(activity.getString(R.string.sha1)).click())
        pump()
        assertEquals(listOf(HashKind.MD5, HashKind.SHA1), hashClicks)

        state.value = state.value.copy(md5Text = "abc123", md5Selectable = true)
        pump()
        nodes = activity.composeView.semanticsNodes()
        val hashNode = nodes.first { it.hasText("abc123") }
        assertTrue(hashNode.config.contains(SemanticsProperties.LiveRegion))
        assertEquals(LiveRegionMode.Polite, hashNode.config[SemanticsProperties.LiveRegion])

        assertTrue(nodes.clickableWithText(activity.getString(R.string.ok)).click())
        pump()
        assertEquals(1, dismissals)

        state.value = state.value.copy(showModifiedTime = false, showSize = false, showHashes = false)
        pump()
        nodes = activity.composeView.semanticsNodes()
        assertFalse(nodes.any { it.hasText(activity.getString(R.string.modified_time)) })
        assertFalse(nodes.any { it.hasText(activity.getString(R.string.size)) })
        assertFalse(nodes.any { it.hasText(activity.getString(R.string.md5)) })
        assertFalse(nodes.any { it.hasText(activity.getString(R.string.sha1)) })
        assertTrue(nodes.any { it.hasText("file.txt") })
    }

    @Test
    fun remotePropertiesContentShowsAuthorizationAndStorageActions() {
        val activity = launchHost()
        val state =
            mutableStateOf(
                RemotePropertiesUiState(
                    remoteName = "Drive Remote",
                    showAuthorization = true,
                ),
            )
        var reloads = 0
        var reconnects = 0
        var dismissals = 0
        activity.showContent {
            RoundSyncHostTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    RemotePropertiesDialogContent(
                        state = state.value,
                        onReloadStorage = { reloads++ },
                        onReconnect = { reconnects++ },
                        onDismiss = { dismissals++ },
                    )
                }
            }
        }
        pump()
        var nodes = activity.composeView.semanticsNodes()
        assertTrue(nodes.any { it.hasText("Drive Remote") })
        nodes.clickableWithText(activity.getString(R.string.remote_properties_storage_usage)).click()
        pump()
        assertEquals(1, reloads)
        nodes = activity.composeView.semanticsNodes()
        nodes.clickableWithText(activity.getString(R.string.remote_properties_authorize_tap)).click()
        pump()
        assertEquals(1, reconnects)
        nodes = activity.composeView.semanticsNodes()
        assertTrue(nodes.clickableWithText(activity.getString(R.string.ok)).click())
        pump()
        assertEquals(1, dismissals)

        state.value =
            RemotePropertiesUiState(
                remoteName = "Drive Remote",
                showAuthorization = false,
                storageText = "5 MB used",
            )
        pump()
        nodes = activity.composeView.semanticsNodes()
        assertTrue(nodes.any { it.hasText("5 MB used") })
        assertFalse(nodes.any { it.hasText(activity.getString(R.string.tap_to_calculate)) })
        assertFalse(nodes.any { it.hasText(activity.getString(R.string.remote_properties_authorize_tap)) })
    }
}
