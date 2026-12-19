package ca.pkay.rcloneexplorer.dialogs

import android.app.Dialog
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import de.felixnuesse.extract.settings.language.LanguagePickerDialog
import org.robolectric.Shadows.shadowOf
import java.util.Locale

class DialogTestHostActivity :
    FragmentActivity(),
    InputDialog.OnPositive,
    SortDialog.OnClickListener,
    LanguagePickerDialog.OnLocaleSelected {
    var inputPositiveCallback: ((String?, String) -> Unit)? = null
    var sortCallback: ((Int, Int) -> Unit)? = null
    var languageCallback: ((Locale) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
    }

    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        inputPositiveCallback?.invoke(tag, input)
    }

    override fun onPositiveButtonClick(
        sortById: Int,
        sortOrderId: Int,
    ) {
        sortCallback?.invoke(sortById, sortOrderId)
    }

    override fun onLocaleSelected(locale: Locale) {
        languageCallback?.invoke(locale)
    }
}

fun FragmentActivity.showDialogFragment(
    fragment: DialogFragment,
    tag: String = "dialog",
): Dialog {
    fragment.show(supportFragmentManager, tag)
    val looper = shadowOf(Looper.getMainLooper())
    looper.idle()
    flushComposeTasks(24)
    looper.idle()
    return checkNotNull(fragment.dialog) { "Dialog was not created" }
}

fun Dialog.semanticsNodes(merged: Boolean = false): List<SemanticsNode> {
    val decor = requireNotNull(window).decorView
    val ownerView = findSemanticsOwnerView(decor) ?: error("Compose semantics owner not found")
    val owner = ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
    val root = if (merged) owner.rootSemanticsNode else owner.unmergedRootSemanticsNode

    fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
    return flatten(root)
}

fun findSemanticsOwnerView(view: View): View? =
    if (view.javaClass.methods.any { it.name == "getSemanticsOwner" }) {
        view
    } else if (view is ViewGroup) {
        (0 until view.childCount)
            .asSequence()
            .mapNotNull { findSemanticsOwnerView(view.getChildAt(it)) }
            .firstOrNull()
    } else {
        null
    }

private fun SemanticsNode.boundsContain(other: SemanticsNode): Boolean {
    val outer = boundsInRoot
    val inner = other.boundsInRoot
    return outer.left <= inner.left &&
        outer.top <= inner.top &&
        outer.right >= inner.right &&
        outer.bottom >= inner.bottom
}

fun List<SemanticsNode>.clickableWithText(text: String): SemanticsNode {
    firstOrNull { it.config.contains(SemanticsActions.OnClick) && it.hasText(text) }?.let { return it }
    val label = first { it.hasText(text) }
    return first { node ->
        node.config.contains(SemanticsActions.OnClick) && node.boundsContain(label)
    }
}

fun List<SemanticsNode>.clickableWithDescription(description: String): SemanticsNode {
    firstOrNull {
        it.config.contains(SemanticsActions.OnClick) && it.contentDescriptions().contains(description)
    }?.let { return it }
    val label = first { it.contentDescriptions().contains(description) }
    return first { node ->
        node.config.contains(SemanticsActions.OnClick) && node.boundsContain(label)
    }
}

fun Dialog.tapScrim() {
    val decor = requireNotNull(window).decorView
    ensureLaidOut(decor)
    val downTime = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 2f, 2f, 0)
    decor.dispatchTouchEvent(down)
    down.recycle()
    val up = MotionEvent.obtain(downTime, downTime + 16, MotionEvent.ACTION_UP, 2f, 2f, 0)
    decor.dispatchTouchEvent(up)
    up.recycle()
    val looper = shadowOf(Looper.getMainLooper())
    looper.idle()
    flushComposeTasks(16)
    looper.idle()
}

fun Dialog.pressBackAndIdle() {
    onBackPressed()
    val looper = shadowOf(Looper.getMainLooper())
    looper.idle()
    flushComposeTasks(16)
    looper.idle()
}

private fun ensureLaidOut(decor: View) {
    if (decor.width > 0 && decor.height > 0) return
    val width = 720
    val height = 1280
    decor.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    decor.layout(0, 0, width, height)
}

fun idleMainAndCompose() {
    val looper = shadowOf(Looper.getMainLooper())
    looper.idle()
    flushComposeTasks(24)
    looper.idle()
}

fun Dialog.setEditableText(text: String) {
    val field = semanticsNodes().first { it.config.contains(SemanticsProperties.EditableText) }
    val action = checkNotNull(field.config[SemanticsActions.SetText].action) { "SetText action missing" }
    check(action.invoke(AnnotatedString(text))) { "SetText action was rejected" }
    idleMainAndCompose()
}

fun Dialog.editableTextValue(): String {
    val field = semanticsNodes().first { it.config.contains(SemanticsProperties.EditableText) }
    return field.config[SemanticsProperties.EditableText].text
}
