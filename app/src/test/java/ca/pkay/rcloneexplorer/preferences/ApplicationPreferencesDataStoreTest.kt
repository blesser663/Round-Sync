package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
}
