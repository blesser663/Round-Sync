package ca.pkay.rcloneexplorer.Settings

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R

class SettingsFragment : Fragment(R.layout.settings_fragment) {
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

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        requireActivity().setTitle(R.string.settings)
        val listener = requireActivity() as OnSettingCategorySelectedListener
        fun category(id: Int, destination: Int) {
            view.findViewById<View>(id).setOnClickListener {
                listener.onSettingCategoryClicked(destination)
            }
        }
        category(R.id.general_settings, GENERAL_SETTINGS)
        category(R.id.file_access_settings, FILE_ACCESS_SETTINGS)
        category(R.id.look_and_feel_settings, LOOK_AND_FEEL_SETTINGS)
        category(R.id.logging_settings, LOGGING_SETTINGS)
        category(R.id.notification_settings, NOTIFICATION_SETTINGS)

        fun backupAction(id: Int, action: String) {
            view.findViewById<View>(id).setOnClickListener {
                startActivity(Intent(requireContext(), MainActivity::class.java).setAction(action))
            }
        }
        backupAction(R.id.importSettings, MainActivity.MAIN_ACTIVITY_START_IMPORT)
        backupAction(R.id.exportSettings, MainActivity.MAIN_ACTIVITY_START_EXPORT)
    }
}
