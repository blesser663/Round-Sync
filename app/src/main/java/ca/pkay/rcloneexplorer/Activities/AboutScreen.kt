package ca.pkay.rcloneexplorer.Activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.LayoutRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.MarkdownView

abstract class AboutScreen(@LayoutRes private val layout: Int) : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        try {
            setContentView(layout)
        } catch (error: Exception) {
            MarkdownView.closeOnMissingWebView(this, error)
            return
        }
        setSupportActionBar(findViewById<Toolbar>(R.id.toolbar))
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
        }
        bindContent()
    }

    protected abstract fun bindContent()

    protected fun openLink(url: String) {
        ActivityHelper.tryStartActivity(this, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }
}
