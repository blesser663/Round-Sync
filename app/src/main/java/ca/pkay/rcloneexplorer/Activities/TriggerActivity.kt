package ca.pkay.rcloneexplorer.Activities

import android.content.Context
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
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.ui.TriggerEditorCallbacks
import ca.pkay.rcloneexplorer.ui.TriggerEditorScreen
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class TriggerActivity : AppCompatActivity() {
    private lateinit var viewModel: TriggerEditorViewModel
    private var uiState by mutableStateOf(TriggerEditorViewModel.UiState())

    companion object {
        const val ID_EXTRA = "TRIGGER_EDIT_ID"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val triggerId = intent.extras?.getLong(ID_EXTRA) ?: 0L
        viewModel =
            ViewModelProvider(
                this,
                TriggerEditorViewModel.factory(
                    repository = appContainer.dataRepository,
                    triggerId = triggerId,
                    queueTrigger = { trigger ->
                        appContainer.triggerService.queueSingleTrigger(trigger)
                    },
                ),
            )[TriggerEditorViewModel::class.java]

        val callbacks =
            TriggerEditorCallbacks(
                onTitleChange = viewModel::setTitle,
                onEnabledChange = viewModel::setEnabled,
                onTypeSelected = viewModel::setType,
                onIntervalSelected = viewModel::setIntervalMinutes,
                onTimeChange = viewModel::setTimeOfDay,
                onWeekdayChange = viewModel::setWeekday,
                onTargetTaskSelected = viewModel::setTargetTask,
                onSave = viewModel::save,
            )
        val onBack = { onBackPressedDispatcher.onBackPressed() }
        val content =
            ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncTheme {
                        TriggerEditorScreen(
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

    private fun handleEffect(effect: TriggerEditorViewModel.Effect) {
        when (effect) {
            TriggerEditorViewModel.Effect.NotFound -> {
                Toasty
                    .error(this, getString(R.string.triggeractivity_trigger_not_found))
                    .show()
                finish()
            }

            is TriggerEditorViewModel.Effect.ValidationError -> {
                Toasty
                    .error(
                        applicationContext,
                        getString(effect.messageRes),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }

            TriggerEditorViewModel.Effect.Finished -> {
                finish()
            }
        }
    }
}
