package ca.pkay.rcloneexplorer.util

import android.content.Context
import ca.pkay.rcloneexplorer.appContainer

class SharedPreferencesUtil(context: Context) {
    private val store = context.appContainer.appStateStore

    suspend fun setLastOpenFragment(lastFragmentId: Int) {
        store.setLastOpenFragment(lastFragmentId)
    }

    suspend fun getLastOpenFragment(defaultSelection: Int): Int {
        return store.getLastOpenFragment(defaultSelection)
    }
}
