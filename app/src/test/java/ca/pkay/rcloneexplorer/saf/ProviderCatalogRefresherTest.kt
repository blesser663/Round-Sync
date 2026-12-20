package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.Items.RemoteItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderCatalogRefresherTest {
    private val tempFiles = ArrayList<File>()

    @After
    fun tearDown() {
        for (file in tempFiles) {
            runCatching { file.delete() }
        }
    }

    private fun configFile(lastModified: Long = 1_000_000L): File =
        File.createTempFile("vcp-refresher-test", ".conf").also {
            tempFiles.add(it)
            assertTrue(it.setLastModified(lastModified))
        }

    private fun remote(name: String = "remote"): RemoteItem = RemoteItem(name, "drive")

    private class Recorder {
        val cleared = AtomicInteger()
        val notified = ArrayList<Uri>()
        val errors = ArrayList<Throwable>()
    }

    private fun refresher(
        catalog: ProviderRemoteCatalog,
        scope: CoroutineScope,
        recorder: Recorder,
    ): ProviderCatalogRefresher =
        ProviderCatalogRefresher(
            remoteCatalog = catalog,
            scope = scope,
            clearDirectoryCache = { recorder.cleared.incrementAndGet() },
            notifyUri = { uri -> recorder.notified.add(uri) },
            onError = { error -> recorder.errors.add(error) },
        )

    @Test
    fun reloadClearsDirectoryCacheOnGenerationChangeEvenWhenKeysUnchanged() =
        runTest {
            val file = configFile()
            val catalog = ProviderRemoteCatalog(file) { listOf(remote("drive")) }
            val recorder = Recorder()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val refresher = refresher(catalog, scope, recorder)

                assertFalse(catalog.isInitialized)
                assertTrue(refresher.reload())
                assertTrue(catalog.isInitialized)
                assertEquals(1, recorder.cleared.get())
                assertFalse(refresher.reload())
                assertEquals(1, recorder.cleared.get())

                val generation = catalog.generation
                assertTrue(file.setLastModified(2_000_000L))
                assertTrue(refresher.reload())
                assertTrue(catalog.generation > generation)
                assertEquals(setOf("drive"), catalog.keysSnapshot())
                assertEquals(2, recorder.cleared.get())
                assertTrue(recorder.notified.isEmpty())
                assertTrue(recorder.errors.isEmpty())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun failedAsyncReloadReportsErrorWithoutNotifying() =
        runTest {
            val file = configFile()
            val catalog =
                ProviderRemoteCatalog(file) {
                    throw IllegalStateException("boom")
                }
            val recorder = Recorder()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val refresher = refresher(catalog, scope, recorder)
                refresher.refreshAsync(Uri.parse("content://test/doc"))
                advanceUntilIdle()

                assertEquals(1, recorder.errors.size)
                assertTrue(recorder.errors[0] is IllegalStateException)
                assertTrue(recorder.notified.isEmpty())
                assertEquals(0, recorder.cleared.get())
                assertFalse(catalog.isInitialized)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun failedRootRefreshReportsErrorWithoutNotifying() =
        runTest {
            val file = configFile()
            val catalog =
                ProviderRemoteCatalog(file) {
                    throw IllegalStateException("boom")
                }
            val recorder = Recorder()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val refresher = refresher(catalog, scope, recorder)

                assertFalse(refresher.refreshRoots(Uri.parse("content://test/roots")))
                advanceUntilIdle()

                assertEquals(1, recorder.errors.size)
                assertTrue(recorder.notified.isEmpty())
                assertFalse(catalog.isInitialized)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun cancelledRefreshIsNotReportedOrNotified() =
        runTest {
            val file = configFile()
            val catalog =
                ProviderRemoteCatalog(file) {
                    throw CancellationException("cancelled")
                }
            val recorder = Recorder()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val refresher = refresher(catalog, scope, recorder)
                refresher.refreshAsync(Uri.parse("content://test/doc"))
                advanceUntilIdle()

                assertTrue(recorder.errors.isEmpty())
                assertTrue(recorder.notified.isEmpty())
                assertFalse(catalog.isInitialized)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun refreshOnCancelledScopeDoesNothing() =
        runTest {
            val file = configFile()
            val catalog = ProviderRemoteCatalog(file) { listOf(remote("drive")) }
            val recorder = Recorder()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            scope.cancel()
            val refresher = refresher(catalog, scope, recorder)

            refresher.reloadOnBackground()
            refresher.refreshAsync(Uri.parse("content://test/doc"))
            advanceUntilIdle()

            assertTrue(recorder.errors.isEmpty())
            assertTrue(recorder.notified.isEmpty())
            assertFalse(catalog.isInitialized)
        }

    @Test
    fun refreshAsyncNotifiesOnInitializationAndGenerationChangeOnly() =
        runTest {
            val file = configFile()
            val catalog = ProviderRemoteCatalog(file) { listOf(remote("drive")) }
            val recorder = Recorder()
            val events = ArrayList<String>()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val refresher =
                    ProviderCatalogRefresher(
                        remoteCatalog = catalog,
                        scope = scope,
                        clearDirectoryCache = { recorder.cleared.incrementAndGet() },
                        notifyUri = { uri ->
                            recorder.notified.add(uri)
                            events.add("notify:$uri")
                        },
                        onError = { error -> recorder.errors.add(error) },
                    )
                val firstUri = Uri.parse("content://test/first")

                refresher.refreshAsync(firstUri) { events.add("callback") }
                advanceUntilIdle()

                assertTrue(catalog.isInitialized)
                assertEquals(listOf("callback", "notify:$firstUri"), events)
                assertEquals(listOf(firstUri), recorder.notified)
                assertEquals(1, recorder.cleared.get())

                events.clear()
                refresher.refreshAsync(Uri.parse("content://test/unchanged")) {
                    events.add("callback")
                }
                advanceUntilIdle()

                assertTrue(events.isEmpty())
                assertEquals(1, recorder.cleared.get())

                assertTrue(file.setLastModified(2_000_000L))
                val changedUri = Uri.parse("content://test/changed")
                refresher.refreshAsync(changedUri) { events.add("callback") }
                advanceUntilIdle()

                assertEquals(listOf("callback", "notify:$changedUri"), events)
                assertEquals(2, recorder.cleared.get())
                assertTrue(recorder.errors.isEmpty())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun refreshRootsNotifiesWhenInitializedChanges() =
        runTest {
            val file = configFile()
            val catalog = ProviderRemoteCatalog(file) { listOf(remote("drive")) }
            val recorder = Recorder()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val refresher = refresher(catalog, scope, recorder)
                val firstUri = Uri.parse("content://test/roots")

                assertFalse(refresher.refreshRoots(firstUri))
                advanceUntilIdle()

                assertTrue(catalog.isInitialized)
                assertEquals(listOf(firstUri), recorder.notified)
                assertEquals(1, recorder.cleared.get())

                assertTrue(refresher.refreshRoots(Uri.parse("content://test/roots-unchanged")))
                advanceUntilIdle()

                assertEquals(1, recorder.notified.size)

                assertTrue(file.setLastModified(2_000_000L))
                val changedUri = Uri.parse("content://test/roots-changed")
                assertTrue(refresher.refreshRoots(changedUri))
                advanceUntilIdle()

                assertEquals(listOf(firstUri, changedUri), recorder.notified)
                assertEquals(2, recorder.cleared.get())
                assertTrue(recorder.errors.isEmpty())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun reloadOnBackgroundInitializesWithoutNotifying() =
        runTest {
            val file = configFile()
            val catalog = ProviderRemoteCatalog(file) { listOf(remote("drive")) }
            val recorder = Recorder()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                refresher(catalog, scope, recorder).reloadOnBackground()
                advanceUntilIdle()

                assertTrue(catalog.isInitialized)
                assertEquals(1, recorder.cleared.get())
                assertTrue(recorder.notified.isEmpty())
                assertTrue(recorder.errors.isEmpty())
            } finally {
                scope.cancel()
            }
        }
}
