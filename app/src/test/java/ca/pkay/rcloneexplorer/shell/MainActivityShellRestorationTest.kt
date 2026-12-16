package ca.pkay.rcloneexplorer.shell

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.AppContainer
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Fragments.LogFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RoundSyncApplication
import com.google.android.material.navigation.NavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MainActivityShellRestorationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        preferences
            .edit()
            .clear()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", true)
            .putBoolean(context.getString(R.string.pref_key_refresh_local_aliases), false)
            .putBoolean(context.getString(R.string.pref_key_app_updates), false)
            .putInt(context.getString(R.string.pref_key_version_code), BuildConfig.VERSION_CODE / 10)
            .putString(context.getString(R.string.pref_key_version_name), BuildConfig.VERSION_NAME)
            .commit()
        val application = context as Application
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        injectRemoteRepository(emptyList())
    }

    private fun injectRemoteRepository(remotes: List<RemoteItem>) {
        val application = ApplicationProvider.getApplicationContext<RoundSyncApplication>()
        val container = application.container
        val field = AppContainer::class.java.getDeclaredField("remoteRepository\$delegate")
        field.isAccessible = true
        field.set(container, lazyOf(RemoteRepository { remotes }))
    }

    private fun launch(
        savedState: Bundle? = null,
    ): ActivityController<MainActivity> {
        val intent = Intent(context, MainActivity::class.java)
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        return if (savedState == null) controller.setup() else controller.setup(savedState)
    }

    private fun waitFor(
        description: String,
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(description, condition())
    }

    private fun selectedDrawerText(activity: MainActivity): String? {
        val drawer = activity.findViewById<ComposeView>(R.id.shell_drawer)
        return drawer
            .semanticsNodes(merged = true)
            .firstOrNull {
                it.config.contains(SemanticsProperties.Selected) &&
                    it.config[SemanticsProperties.Selected] &&
                    it.textValues().isNotEmpty()
            }?.textValues()?.firstOrNull()
    }

    private fun RemoteItem.pinned(): RemoteItem = apply { setDrawerPinned(true) }

    @Test
    fun topLevelDestinationSelectionSurvivesProcessRecreation() {
        val firstController = launch()
        val firstActivity = firstController.get()
        waitFor("startup content did not settle") {
            firstActivity.findViewById<NavigationView>(R.id.nav_view).menu.findItem(R.id.nav_remotes) != null &&
                selectedDrawerText(firstActivity) == firstActivity.getString(R.string.remotes)
        }

        val navigationView = firstActivity.findViewById<NavigationView>(R.id.nav_view)
        firstActivity.onNavigationItemSelected(navigationView.menu.findItem(R.id.nav_logs))
        waitFor("log destination did not appear") {
            firstActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is LogFragment &&
                firstActivity.getString(R.string.logFragment) == selectedDrawerText(firstActivity)
        }
        assertEquals(R.id.nav_logs, navigationView.checkedItem?.itemId)
        assertEquals(
            firstActivity.getString(R.string.logFragment),
            selectedDrawerText(firstActivity),
        )

        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        firstController.pause().stop().destroy()
        assertEquals("LOGS", savedState.getString("shell_destination"))
        assertEquals(R.id.nav_logs, savedState.getInt("shell_drawer_selection", -1))

        val restoredController = launch(savedState)
        val restoredActivity = restoredController.get()
        waitFor("restored log destination did not settle") {
            restoredActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is LogFragment &&
                restoredActivity.findViewById<NavigationView>(R.id.nav_view).checkedItem?.itemId == R.id.nav_logs
        }
        assertEquals(
            R.id.nav_logs,
            restoredActivity.findViewById<NavigationView>(R.id.nav_view).checkedItem?.itemId,
        )
        waitFor("Compose drawer did not show restored log selection") {
            selectedDrawerText(restoredActivity) == restoredActivity.getString(R.string.logFragment)
        }
        restoredController.pause().stop().destroy()
    }

    @Test
    fun pinnedRemoteSelectionRestoresByIdentityWhenMenuIdsAreReassigned() {
        injectRemoteRepository(listOf(RemoteItem("beta", "drive").pinned()))
        val firstController = launch()
        val firstActivity = firstController.get()
        waitFor("first pinned remote did not render") {
            val navigationView = firstActivity.findViewById<NavigationView>(R.id.nav_view)
            navigationView.menu.findItem(2)?.title == "beta"
        }
        val firstNavigation = firstActivity.findViewById<NavigationView>(R.id.nav_view)
        firstActivity.onNavigationItemSelected(firstNavigation.menu.findItem(2))
        waitFor("pinned remote did not become selected") {
            firstNavigation.checkedItem?.itemId == 2 &&
                selectedDrawerText(firstActivity) == "beta"
        }

        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        firstController.pause().stop().destroy()
        assertEquals("EXPLORER", savedState.getString("shell_destination"))
        assertEquals(2, savedState.getInt("shell_drawer_selection", -1))
        assertEquals("beta", savedState.getString("shell_drawer_selection_remote"))

        injectRemoteRepository(
            listOf(
                RemoteItem("alpha", "drive").pinned(),
                RemoteItem("beta", "drive").pinned(),
            ),
        )
        val restoredController = launch(savedState)
        val restoredActivity = restoredController.get()
        waitFor("reassigned pinned remote selection did not settle") {
            val navigationView = restoredActivity.findViewById<NavigationView>(R.id.nav_view)
            navigationView.menu.findItem(3)?.title == "beta" &&
                navigationView.checkedItem?.itemId == 3 &&
                selectedDrawerText(restoredActivity) == "beta"
        }
        val restoredNavigation = restoredActivity.findViewById<NavigationView>(R.id.nav_view)
        assertEquals(3, restoredNavigation.checkedItem?.itemId)
        assertEquals("beta", restoredNavigation.checkedItem?.title)
        assertEquals("beta", selectedDrawerText(restoredActivity))
        assertFalse(
            "alpha must not be marked selected",
            restoredActivity
                .findViewById<ComposeView>(R.id.shell_drawer)
                .semanticsNodes(merged = true)
                .any {
                    it.hasText("alpha") &&
                        it.config.contains(SemanticsProperties.Selected) &&
                        it.config[SemanticsProperties.Selected]
                },
        )
        assertNotNull(restoredActivity.supportFragmentManager.findFragmentById(R.id.flFragment))
        restoredController.pause().stop().destroy()
    }
}
