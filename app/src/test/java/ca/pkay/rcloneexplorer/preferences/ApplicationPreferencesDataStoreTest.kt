package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ApplicationPreferencesDataStoreTest {
    @Test
    fun replacementApplicationCleanlyOwnsSamePreferencesFile() =
        runBlocking {
            val base = ApplicationProvider.getApplicationContext<Context>()
            val storeDirectory =
                File(base.cacheDir, "preferences-datastore-${System.nanoTime()}").apply { mkdirs() }

            fun isolatedContext() =
                object : ContextWrapper(base) {
                    override fun getApplicationContext(): Context = this

                    override fun getFilesDir(): File = storeDirectory
                }

            val key = stringPreferencesKey("probe")
            try {
                val first = applicationPreferencesDataStore(isolatedContext(), "settings-test") { emptyList() }
                first.edit { it[key] = "one" }
                assertEquals("one", first.data.first()[key])

                val second = applicationPreferencesDataStore(isolatedContext(), "settings-test") { emptyList() }
                assertEquals("one", second.data.first()[key])
                second.edit { it[key] = "two" }
                assertEquals("two", second.data.first()[key])
            } finally {
                resetApplicationPreferencesDataStoresForApplicationStart()
                storeDirectory.deleteRecursively()
            }
        }

    @Test
    fun applicationStartResetDoesNotBlockAndReplacementWaitsForCancelledScope() =
        runBlocking {
            val base = ApplicationProvider.getApplicationContext<Context>()
            val storeDirectory =
                File(base.cacheDir, "preferences-datastore-reset-${System.nanoTime()}").apply { mkdirs() }

            fun isolatedContext() = IsolatedStoreContext(base, storeDirectory)

            val migrationEntered = CompletableDeferred<Unit>()
            val releaseMigration = CompletableDeferred<Unit>()
            val blockingMigration = blockingMigration(migrationEntered, releaseMigration)
            val key = stringPreferencesKey("probe")
            try {
                val first =
                    applicationPreferencesDataStore(
                        isolatedContext(),
                        "settings-reset-test",
                    ) { listOf(blockingMigration) }
                val firstRead = launch(Dispatchers.IO) { runCatching { first.data.first() } }
                withTimeout(5_000) { migrationEntered.await() }

                // A blocking close would wait for the non-cancellable migration and time out here.
                withTimeout(1_000) {
                    withContext(Dispatchers.Default) {
                        resetApplicationPreferencesDataStoresForApplicationStart()
                    }
                }

                val second =
                    applicationPreferencesDataStore(
                        isolatedContext(),
                        "settings-reset-test",
                    ) { emptyList() }
                val secondWrite =
                    launch(Dispatchers.IO) {
                        second.edit { it[key] = "two" }
                    }
                assertNull(withTimeoutOrNull(200) { secondWrite.join() })

                releaseMigration.complete(Unit)
                withTimeout(5_000) { firstRead.join() }
                withTimeout(5_000) { secondWrite.join() }
                assertEquals("two", second.data.first()[key])
            } finally {
                releaseMigration.complete(Unit)
                resetApplicationPreferencesDataStoresForApplicationStart()
                storeDirectory.deleteRecursively()
            }
        }

    private class IsolatedStoreContext(
        base: Context,
        private val storeDirectory: File,
    ) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this

        override fun getFilesDir(): File = storeDirectory
    }

    private fun blockingMigration(
        entered: CompletableDeferred<Unit>,
        release: CompletableDeferred<Unit>,
    ): DataMigration<Preferences> =
        object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences): Boolean = true

            override suspend fun migrate(currentData: Preferences): Preferences {
                if (!entered.isCompleted) entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
                return currentData
            }

            override suspend fun cleanUp() = Unit
        }
}
