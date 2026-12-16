@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import android.net.Uri
import ca.pkay.rcloneexplorer.ui.SafPermissionItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SafPermissionListLoaderTest {
    @Test
    fun overlappingRefreshCannotPublishStalePermissions() =
        runTest {
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            val oldUri = Uri.parse("content://com.android.externalstorage.documents/tree/old")
            val newUri = Uri.parse("content://com.android.externalstorage.documents/tree/new")
            var currentUris = listOf(oldUri)
            val firstLookupStarted = CompletableDeferred<Unit>()
            val releaseFirstLookup = CompletableDeferred<Unit>()
            val loader =
                SafPermissionListLoader(
                    readUris = { currentUris },
                    labelFor = { uri ->
                        if (uri == oldUri) {
                            withContext(NonCancellable) {
                                firstLookupStarted.complete(Unit)
                                releaseFirstLookup.await()
                            }
                            "old label"
                        } else {
                            "new label"
                        }
                    },
                    ioDispatcher = ioDispatcher,
                )
            var published: List<SafPermissionItem>? = null

            loader.refresh(this, isHostReady = { true }) { published = it }
            advanceUntilIdle()
            assertTrue(firstLookupStarted.isCompleted)
            assertNull(published)

            currentUris = listOf(newUri)
            loader.refresh(this, isHostReady = { true }) { published = it }
            advanceUntilIdle()
            assertEquals(listOf(SafPermissionItem(newUri, "new label")), published)

            releaseFirstLookup.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf(SafPermissionItem(newUri, "new label")), published)
        }
}
