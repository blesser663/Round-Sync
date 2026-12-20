package ca.pkay.rcloneexplorer.sharing

import android.content.Context
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.shell.ShellActionItem
import ca.pkay.rcloneexplorer.shell.applyShellContentInsetsWithIme
import ca.pkay.rcloneexplorer.ui.HostTopAppBar
import ca.pkay.rcloneexplorer.ui.HostTopBarMenu
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper

/** Owns the sharing activity's Compose top bar, hidden compat toolbar and loading overlay. */
@Suppress("LongParameterList", "TooManyFunctions")
internal class SharingHostChrome(
    private val activity: AppCompatActivity,
    private val onBack: () -> Unit,
    private val onMenuAction: (MenuItem) -> Unit,
    private val onCancelStatus: () -> Unit,
    private val onCloseError: () -> Unit,
    private val onRetryPreflight: () -> Unit,
) {
    private var hostTitle by mutableStateOf("")
    private var hostActions by mutableStateOf<List<ShellActionItem>>(emptyList())
    private var loadingVisible by mutableStateOf(false)
    private var modalBlocking by mutableStateOf(false)
    private var statusState by mutableStateOf(SharingStatusUiState())
    private var topBarView: ComposeView? = null
    private var statusView: ComposeView? = null
    private var fragmentContainer: BlockingFrameLayout? = null
    private lateinit var toolbar: Toolbar

    val hiddenToolbar: Toolbar
        get() = toolbar

    fun updateTitle(title: CharSequence?) {
        hostTitle = title?.toString().orEmpty()
    }

    fun updateTitle(titleRes: Int) {
        hostTitle = activity.getString(titleRes)
    }

    fun updateStatus(state: SharingStatusUiState) {
        val hasFailure = state.failure != null
        val enteringFailure = hasFailure && !modalBlocking
        topBarView?.setModalBlocked(hasFailure)
        fragmentContainer?.apply {
            blockInteractions = hasFailure
            isEnabled = !hasFailure
            setModalBlocked(hasFailure)
        }
        modalBlocking = hasFailure
        if (enteringFailure) {
            clearUnderlyingFocus()
        }
        statusState = state
        statusView?.let { view ->
            view.visibility = if (state.isVisible) View.VISIBLE else View.GONE
            val desiredHeight = statusHeight(hasFailure)
            val params = view.layoutParams
            if (params != null && params.height != desiredHeight) {
                params.height = desiredHeight
                view.layoutParams = params
            }
        }
    }

    private fun statusHeight(hasFailure: Boolean): Int =
        if (hasFailure) {
            FrameLayout.LayoutParams.MATCH_PARENT
        } else {
            FrameLayout.LayoutParams.WRAP_CONTENT
        }

    private fun ViewGroup.setModalBlocked(blocked: Boolean) {
        descendantFocusability =
            if (blocked) {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } else {
                ViewGroup.FOCUS_BEFORE_DESCENDANTS
            }
        importantForAccessibility =
            if (blocked) {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
    }

    /**
     * The status overlay lives in a separate ComposeView, so its FocusManager cannot clear
     * focus held by the top bar or fragment content. Walk those subtrees before showing the
     * modal scrim; clearing an AndroidComposeView's focus also releases its Compose focus owner.
     * Keep the status overlay subtree untouched so its own action buttons stay reachable.
     */
    private fun clearUnderlyingFocus() {
        clearViewTreeFocus(topBarView)
        clearViewTreeFocus(fragmentContainer)
    }

    private fun clearViewTreeFocus(view: View?) {
        if (view == null) return
        if (view.isFocused) {
            view.clearFocus()
        }
        if (view.isAccessibilityFocused) {
            view.performAccessibilityAction(
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS,
                null,
            )
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                clearViewTreeFocus(view.getChildAt(index))
            }
        }
    }

    fun createContentView(): View {
        val root = FrameLayout(activity)
        val column =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
            }
        column.addView(createTopBar())
        column.addView(createContent())
        toolbar = createHiddenToolbar()
        root.addView(column)
        root.addView(toolbar)
        return root
    }

    fun syncHostActions(menu: Menu) {
        hostActions =
            (0 until menu.size()).mapNotNull { index ->
                val item = menu.getItem(index)
                if (!item.isVisible || item.hasSubMenu()) return@mapNotNull null
                val title = item.title?.toString().orEmpty()
                if (title.isEmpty() && item.icon == null) return@mapNotNull null
                val iconRes =
                    when (item.itemId) {
                        R.id.action_search -> R.drawable.ic_search
                        R.id.action_sort -> R.drawable.ic_sort
                        R.id.action_new_folder -> R.drawable.ic_create_new_folder
                        else -> null
                    }
                ShellActionItem(
                    itemId = item.itemId,
                    title = title,
                    iconRes = iconRes,
                    primary = iconRes != null,
                )
            }
    }

    fun setLoading(loading: Boolean) {
        loadingVisible = loading
        activity.findViewById<View>(R.id.sharing_loading)?.visibility =
            if (loading) View.VISIBLE else View.GONE
    }

    private fun createTopBar(): ComposeView {
        val blocked = statusState.failure != null
        return ComposeView(activity)
            .apply {
                id = R.id.sharing_top_bar
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                setModalBlocked(blocked)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    val focusManager = LocalFocusManager.current
                    LaunchedEffect(modalBlocking) {
                        if (modalBlocking) {
                            focusManager.clearFocus(force = true)
                        }
                    }
                    RoundSyncHostTheme(
                        darkTheme = ActivityHelper.isDarkTheme(activity),
                    ) {
                        HostTopAppBar(
                            title = hostTitle,
                            onBack = onBack,
                            menu =
                                HostTopBarMenu(
                                    items = hostActions,
                                    onSelected = ::onHostTopBarAction,
                                ),
                        )
                    }
                }
            }.also { topBarView = it }
    }

    private fun createContent(): FrameLayout {
        val content =
            FrameLayout(activity).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    )
            }
        val container =
            BlockingFrameLayout(activity).apply {
                id = R.id.flFragment
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
            }
        fragmentContainer = container
        val blocked = statusState.failure != null
        container.blockInteractions = blocked
        container.isEnabled = !blocked
        container.setModalBlocked(blocked)
        content.addView(container)
        content.addView(createLoadingView())
        content.addView(createStatusView())
        applyShellContentInsetsWithIme(content)
        return content
    }

    private fun createLoadingView(): ComposeView =
        ComposeView(activity).apply {
            id = R.id.sharing_loading
            visibility = View.GONE
            layoutParams =
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme(
                    darkTheme = ActivityHelper.isDarkTheme(activity),
                ) {
                    // Keep the indeterminate progress animation out of the composition while hidden.
                    if (loadingVisible) {
                        RoundSyncLoadingState(label = stringResource(R.string.loading))
                    }
                }
            }
        }

    private fun createStatusView(): ComposeView {
        val blocked = statusState.failure != null
        val view =
            ComposeView(activity).apply {
                id = R.id.sharing_status
                visibility = if (statusState.isVisible) View.VISIBLE else View.GONE
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        statusHeight(blocked),
                    )
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncHostTheme(
                        darkTheme = ActivityHelper.isDarkTheme(activity),
                    ) {
                        SharingStatusOverlay(
                            state = statusState,
                            onCancel = onCancelStatus,
                            onCloseError = onCloseError,
                            onRetry = onRetryPreflight,
                        )
                    }
                }
            }
        statusView = view
        return view
    }

    private fun createHiddenToolbar(): Toolbar =
        Toolbar(activity).apply {
            id = R.id.toolbar
            visibility = View.GONE
            layoutParams =
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                )
        }

    private fun onHostTopBarAction(itemId: Int) {
        if (statusState.failure != null) return
        val item = toolbar.menu.findItem(itemId) ?: return
        onMenuAction(item)
    }

    private class BlockingFrameLayout(
        context: Context,
    ) : FrameLayout(context) {
        var blockInteractions: Boolean = false

        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            if (blockInteractions) {
                true
            } else {
                super.dispatchTouchEvent(event)
            }
    }
}
