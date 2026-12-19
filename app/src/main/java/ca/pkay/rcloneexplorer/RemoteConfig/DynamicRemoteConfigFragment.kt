package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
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
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import ca.pkay.rcloneexplorer.ui.DynamicRemoteConfigLoadErrorScreen
import ca.pkay.rcloneexplorer.ui.DynamicRemoteConfigLoadingScreen
import ca.pkay.rcloneexplorer.ui.DynamicRemoteConfigScreen
import ca.pkay.rcloneexplorer.ui.RemoteConfigFormEvent
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed interface RemoteConfigLoadPlan {
    data class Ready(
        val state: RemoteConfigFormState,
    ) : RemoteConfigLoadPlan

    data class LoadEditConfig(
        val providerTitle: String,
        val options: List<ProviderOption>,
        val remoteName: String?,
    ) : RemoteConfigLoadPlan
}

internal data class RemoteConfigLoadContext(
    val isEdit: Boolean,
    val editRemoteName: String?,
    val inMemoryOptionMap: HashMap<String, String>?,
    val savedDraft: RemoteConfigFormDraft?,
)

internal fun planRemoteConfigLoad(
    providerTitle: String,
    options: List<ProviderOption>,
    context: RemoteConfigLoadContext,
): RemoteConfigLoadPlan {
    val savedDraft = context.savedDraft
    if (savedDraft != null) {
        return RemoteConfigLoadPlan.Ready(
            initialRemoteConfigFormState(
                providerTitle,
                options,
                baseOptionMapForSavedDraft(context, savedDraft),
            ).restoreDraft(savedDraft),
        )
    }
    val inMemoryOptionMap = context.inMemoryOptionMap
    return when {
        inMemoryOptionMap != null -> {
            RemoteConfigLoadPlan.Ready(
                initialRemoteConfigFormState(providerTitle, options, HashMap(inMemoryOptionMap)),
            )
        }

        !context.isEdit -> {
            RemoteConfigLoadPlan.Ready(initialRemoteConfigFormState(providerTitle, options, null))
        }

        else -> {
            RemoteConfigLoadPlan.LoadEditConfig(providerTitle, options, context.editRemoteName)
        }
    }
}

private fun baseOptionMapForSavedDraft(
    context: RemoteConfigLoadContext,
    savedDraft: RemoteConfigFormDraft,
): HashMap<String, String>? {
    val inMemoryOptionMap = context.inMemoryOptionMap
    if (inMemoryOptionMap != null) {
        return HashMap(inMemoryOptionMap)
    }
    return if (!context.isEdit) {
        null
    } else {
        val remoteName =
            context.editRemoteName?.takeIf { it.isNotBlank() }
                ?: savedDraft.remoteName.takeIf { it.isNotBlank() }
        HashMap<String, String>().apply {
            if (remoteName != null) {
                put(RCLONE_CONFIG_NAME_KEY, remoteName)
            }
        }
    }
}

internal suspend fun resolveRemoteConfigLoadPlan(
    plan: RemoteConfigLoadPlan,
    loadEditConfig: suspend (String?) -> HashMap<String, String>,
): RemoteConfigFormState =
    when (plan) {
        is RemoteConfigLoadPlan.Ready -> {
            plan.state
        }

        is RemoteConfigLoadPlan.LoadEditConfig -> {
            initialRemoteConfigFormState(
                providerTitle = plan.providerTitle,
                options = plan.options,
                optionMap = loadEditConfig(plan.remoteName),
            )
        }
    }

class DynamicRemoteConfigFragment() : Fragment() {
    private var rclone: Rclone? = null
    private var inMemoryOptionMap: HashMap<String, String>? = null
    private var pendingProviderTitle: String = ""
    private var pendingSavedDraft: RemoteConfigFormDraft? = null
    private var loadedProvider: Provider? = null
    private var pendingQuery: String? = null
    private var configLoadJob: Job? = null
    private var isLoadingConfig by mutableStateOf(false)
    private var configLoadFailed by mutableStateOf(false)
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
        val currentRclone = requireContext().appContainer.rclone
        rclone = currentRclone
        pendingProviderTitle = arguments?.getString(ARG_PROVIDER_TITLE).orEmpty()
        pendingSavedDraft = savedInstanceState?.readRemoteConfigDraft()
        isLoadingConfig = true
        configLoadFailed = false
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        if (uiState == null) {
            startConfigLoad()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun loadRequestedProvider(
        currentRclone: Rclone,
        appContext: Context,
    ): Provider? {
        val result = currentRclone.loadProviders()
        if (result.notifyUser) {
            Toasty
                .error(
                    appContext,
                    appContext.getString(R.string.error_getting_remotes),
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
        }
        val provider = result.providers.firstOrNull { it.name == pendingProviderTitle }
        if (provider == null) {
            Log.e(this::class.java.simpleName, "Unknown Provider: $pendingProviderTitle")
            if (isAdded) {
                Toast.makeText(requireContext(), R.string.dynamic_config_unknown_error, Toast.LENGTH_LONG).show()
                requireActivity().finish()
            }
        }
        return provider
    }

    @Suppress("TooGenericExceptionCaught")
    private fun startConfigLoad() {
        val currentRclone = rclone ?: return
        configLoadJob?.cancel()
        isLoadingConfig = true
        configLoadFailed = false
        val appContext = requireContext().applicationContext
        configLoadJob =
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val provider = loadedProvider ?: loadRequestedProvider(currentRclone, appContext)
                    if (provider == null) {
                        isLoadingConfig = false
                        return@launch
                    }
                    loadedProvider = provider
                    val plan =
                        planRemoteConfigLoad(
                            providerTitle = provider.name,
                            options = provider.options,
                            context =
                                RemoteConfigLoadContext(
                                    isEdit = isEditConfig(),
                                    editRemoteName = arguments?.getString(ARG_EDIT_REMOTE_NAME),
                                    inMemoryOptionMap = inMemoryOptionMap,
                                    savedDraft = pendingSavedDraft,
                                ),
                        )
                    val loadedState =
                        resolveRemoteConfigLoadPlan(plan) { remoteName ->
                            loadRemoteConfigForEdit(currentRclone, remoteName)
                        }
                    if (!isAdded || view == null) return@launch
                    pendingSavedDraft = null
                    val state = pendingQuery?.let { query -> loadedState.updateQuery(query) } ?: loadedState
                    pendingQuery = null
                    uiState = state
                    isLoadingConfig = false
                    configLoadFailed = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load remote config", e)
                    if (isAdded && view != null) {
                        isLoadingConfig = false
                        configLoadFailed = true
                    }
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
                RoundSyncHostTheme {
                    val state = uiState
                    when {
                        state != null -> {
                            DynamicRemoteConfigScreen(
                                state = state,
                                onEvent = ::onFormEvent,
                            )
                        }

                        isLoadingConfig -> {
                            DynamicRemoteConfigLoadingScreen()
                        }

                        configLoadFailed -> {
                            DynamicRemoteConfigLoadErrorScreen(
                                onRetry = ::onRetryLoad,
                            )
                        }
                    }
                }
            }
        }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val draft = uiState?.toDraft() ?: return
        draft.writeToBundle(outState)
    }

    override fun onDestroyView() {
        configLoadJob?.cancel()
        configLoadJob = null
        cancelCurrentSubmission()
        super.onDestroyView()
    }

    fun isEditConfig(): Boolean = arguments?.getBoolean(ARG_EDIT_MODE) == true

    internal fun onFormEvent(event: RemoteConfigFormEvent) {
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

            RemoteConfigFormEvent.ToggleAdvancedOptions -> {
                uiState = uiState?.toggleAdvancedOptions()
            }

            RemoteConfigFormEvent.Next -> {
                submitForm()
            }

            RemoteConfigFormEvent.CancelAuth -> {
                cancelCurrentSubmission()
                requireActivity().finish()
            }
        }
    }

    fun onRetryLoad() {
        startConfigLoad()
    }

    internal fun currentFormState(): RemoteConfigFormState? = uiState

    internal fun isLoadingConfigState(): Boolean = isLoadingConfig

    internal fun hasConfigLoadFailed(): Boolean = configLoadFailed

    fun cancelCurrentStep() {
        if (isEditConfig()) {
            activity?.finish()
        } else {
            activity?.onBackPressedDispatcher?.onBackPressed()
        }
    }

    fun setSearchterm(term: String) {
        val state = uiState
        if (state == null) {
            pendingQuery = term
        } else {
            uiState = state.updateQuery(term)
        }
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
