package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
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
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.ui.ProviderListScreen
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONException

class ProviderListFragment() : Fragment() {
    interface ProviderSelectedListener {
        fun onProviderSelected(provider: Provider)
    }

    fun interface SelectionChangedListener {
        fun onProviderChanged(provider: Provider)
    }

    private val mPreselection: String?
        get() = arguments?.getString(ARG_PRESELECTION)

    private var uiState by mutableStateOf(ProviderListUiState(isLoading = true))
    private var providerSelectedListener: ProviderSelectedListener? = null

    constructor(preselection: String?) : this() {
        arguments =
            Bundle().apply {
                if (preselection != null) {
                    putString(ARG_PRESELECTION, preselection)
                }
            }
    }

    companion object {
        private const val ARG_PRESELECTION = "preselection"
        private const val TAG = "ProviderListFragment"

        @JvmStatic
        fun newProviderListConfig(): ProviderListFragment = ProviderListFragment(null)

        @JvmStatic
        fun newProviderListConfig(preselection: String?): ProviderListFragment = ProviderListFragment(preselection)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val context = requireContext()
        val appContext = context.applicationContext
        val rclone = context.appContainer.rclone
        lifecycleScope.launch {
            try {
                val result = rclone.loadProviders()
                if (result.notifyUser) {
                    showProviderLoadError(appContext)
                }
                applyLoadedState(initialProviderListState(result.providers, mPreselection))
            } catch (e: CancellationException) {
                throw e
            } catch (e: JSONException) {
                Log.e(TAG, "Unable to parse cached providers", e)
                showProviderLoadError(appContext)
                uiState = uiState.copy(isLoading = false)
            }
        }
    }

    private fun applyLoadedState(loadedState: ProviderListUiState) {
        uiState =
            loadedState.copy(
                query = uiState.query,
                selectedProvider = uiState.selectedProvider ?: loadedState.selectedProvider,
            )
    }

    private fun showProviderLoadError(context: Context) {
        Toasty
            .error(
                context,
                context.getString(R.string.error_getting_remotes),
                Toast.LENGTH_SHORT,
                true,
            ).show()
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
                    ProviderListScreen(
                        state = uiState,
                        onProviderSelected = { provider ->
                            uiState = uiState.copy(selectedProvider = provider)
                        },
                        onNext = {
                            uiState.selectedProvider?.let { provider ->
                                providerSelectedListener?.onProviderSelected(provider)
                            }
                        },
                    )
                }
            }
        }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        providerSelectedListener =
            if (context is ProviderSelectedListener) {
                context
            } else {
                throw RuntimeException("$context must implement ProviderSelectedListener")
            }
    }

    override fun onDetach() {
        super.onDetach()
        providerSelectedListener = null
    }

    fun setSearchterm(term: String) {
        uiState = uiState.copy(query = term)
    }

    internal fun currentUiState(): ProviderListUiState = uiState
}
