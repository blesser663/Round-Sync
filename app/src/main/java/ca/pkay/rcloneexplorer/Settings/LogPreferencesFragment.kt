package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import android.os.Bundle
import android.os.Process
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setLogs
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.ui.LoggingSettingsScreen
import ca.pkay.rcloneexplorer.util.FLog
import de.felixnuesse.extract.extensions.tag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.regex.Pattern

class LogPreferencesFragment : Fragment() {
    private lateinit var settingsStore: SettingsStore
    private var snapshot by mutableStateOf<SettingsSnapshot?>(null)

    override fun onAttach(context: Context) {
        super.onAttach(context)
        settingsStore = context.appContainer.settingsStore
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().title = getString(R.string.logging_settings_header)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    val current = snapshot
                    if (current != null) {
                        LoggingSettingsScreen(
                            snapshot = current,
                            onLogsChange = { value ->
                                lifecycleScope.launch { settingsStore.setLogs(value) }
                            },
                            onSigquit = { sigquitAll() },
                        )
                    }
                }
            }
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                settingsStore.settings.collect { snapshot = it }
            }
        }
    }

    private fun sigquitAll() {
        Toast.makeText(context, "Round Sync: Stopping everything", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val output =
                withContext(Dispatchers.IO) {
                    try {
                        val path = System.getenv("PATH") ?: "/system/bin:/system/xbin:/vendor/bin"
                        ProcessExecutor()
                            .capture(
                                arrayOf("ps"),
                                arrayOf("PATH=$path"),
                                timeoutMillis = 10_000,
                            ).text
                    } catch (e: IOException) {
                        FLog.e(tag(), "Error executing shell commands", e)
                        null
                    } catch (e: InterruptedException) {
                        FLog.e(tag(), "Error executing shell commands", e)
                        null
                    }
                } ?: return@launch

            val regex = "\\s+(\\d+)\\s+\\d+\\s+\\d+\\s+.+librclone.+$"
            val pattern = Pattern.compile(regex, Pattern.MULTILINE)
            val matcher = pattern.matcher(output)

            while (matcher.find()) {
                for (i in 1..matcher.groupCount()) {
                    val pidMatch = matcher.group(i) ?: continue
                    val pid = pidMatch.toInt()
                    FLog.i(tag(), "SIGQUIT to process pid=%s", pid)
                    Process.sendSignal(pid, Process.SIGNAL_QUIT)
                }
            }
            Process.killProcess(Process.myPid())
        }
    }
}
