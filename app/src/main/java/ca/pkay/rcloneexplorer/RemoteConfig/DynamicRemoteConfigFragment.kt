package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.ui.DynamicRemoteConfigScreen
import ca.pkay.rcloneexplorer.ui.RemoteConfigFormEvent
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class DynamicRemoteConfigFragment(
    private val mProviderTitle: String,
    private val optionMap: HashMap<String, String>?,
) : Fragment() {
    private var rclone: Rclone? = null
    private var provider: Provider? = null
    private val submissionGate = RemoteConfigSubmissionGate()
    private var uiState by mutableStateOf<RemoteConfigFormState?>(null)

    constructor(providerTitle: String) : this(providerTitle, null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
        val currentRclone = requireContext().appContainer.rclone
        rclone = currentRclone
        provider = currentRclone.getProvider(mProviderTitle)
        val loadedProvider = provider
        if (loadedProvider == null) {
            Log.e(this::class.java.simpleName, "Unknown Provider: $mProviderTitle")
            Toast.makeText(requireContext(), R.string.dynamic_config_unknown_error, Toast.LENGTH_LONG).show()
            requireActivity().finish()
            return
        }
        uiState = initialRemoteConfigFormState(loadedProvider.name, loadedProvider.options, optionMap)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    val state = uiState
                    if (state != null) {
                        DynamicRemoteConfigScreen(
                            state = state,
                            onEvent = { event ->
                                when (event) {
                                    is RemoteConfigFormEvent.RemoteNameChanged -> {
                                        uiState = uiState?.updateRemoteName(event.value)
                                    }

                                    is RemoteConfigFormEvent.FieldValueChanged -> {
                                        uiState = uiState?.updateFieldValue(event.name, event.value)
                                    }

                                    is RemoteConfigFormEvent.SizeSuffixNumberChanged -> {
                                        uiState = uiState?.updateSizeSuffixNumber(event.name, event.value)
                                    }

                                    is RemoteConfigFormEvent.SizeSuffixSuffixChanged -> {
                                        uiState = uiState?.updateSizeSuffixSuffix(event.name, event.value)
                                    }

                                    RemoteConfigFormEvent.Next -> {
                                        submitForm()
                                    }

                                    RemoteConfigFormEvent.CancelAuth -> {
                                        cancelCurrentSubmission()
                                        requireActivity().finish()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_config_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_toggle_advanced -> {
                uiState = uiState?.toggleAdvancedOptions()
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }

    override fun onDestroyView() {
        cancelCurrentSubmission()
        super.onDestroyView()
    }

    fun isEditConfig(): Boolean = optionMap != null

    fun cancelCurrentStep() {
        if (isEditConfig()) {
            activity?.finish()
        } else {
            activity?.onBackPressedDispatcher?.onBackPressed()
        }
    }

    fun setSearchterm(term: String) {
        uiState = uiState?.updateQuery(term)
    }

    private fun cancelCurrentSubmission() {
        submissionGate.cancel()
        resetSubmissionState()
    }

    private fun resetSubmissionState() {
        uiState = uiState?.copy(authInProgress = false, isSubmitting = false)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun submitForm() {
        if (submissionGate.isSubmitting()) return
        val state = uiState
        val currentRclone = rclone
        if (state == null || state.isSubmitting || currentRclone == null) return
        val command = buildConfigCommand(state)
        val useOauth = state.useOauth
        val appContext = requireContext().applicationContext
        val viewScope = viewLifecycleOwner.lifecycleScope
        val started =
            submissionGate.submit(
                scope = viewScope,
                onStart = {
                    uiState = state.copy(isSubmitting = true, authInProgress = useOauth)
                },
            ) {
                try {
                    val success =
                        if (useOauth) {
                            OauthHelper.createOptionsWithOauth(
                                command.operation,
                                command.options,
                                currentRclone,
                                appContext,
                            )
                        } else {
                            executeConfigCommand(command.operation, command.options, currentRclone)
                        }
                    if (!isAdded || view == null) return@submit
                    if (success) {
                        reportSuccess(appContext)
                        if (useOauth) {
                            val intent = Intent(appContext, MainActivity::class.java)
                            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            appContext.startActivity(intent)
                        } else {
                            requireActivity().finish()
                        }
                    } else {
                        resetSubmissionState()
                        reportError(appContext)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Remote configuration failed", e)
                    if (isAdded) {
                        resetSubmissionState()
                        reportError(appContext)
                    }
                }
            }
        if (!started) {
            Log.d(TAG, "Ignoring duplicate remote configuration submit")
        }
    }

    private fun reportSuccess(context: Context) {
        Toasty
            .success(
                context,
                context.getString(R.string.remote_creation_success),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    private fun reportError(context: Context) {
        Toasty
            .error(
                context,
                context.getString(R.string.error_creating_remote),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    private companion object {
        const val TAG = "DynamicRemoteConfig"
    }
}
