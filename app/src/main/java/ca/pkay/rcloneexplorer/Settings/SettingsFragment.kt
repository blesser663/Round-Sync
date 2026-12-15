package ca.pkay.rcloneexplorer.Settings

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.ui.SettingsScreen

class SettingsFragment : Fragment() {
    fun interface OnSettingCategorySelectedListener {
        fun onSettingCategoryClicked(category: Int)
    }

    companion object {
        const val GENERAL_SETTINGS = 1
        const val FILE_ACCESS_SETTINGS = 2
        const val LOOK_AND_FEEL_SETTINGS = 3
        const val LOGGING_SETTINGS = 4
        const val NOTIFICATION_SETTINGS = 5

        @JvmStatic fun newInstance() = SettingsFragment()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().setTitle(R.string.settings)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    SettingsScreen(
                        onCategorySelected = { category ->
                            (requireActivity() as OnSettingCategorySelectedListener)
                                .onSettingCategoryClicked(category)
                        },
                        onBackupAction = { action ->
                            startActivity(
                                Intent(requireContext(), MainActivity::class.java).setAction(action),
                            )
                        },
                    )
                }
            }
        }
    }
}
