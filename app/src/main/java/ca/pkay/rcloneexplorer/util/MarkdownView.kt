package ca.pkay.rcloneexplorer.util

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.AttributeSet
import android.webkit.WebView
import android.widget.Toast
import es.dmoral.toasty.Toasty
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.markdownj.MarkdownProcessor

class MarkdownView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    WebView(patchContext(context), attrs) {
    private var loading: Job? = null
    private var loadingScope: CoroutineScope? = null

    fun loadAsset(path: String) {
        cancelLoading()
        val assets = context.assets
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        loadingScope = scope
        loading = scope.launch {
            try {
                val html = withContext(Dispatchers.IO) {
                    val markdown = assets.open(path).bufferedReader().useLines { lines ->
                        lines.joinToString("\n", postfix = "\n")
                    }
                    MarkdownProcessor().markdown(markdown)
                }
                loadDataWithBaseURL("local://", html, "text/html", "UTF-8", null)
            } catch (error: IOException) {
                FLog.e("MarkdownView", "Could not load asset", error)
                loadUrl("about:blank")
            }
        }
    }

    private fun cancelLoading() {
        loading?.cancel()
        loading = null
        loadingScope?.cancel()
        loadingScope = null
    }

    override fun onDetachedFromWindow() {
        cancelLoading()
        super.onDetachedFromWindow()
    }

    companion object {
        private fun patchContext(context: Context): Context =
            if (Build.VERSION.SDK_INT == 23) context.createConfigurationContext(Configuration()) else context

        fun closeOnMissingWebView(host: Activity, error: Exception) {
            if (generateSequence<Throwable>(error) { it.cause }.none {
                    it.message?.contains("No WebView installed") == true
                }) throw error
            FLog.e("MarkdownView", "Missing WebView", error)
            Toasty.error(host.applicationContext, "Install WebView and try again", Toast.LENGTH_LONG, true).show()
            host.finish()
        }
    }
}
