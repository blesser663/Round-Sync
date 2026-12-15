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
import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.ui.DynamicRemoteConfigScreen
import ca.pkay.rcloneexplorer.ui.RemoteConfigFormEvent
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class DynamicRemoteConfigFragment() : Fragment() {
    private var rclone: Rclone? = null
    private var inMemoryOptionMap: HashMap<String, String>? = null
    private val submissionGate = RemoteConfigSubmissionGate()
    private var uiState by mutableStateOf<RemoteConfigFormState?>(null)

    constructor(providerTitle: String) : this() {
        arguments =
            Bundle().apply {
                putString(ARG_PROVIDER_TITLE, providerTitle)
            }
    }

    constructor(
        providerTitle: String,
        optionMap: HashMap<String, String>?,
    ) : this() {
        // Credentials must not be placed in Fragment arguments: Android persists arguments
        // in saved instance state. Keep the initial edit map only in memory and persist
        // just enough non-sensitive metadata to reload the current config on demand.
        inMemoryOptionMap = optionMap?.let { HashMap(it) }
        arguments =
            Bundle().apply {
                putString(ARG_PROVIDER_TITLE, providerTitle)
                if (optionMap != null) {
                    putBoolean(ARG_EDIT_MODE, true)
                    optionMap[RCLONE_CONFIG_NAME_KEY]
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { putString(ARG_EDIT_REMOTE_NAME, it) }
                }
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
        val currentRclone = requireContext().appContainer.rclone
        rclone = currentRclone
        val providerTitle = arguments?.getString(ARG_PROVIDER_TITLE).orEmpty()
        val provider: Provider? = currentRclone.getProvider(providerTitle)
        if (provider == null) {
            Log.e(this::class.java.simpleName, "Unknown Provider: $providerTitle")
            Toast.makeText(requireContext(), R.string.dynamic_config_unknown_error, Toast.LENGTH_LONG).show()
            requireActivity().finish()
            return
        }
        val initial =
            initialRemoteConfigFormState(
                providerTitle = provider.name,
                options = provider.options,
                optionMap = resolveOptionMap(currentRclone),
            )
        val savedDraft = savedInstanceState?.readRemoteConfigDraft()
        uiState = if (savedDraft != null) initial.restoreDraft(savedDraft) else initial
    }

    private fun resolveOptionMap(currentRclone: Rclone): HashMap<String, String>? =
        inMemoryOptionMap?.let { HashMap(it) } ?: when {
            !isEditConfig() -> {
                null
            }

            else -> {
                val editRemoteName = arguments?.getString(ARG_EDIT_REMOTE_NAME)
                if (editRemoteName == null) {
                    HashMap()
                } else {
                    currentRclone.getConfig(editRemoteName)
                        ?: hashMapOf(RCLONE_CONFIG_NAME_KEY to editRemoteName)
                }
            }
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val draft = uiState?.toDraft() ?: return
        draft.writeToBundle(outState)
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

    fun isEditConfig(): Boolean = arguments?.getBoolean(ARG_EDIT_MODE) == true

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
        val hadActiveSubmission = submissionGate.isSubmitting() || uiState?.isSubmitting == true
        submissionGate.cancel()
        uiState = uiState?.cancellingSubmission(hadActiveSubmission)
    }

    private fun resetSubmissionState() {
        uiState = uiState?.finishingSubmission()
    }

    private fun prepareValidSubmission(): Pair<RemoteConfigFormState, RemoteConfigCommand>? {
        val state = uiState
        val preparation = state?.takeUnless { it.isSubmitting }?.prepareSubmission()
        val command = preparation?.command
        return when {
            state == null || preparation == null -> {
                null
            }

            command != null -> {
                state to command
            }

            else -> {
                uiState = state.withValidationErrors(preparation.missingRequiredFields)
                null
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun submitForm() {
        val currentRclone = rclone
        if (submissionGate.isSubmitting() || currentRclone == null) return
        val (state, command) = prepareValidSubmission() ?: return
        val useOauth = state.useOauth
        val appContext = requireContext().applicationContext
        val viewScope = viewLifecycleOwner.lifecycleScope
        val started =
            submissionGate.submit(
                scope = viewScope,
                onStart = {
                    uiState = state.startingSubmission(useOauth)
                },
            ) {
                try {
                    val success =
                        executeRemoteConfigSubmission(
                            command,
                            useOauth,
                            currentRclone,
                            appContext,
                        )
                    if (!isAdded || view == null) {
                        resetSubmissionState()
                        return@submit
                    }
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
                    resetSubmissionState()
                    if (isAdded) {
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
        const val ARG_PROVIDER_TITLE = "provider_title"
        const val ARG_EDIT_MODE = "edit_mode"
        const val ARG_EDIT_REMOTE_NAME = "edit_remote_name"
    }
}
