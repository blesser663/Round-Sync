package ca.pkay.rcloneexplorer.Activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.FilterViewModel
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.ui.FilterEditorCallbacks
import ca.pkay.rcloneexplorer.ui.FilterEditorScreen
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class FilterActivity : AppCompatActivity() {
    private lateinit var viewModel: FilterViewModel
    private var uiState by mutableStateOf(FilterViewModel.UiState())

    companion object {
        const val ID_EXTRA = "FILTER_EDIT_ID"
        const val SAVED_FILTER_ID_EXTRA = "filterId"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val filterId = intent.extras?.getLong(ID_EXTRA) ?: 0L
        viewModel =
            ViewModelProvider(
                this,
                FilterViewModel.factory(appContainer.dataRepository, filterId),
            )[FilterViewModel::class.java]

        val callbacks =
            FilterEditorCallbacks(
                onTitleChange = viewModel::setTitle,
                onAddEntry = viewModel::addEntry,
                onEntryChanged = viewModel::updateEntry,
                onRemoveEntry = viewModel::removeEntry,
                onSave = viewModel::save,
            )
        val onBack = { onBackPressedDispatcher.onBackPressed() }
        val content =
            ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncHostTheme {
                        FilterEditorScreen(
                            state = uiState,
                            callbacks = callbacks,
                            onBack = onBack,
                        )
                    }
                }
            }
        setContentView(content)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collect { uiState = it }
                }
                launch {
                    viewModel.effects.collect(::handleEffect)
                }
            }
        }
    }

    private fun handleEffect(effect: FilterViewModel.Effect) {
        when (effect) {
            FilterViewModel.Effect.NotFound -> {
                Toasty
                    .error(
                        this,
                        resources.getString(R.string.filteractivity_filter_not_found),
                    ).show()
                finish()
            }

            FilterViewModel.Effect.ValidationError -> {
                Toasty
                    .error(
                        applicationContext,
                        getString(R.string.filter_data_validation_error_no_title),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }

            FilterViewModel.Effect.SaveFailed -> {
                Toasty
                    .error(
                        applicationContext,
                        getString(R.string.filteractivity_filter_save_failed),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }

            is FilterViewModel.Effect.Saved -> {
                val resultIntent = Intent()
                resultIntent.putExtra(SAVED_FILTER_ID_EXTRA, effect.filterId)
                setResult(Activity.RESULT_OK, resultIntent)
                finish()
            }
        }
    }
}
