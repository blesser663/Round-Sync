package ca.pkay.rcloneexplorer.RemoteConfig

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
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class DynamicRemoteConfigFragment(
    private val mProviderTitle: String,
    private val optionMap: HashMap<String, String>?,
) : Fragment() {
    private var rclone: Rclone? = null
    private var provider: Provider? = null
    private var authJob: Job? = null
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
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    val state = uiState
                    if (state != null) {
                        DynamicRemoteConfigScreen(
                            state = state,
                            onRemoteNameChange = { name -> uiState = uiState?.updateRemoteName(name) },
                            onFieldValueChange = { name, value ->
                                uiState = uiState?.updateFieldValue(name, value)
                            },
                            onSizeSuffixNumberChange = { name, value ->
                                uiState = uiState?.updateSizeSuffixNumber(name, value)
                            },
                            onSizeSuffixSuffixChange = { name, value ->
                                uiState = uiState?.updateSizeSuffixSuffix(name, value)
                            },
                            onNext = { submitForm() },
                            onCancelAuth = {
                                authJob?.cancel()
                                requireActivity().finish()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_config_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_toggle_advanced -> {
                uiState = uiState?.toggleAdvancedOptions()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onDestroyView() {
        authJob?.cancel()
        authJob = null
        uiState = uiState?.copy(authInProgress = false)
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

    private fun submitForm() {
        val state = uiState ?: return
        val options = buildConfigOptions(state)
        val context = requireContext()

        if (state.isEdit) {
            RemoteConfigHelper.updateAndWait(context, options)
            requireActivity().finish()
        }

        if (state.useOauth) {
            uiState = uiState?.copy(authInProgress = true)
            val viewScope = viewLifecycleOwner.lifecycleScope
            val currentRclone = rclone ?: return
            val appContext = context.applicationContext
            authJob = viewScope.launch {
                val success = OauthHelper.createOptionsWithOauth(options, currentRclone, appContext)
                if (!isAdded) return@launch
                val message =
                    if (success) {
                        R.string.remote_creation_success
                    } else {
                        R.string.error_creating_remote
                    }
                if (success) {
                    Toasty.success(appContext, appContext.getString(message), Toast.LENGTH_SHORT, true).show()
                } else {
                    Toasty.error(appContext, appContext.getString(message), Toast.LENGTH_SHORT, true).show()
                }
                val intent = Intent(appContext, MainActivity::class.java)
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
            }
        } else {
            RemoteConfigHelper.setupAndWait(context, options)
            requireActivity().finish()
        }
    }
}
