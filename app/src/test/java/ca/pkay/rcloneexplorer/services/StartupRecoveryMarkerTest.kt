package ca.pkay.rcloneexplorer.services

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkRequest
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.Services.TriggerScheduling
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.Services.TriggerWorkKind
import ca.pkay.rcloneexplorer.Services.TriggerWorkQueue
import ca.pkay.rcloneexplorer.launchStartupConfigurationRecovery
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
class StartupRecoveryMarkerTest {
    private class FakeTriggerWorkQueue : TriggerWorkQueue {
        val pending = linkedMapOf<String, WorkRequest>()

        override fun enqueueUniqueWork(
            name: String,
            policy: ExistingWorkPolicy,
            request: OneTimeWorkRequest,
        ) {
            if (name !in pending || policy == ExistingWorkPolicy.REPLACE) {
                pending[name] = request
            }
        }

        override fun enqueueUniquePeriodicWork(
            name: String,
            policy: ExistingPeriodicWorkPolicy,
            request: PeriodicWorkRequest,
        ) {
            pending[name] = request
        }

        override fun cancelUniqueWork(name: String) {
            pending.remove(name)
        }

        override fun cancelAllTriggerWork() {
            pending.clear()
        }

        override suspend fun runningWorkKind(triggerId: Long): TriggerWorkKind? = null
    }

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun resetGeneration() {
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun clearGeneration() {
        ConfigurationGeneration.resetForTest(context)
    }

    @Test
    fun malformedRecoveryMarkerStillRunsPendingReconciliation() =
        runBlocking {
            val task = Task(7L).apply { title = "Malformed marker task" }
            val importedTrigger =
                Trigger(7L).apply {
                    title = "Trigger"
                    isEnabled = true
                    type = Trigger.TRIGGER_TYPE_SCHEDULE
                    triggerTarget = 7L
                    time = 630
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(task),
                    triggers = mutableListOf(importedTrigger),
                )
            val queue = FakeTriggerWorkQueue()
            val service =
                TriggerService(
                    c = context,
                    repository = repository,
                    scheduleTask = {},
                    workQueue = queue,
                    nowMillis = { 1_786_859_700_000L },
                )
            context
                .getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ).edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putBoolean(ConfigurationGeneration.KEY_RECONCILIATION_PENDING, true)
                .commit()
            val malformedMarkerContext =
                object : ContextWrapper(context) {
                    override fun getApplicationContext(): Context = this

                    override fun getSharedPreferences(
                        name: String?,
                        mode: Int,
                    ): SharedPreferences {
                        val delegate = super.getSharedPreferences(name, mode)
                        if (name != ConfigurationGeneration.PREFERENCES_NAME) return delegate
                        return object : SharedPreferences by delegate {
                            override fun getLong(
                                key: String?,
                                defValue: Long,
                            ): Long {
                                if (key == ConfigurationGeneration.KEY_GENERATION) {
                                    throw ClassCastException("corrupt generation marker")
                                }
                                return delegate.getLong(key, defValue)
                            }
                        }
                    }
                }
            val failures = Collections.synchronizedList(mutableListOf<Throwable>())
            val handler = CoroutineExceptionHandler { _, failure -> failures += failure }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)
            try {
                launchStartupConfigurationRecovery(
                    malformedMarkerContext,
                    { service },
                    scope,
                ).join()

                assertTrue(failures.isEmpty())
                assertFalse(ConfigurationGeneration.isReconciliationPending(context))
                assertEquals(
                    setOf(TriggerScheduling.scheduleName(7L)),
                    queue.pending.keys,
                )
            } finally {
                scope.cancel()
            }
        }
}
