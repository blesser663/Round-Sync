package ca.pkay.rcloneexplorer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.MarkdownView

abstract class MarkdownActivity : AppCompatActivity() {
    @get:StringRes
    protected abstract val titleRes: Int

    protected abstract val assetPath: String

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val content =
            ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncHostTheme {
                        MarkdownScreen(
                            assetPath = assetPath,
                            title = stringResource(titleRes),
                            onBack = { onBackPressedDispatcher.onBackPressed() },
                        )
                    }
                }
            }
        setContentView(content)
    }
}

@Composable
internal fun MarkdownScreen(
    assetPath: String,
    title: String,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            RoundSyncTopAppBar(
                title = title,
                onBack = onBack,
            )
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(
                        horizontal = RoundSyncSpacing.PageHorizontal,
                        vertical = RoundSyncSpacing.Small,
                    ),
            contentAlignment = Alignment.TopCenter,
        ) {
            AndroidView(
                modifier =
                    Modifier
                        .widthIn(max = RoundSyncSpacing.FormContentMaxWidth)
                        .fillMaxSize(),
                factory = { context -> createMarkdownView(context, assetPath) },
            )
        }
    }
}

@Suppress("TooGenericExceptionCaught")
private fun createMarkdownView(
    context: Context,
    assetPath: String,
): View =
    try {
        MarkdownView(context).apply { loadAsset(assetPath) }
    } catch (error: Exception) {
        // WebView inflation failures are platform-specific; preserve the legacy graceful exit.
        val activity = context.findActivity()
        if (activity == null) throw error
        MarkdownView.closeOnMissingWebView(activity, error)
        FrameLayout(context)
    }

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
