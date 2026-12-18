package ca.pkay.rcloneexplorer

import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import kotlinx.coroutines.isActive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppContainerTest {
    @Test
    fun applicationOwnsSingletonLazyDependencies() {
        val application = ApplicationProvider.getApplicationContext<RoundSyncApplication>()
        val container = application.container
        assertSame(container, application.container)
        assertSame(container.dataRepository, application.appContainer.dataRepository)
        assertSame(container.appStateStore, container.appStateStore)
        assertTrue(container.dataRepository is LocalDataRepository)
        assertSame(container.rclone, container.rclone)
        assertSame(container.remoteRepository, container.remoteRepository)
        assertSame(container.processExecutor, container.processExecutor)
        assertSame(container.rclone, application.appContainer.rclone)
    }

    @Test
    fun applicationTerminationCancelsStartupRecoveryScope() {
        val application = ApplicationProvider.getApplicationContext<RoundSyncApplication>()
        assertTrue(application.recoveryScope.isActive)

        application.onTerminate()

        assertFalse(application.recoveryScope.isActive)
    }
}
