package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import ca.pkay.rcloneexplorer.Fragments.LogFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

class LogFragmentWiringHostActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        val container =
            FrameLayout(this).apply {
                id = R.id.flFragment
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
            }
        setContentView(container)
    }
}

@RunWith(RobolectricTestRunner::class)
class LogFragmentWiringTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun awaitRetryNode(
        composeView: ComposeView,
        retryLabel: String,
    ): SemanticsNode? {
        repeat(64) {
            flushComposeTasks(1)
            val node =
                composeView.semanticsNodes(merged = true).firstOrNull { node ->
                    node.hasText(retryLabel) && node.config.contains(SemanticsActions.OnClick)
                }
            if (node != null) return node
        }
        return null
    }

    @Test
    fun errorStateRetryButtonRefreshesFragmentViewModel() {
        val controller = Robolectric.buildActivity(LogFragmentWiringHostActivity::class.java).create()
        val activity = controller.get()
        val fragment = LogFragment.newInstance()
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, "log")
            .commitNow()

        var refreshCalls = 0
        val testViewModel =
            LogViewModel(
                loadEntries = {
                    refreshCalls++
                    error("unable to read log")
                },
                ioDispatcher = Dispatchers.Unconfined,
            )
        val factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(LogViewModel::class.java))
                    return testViewModel as T
                }
            }
        assertSame(testViewModel, ViewModelProvider(fragment, factory)[LogViewModel::class.java])

        controller.start().resume().visible()
        assertTrue("Fragment resume should refresh logs", refreshCalls >= 1)

        val retryLabel = activity.getString(R.string.log_retry)
        val composeView = fragment.requireView() as ComposeView
        val retryNode = awaitRetryNode(composeView, retryLabel)
        assertNotNull("LogFragment must render a Retry action when loading fails", retryNode)

        val callsBeforeRetry = refreshCalls
        retryNode!!.config[SemanticsActions.OnClick].action?.invoke()
        repeat(16) { flushComposeTasks(1) }
        assertEquals(callsBeforeRetry + 1, refreshCalls)
    }
}
