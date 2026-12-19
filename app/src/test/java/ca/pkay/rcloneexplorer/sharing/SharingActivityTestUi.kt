package ca.pkay.rcloneexplorer.sharing

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

internal fun collectComposeViews(activity: Activity): List<ComposeView> {
    val views = mutableListOf<ComposeView>()

    fun collect(view: View) {
        if (view is ComposeView) {
            views.add(view)
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collect(view.getChildAt(index))
            }
        }
    }
    val root = activity.window?.decorView ?: activity.findViewById<View>(android.R.id.content)
    if (root != null) collect(root)
    return views
}

internal fun allSemanticsNodes(activity: Activity): List<SemanticsNode> {
    flushComposeTasks(16)
    shadowOf(Looper.getMainLooper()).idle()
    return collectComposeViews(activity).flatMap { view ->
        runCatching { view.flushCompose() }
        runCatching { view.semanticsNodes(merged = true) }.getOrDefault(emptyList())
    }
}

internal fun statusNode(
    activity: Activity,
    tag: String,
): SemanticsNode? = allSemanticsNodes(activity).firstOrNull { it.testTag() == tag }

internal fun hasStatusText(
    activity: Activity,
    text: String,
): Boolean = allSemanticsNodes(activity).any { it.hasText(text) }

internal fun awaitStatusNode(
    activity: Activity,
    tag: String,
    timeoutMillis: Long = STATUS_TIMEOUT_MILLIS,
): SemanticsNode {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        statusNode(activity, tag)?.let { return it }
        check(System.nanoTime() < deadline) { "Timed out waiting for status node $tag" }
        Thread.sleep(5)
    }
}

internal fun awaitStatusText(
    activity: Activity,
    text: String,
    timeoutMillis: Long = STATUS_TIMEOUT_MILLIS,
) {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (hasStatusText(activity, text)) return
        check(System.nanoTime() < deadline) { "Timed out waiting for status text: $text" }
        Thread.sleep(5)
    }
}

internal fun awaitStatusGone(
    activity: Activity,
    tag: String,
    timeoutMillis: Long = STATUS_TIMEOUT_MILLIS,
) {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (statusNode(activity, tag) == null) return
        check(System.nanoTime() < deadline) { "Timed out waiting for status node $tag to disappear" }
        Thread.sleep(5)
    }
}

internal fun clickStatusAction(
    activity: Activity,
    tag: String,
) {
    val node = awaitStatusNode(activity, tag)
    check(node.config.contains(SemanticsActions.OnClick)) {
        "Status action $tag is not clickable"
    }
    check(node.click()) {
        "Status action $tag click was not handled"
    }
    shadowOf(Looper.getMainLooper()).idle()
}

private const val STATUS_TIMEOUT_MILLIS = 5_000L
