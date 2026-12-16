package ca.pkay.rcloneexplorer.shell

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExplorerPreferenceObserverTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val preferences by lazy {
        context.getSharedPreferences("explorer-preference-observer-test", Context.MODE_PRIVATE)
    }

    @Test
    fun unregisterStopsCallbacksAndCanBeRegisteredAgain() {
        preferences.edit().clear().commit()
        val values = mutableListOf<Boolean>()
        val observer =
            ExplorerPreferenceObserver(preferences, "wrap_filenames") { value ->
                values += value
            }

        observer.register()
        preferences
            .edit()
            .putBoolean("wrap_filenames", false)
            .putBoolean("other", true)
            .commit()
        assertEquals(listOf(false), values)

        observer.unregister()
        observer.unregister()
        preferences.edit().putBoolean("wrap_filenames", true).commit()
        assertEquals(listOf(false), values)

        observer.register()
        preferences.edit().putBoolean("wrap_filenames", false).commit()
        assertEquals(listOf(false, false), values)
        observer.unregister()
    }
}
