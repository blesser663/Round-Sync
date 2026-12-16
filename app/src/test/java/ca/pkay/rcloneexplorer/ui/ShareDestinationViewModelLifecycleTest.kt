package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.MainDispatcherRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareDestinationViewModelLifecycleTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val remote = RemoteItem("drive", "drive")

    private fun item(
        name: String,
        path: String,
        isDir: Boolean = false,
    ) = FileItem(remote, path, name, 0, "2026-06-01T00:00:00Z", "text/plain", isDir, false)

    private fun viewModel() = ShareDestinationViewModel(Dispatchers.Unconfined)

    @Test
    fun rotationDuringInFlightLoadReplaysDirectoryRequestForRecreatedView() =
        runTest {
            val load =
                ShareDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "photos/2024",
                    startAtRoot = false,
                )
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "photos/2024",
                    pathStack = listOf("//drive", "photos"),
                    loadDirectory = true,
                ),
            )
            assertEquals(load, viewModel.effects.first())

            // The old view cancels its scoped listing; only the ViewModel state survives.
            viewModel.onViewDestroyed()
            assertTrue(viewModel.state.value.loading)
            viewModel.onViewAvailable()
            assertEquals(load, viewModel.effects.first())

            viewModel.onDirectoryLoaded("photos/2024", listOf(item("one.txt", "photos/2024/one.txt")))
            assertFalse(viewModel.state.value.loading)
            assertTrue(viewModel.state.value.initialized)

            // A later rotation does not replay completed work.
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun rotationDuringFolderCreationCancelsAndReloadsWithoutReplayingMakeDirectory() =
        runTest {
            val makeFolder =
                ShareDestinationEffect.MakeDirectory(
                    newPath = "photos/2024",
                    pathWhenStarted = "photos",
                )
            val reload =
                ShareDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "photos",
                    startAtRoot = false,
                )
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "photos",
                    pathStack = listOf("//drive"),
                    items = listOf(item("one.txt", "photos/one.txt")),
                    initialized = true,
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted("2024"))
            assertEquals(makeFolder, viewModel.effects.first())

            viewModel.onViewDestroyed()
            assertTrue(viewModel.state.value.loading)
            viewModel.onMakeDirectoryCancelled("photos")
            viewModel.onViewAvailable()
            assertEquals(reload, viewModel.effects.first())
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            // Rotation during the follow-up reload also restores the pending listing.
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(reload, viewModel.effects.first())
            viewModel.onDirectoryLoaded(
                "photos",
                listOf(
                    item("one.txt", "photos/one.txt"),
                    item("2024", "photos/2024", isDir = true),
                ),
            )
            assertFalse(viewModel.state.value.loading)
            assertTrue(viewModel.state.value.initialized)

            // A cancelled folder creation no longer blocks a later create attempt.
            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted("2025"))
            assertEquals(
                ShareDestinationEffect.MakeDirectory(
                    newPath = "photos/2025",
                    pathWhenStarted = "photos",
                ),
                viewModel.effects.first(),
            )
        }

    @Test
    fun nestedRelativeDirectoryClickBuildsCrumbsFromEnteredComponents() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "photos",
                    pathStack = listOf("//drive"),
                    items = listOf(item("2024", "photos/2024", isDir = true)),
                    initialized = true,
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.DirectoryClicked("photos/2024"))
            val state = viewModel.state.value
            assertEquals("photos/2024", state.currentPath)
            assertEquals(listOf("//drive", "photos"), state.pathStack)
            assertEquals(
                listOf(
                    ShareBreadcrumb("drive", "//drive"),
                    ShareBreadcrumb("photos", "photos"),
                    ShareBreadcrumb("2024", "photos/2024"),
                ),
                state.breadcrumbs,
            )
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "photos/2024",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun restoredEmptyDirectoryDoesNotRequestLoad() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "photos",
                    pathStack = listOf("//drive"),
                    items = emptyList(),
                    initialized = true,
                    loadDirectory = false,
                ),
            )
            val state = viewModel.state.value
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertTrue(state.items.isEmpty())
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun legacyRootPrefixedRestoredPathNormalizesAndLoadsRelativePath() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive/photos/2024",
                    loadDirectory = true,
                ),
            )
            val state = viewModel.state.value
            assertEquals("photos/2024", state.currentPath)
            assertEquals(listOf("//drive", "photos"), state.pathStack)
            assertEquals(
                listOf(
                    ShareBreadcrumb("drive", "//drive"),
                    ShareBreadcrumb("photos", "photos"),
                    ShareBreadcrumb("2024", "photos/2024"),
                ),
                state.breadcrumbs,
            )
            assertEquals(
                ShareDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "photos/2024",
                    startAtRoot = false,
                ),
                viewModel.effects.first(),
            )
        }

    @Test
    fun rotationBeforeOriginalEffectIsConsumedDoesNotQueueDuplicateLoad() =
        runTest {
            val load =
                ShareDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "photos/2024",
                    startAtRoot = false,
                )
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "photos/2024",
                    loadDirectory = true,
                ),
            )

            // The old view tears down before collecting the effect still buffered in the channel.
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()

            assertEquals(load, viewModel.effects.first())
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun rotationWhileSortingLoadedContentDoesNotReloadDirectory() =
        runTest {
            val viewModel = ShareDestinationViewModel(StandardTestDispatcher(testScheduler))
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "photos",
                    loadDirectory = true,
                ),
            )
            assertEquals(
                ShareDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "photos",
                    startAtRoot = false,
                ),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded(
                "photos",
                listOf(item("one.txt", "photos/one.txt")),
            )
            assertTrue(viewModel.state.value.loading)

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            advanceUntilIdle()
            assertFalse(viewModel.state.value.loading)
            assertTrue(viewModel.state.value.initialized)
        }

    @Test
    fun duplicateFolderSubmissionWhileCreationIsInFlightIsIgnored() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "photos",
                    items = listOf(item("one.txt", "photos/one.txt")),
                    initialized = true,
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted("2024"))
            assertEquals(
                ShareDestinationEffect.MakeDirectory(
                    newPath = "photos/2024",
                    pathWhenStarted = "photos",
                ),
                viewModel.effects.first(),
            )

            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted("other"))
            assertTrue(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onMakeDirectoryFinished("photos")
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "photos",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
        }
}
