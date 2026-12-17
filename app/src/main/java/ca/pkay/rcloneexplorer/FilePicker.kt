package ca.pkay.rcloneexplorer

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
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
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.ui.FilePickerEvent
import ca.pkay.rcloneexplorer.ui.FilePickerScreen
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch
import java.io.File

class FilePicker : AppCompatActivity() {
    private lateinit var viewModel: FilePickerViewModel
    private var uiState by mutableStateOf(FilePickerState())

    private val backCallback =
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val state = viewModel.state.value
                if (state.isAtRoot) {
                    if (!state.destinationPickerType && state.hasSelection) {
                        viewModel.complete()
                    } else {
                        finish()
                    }
                } else {
                    val before = state.currentPath
                    viewModel.navigateUp()
                    if (viewModel.state.value.currentPath == before) {
                        if (!state.destinationPickerType && state.hasSelection) {
                            viewModel.complete()
                        } else {
                            finish()
                        }
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        onBackPressedDispatcher.addCallback(this, backCallback)

        viewModel =
            ViewModelProvider(
                this,
                ViewModelProvider.AndroidViewModelFactory.getInstance(application),
            )[FilePickerViewModel::class.java]
        restoreViewModel(savedInstanceState)
        uiState = viewModel.state.value

        val content =
            ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncTheme {
                        FilePickerScreen(
                            state = uiState,
                            onEvent = ::onEvent,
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

    private fun restoreViewModel(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            viewModel.initialize(
                destinationPickerType = intent.getBooleanExtra(FILE_PICKER_PICK_DESTINATION_TYPE, false),
                savedPath = null,
                savedSelection = null,
            )
        } else {
            viewModel.initialize(
                destinationPickerType = savedInstanceState.getBoolean(SAVED_DESTINATION_PICKER_TYPE),
                savedPath = savedInstanceState.getString(SAVED_PATH),
                savedSelection = savedInstanceState.getStringArrayList(SAVED_SELECTED_ITEMS),
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = viewModel.state.value
        outState.putString(SAVED_PATH, state.currentPath)
        outState.putBoolean(SAVED_DESTINATION_PICKER_TYPE, state.destinationPickerType)
        if (state.hasSelection) {
            outState.putStringArrayList(SAVED_SELECTED_ITEMS, ArrayList(state.selectedPaths))
        }
    }

    private fun onEvent(event: FilePickerEvent) {
        when (event) {
            FilePickerEvent.Back -> {
                onBackPressedDispatcher.onBackPressed()
            }

            FilePickerEvent.Confirm -> {
                viewModel.complete()
            }

            FilePickerEvent.ToggleSelectAll -> {
                viewModel.toggleSelectAll()
            }

            FilePickerEvent.Retry -> {
                viewModel.retry()
            }

            is FilePickerEvent.EntryClicked -> {
                if (event.entry.isDir) {
                    viewModel.openDirectory(event.entry.path)
                } else if (!viewModel.state.value.destinationPickerType) {
                    viewModel.toggleSelection(event.entry.path)
                }
            }

            is FilePickerEvent.EntryLongClicked -> {
                viewModel.toggleSelection(event.entry.path)
            }

            is FilePickerEvent.ToggleSelection -> {
                viewModel.toggleSelection(event.path)
            }

            is FilePickerEvent.NavigateTo -> {
                viewModel.navigateTo(event.path)
            }

            is FilePickerEvent.SortSelected -> {
                viewModel.sortBySelection(event.field, event.ascending)
            }

            is FilePickerEvent.CreateFolder -> {
                viewModel.createFolder(event.name)
            }

            is FilePickerEvent.SwitchStorage -> {
                viewModel.switchStorage(event.path)
            }
        }
    }

    private fun handleEffect(effect: FilePickerViewModel.Effect) {
        when (effect) {
            is FilePickerViewModel.Effect.ReturnDestination -> {
                val result = Intent()
                result.putExtra(FILE_PICKER_RESULT, effect.path)
                setResult(Activity.RESULT_OK, result)
                finish()
            }

            is FilePickerViewModel.Effect.ReturnSelection -> {
                val files = ArrayList<File>()
                for (path in effect.paths) {
                    files.add(File(path))
                }
                val result = Intent()
                result.putExtra(FILE_PICKER_RESULT, files)
                setResult(Activity.RESULT_OK, result)
                finish()
            }

            FilePickerViewModel.Effect.NothingSelected -> {
                Toasty
                    .info(this, getString(R.string.nothing_selected), Toast.LENGTH_SHORT, true)
                    .show()
                finish()
            }

            FilePickerViewModel.Effect.ShowDirectoryError -> {
                Toasty
                    .error(
                        this,
                        getString(R.string.error_getting_dir_content),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
        }
    }

    companion object {
        const val FILE_PICKER_PICK_DESTINATION_TYPE = "ca.pkay.rcexplorer.FILE_PICKER_PICK_DEST_TYPE"
        const val FILE_PICKER_RESULT = "ca.pkay.rcexplorer.FILE_PICKER_RESULT"
        private const val SAVED_PATH = "ca.pkay.rcexplorer.FilePicker.PATH"
        private const val SAVED_DESTINATION_PICKER_TYPE =
            "ca.pkay.rcexplorer.FilePicker.DESTINATION_PICKER_TYPE"
        private const val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FilePicker.SELECTED_ITEMS"
    }
}
