package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@Suppress("LargeClass")
class RemoteListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeRemoteListStore(
        var configuration: RemoteListConfiguration,
    ) : RemoteListStore {
        val hiddenUpdates = mutableListOf<Set<String>>()
        val pinnedUpdates = mutableListOf<Pair<String, Boolean>>()
        val drawerPinnedUpdates = mutableListOf<Pair<String, Boolean>>()
        val renamedRemotes = mutableListOf<Pair<String, String>>()
        val deletedRemotes = mutableListOf<String>()
        val removedShortcuts = mutableListOf<String>()
        val populatedShortcuts = mutableListOf<List<RemoteItem>>()
        var deleteFailure: Exception? = null
        var deleteGate: CompletableDeferred<Unit>? = null
        var deleteCalls = 0
        var removeShortcutFailure: Exception? = null
        val loadQueue = ArrayDeque<suspend () -> RemoteListConfiguration>()
        var loadCalls = 0

        override suspend fun loadConfiguration(): RemoteListConfiguration {
            loadCalls += 1
            val next = loadQueue.removeFirstOrNull()
            return next?.invoke() ?: configuration
        }

        override suspend fun setHiddenRemotes(names: Set<String>) {
            hiddenUpdates += names
            configuration = configuration.copy(hiddenRemoteNames = names)
        }

        override suspend fun setRemotePinned(
            remoteName: String,
            pinned: Boolean,
        ) {
            pinnedUpdates += remoteName to pinned
        }

        override suspend fun setRemoteDrawerPinned(
            remoteName: String,
            pinned: Boolean,
        ) {
            drawerPinnedUpdates += remoteName to pinned
        }

        override suspend fun renameRemote(
            remoteName: String,
            displayName: String,
        ) {
            renamedRemotes += remoteName to displayName
        }

        override suspend fun deleteRemote(remoteName: String) {
            deleteCalls += 1
            deleteGate?.await()
            deleteFailure?.let { throw it }
            deletedRemotes += remoteName
        }

        override suspend fun removeShortcut(remoteName: String) {
            removedShortcuts += remoteName
            removeShortcutFailure?.let { throw it }
        }

        override suspend fun populateShortcuts(remotes: List<RemoteItem>) {
            populatedShortcuts += remotes
        }
    }

    private fun remote(
        name: String,
        type: String = "local",
    ) = RemoteItem(name, type)

    private fun configuration(
        remotes: List<RemoteItem>,
        hidden: Set<String> = emptySet(),
    ) = RemoteListConfiguration(
        compatible = true,
        configFileCreated = true,
        remotes = remotes,
        hiddenRemoteNames = hidden,
        abis = listOf("arm64-v8a"),
        supportsHomeScreenShortcuts = true,
    )

    private fun viewModel(store: FakeRemoteListStore) = RemoteListViewModel(store, mainDispatcherRule.dispatcher)

    @Test
    fun abiStateDetectsArmDowngrade() {
        assertEquals(
            RemoteListAbiState.ARM_DOWNGRADE,
            remoteListAbiState(arrayOf("arm64-v8a", "armeabi-v7a", "armeabi")),
        )
        assertEquals(
            RemoteListAbiState.ARM_DOWNGRADE,
            remoteListAbiState(arrayOf("x86_64", "armeabi")),
        )
        assertEquals(
            RemoteListAbiState.UNSUPPORTED,
            remoteListAbiState(arrayOf("arm64-v8a")),
        )
        assertEquals(
            RemoteListAbiState.UNSUPPORTED,
            remoteListAbiState(arrayOf("x86", "x86_64")),
        )
    }

    @Test
    fun visibleRemotesHideAndSortPinnedFirst() {
        val pinned = remote("zulu").pin(true).toListItem()
        val alpha = remote("alpha").toListItem()
        val hidden = remote("hidden").toListItem()
        val visible = visibleRemotes(listOf(pinned, alpha, hidden), setOf("hidden"))
        assertEquals(listOf("zulu", "alpha"), visible.map { it.name })
    }

    @Test
    fun remoteListItemEqualityIncludesDisplayProperties() {
        val ui = remote("alpha").toListItem()

        assertEquals(ui, ui.copy())
        assertNotEquals(ui, ui.copy(displayName = "Photos"))
        assertNotEquals(ui, ui.copy(isPinned = true))
        assertNotEquals(ui, ui.copy(isDrawerPinned = true))
    }

    @Test
    fun hiddenRemotesDropUnknownNames() {
        val remotes = listOf(remote("alpha"), remote("bravo")).map { it.toListItem() }
        assertEquals(setOf("alpha"), normalizeHiddenRemotes(remotes, setOf("alpha", "removed")))
    }

    @Test
    fun refreshPublishesVisibleAndAllRemotes() =
        runTest {
            val alpha = remote("alpha")
            val hidden = remote("hidden")
            val store = FakeRemoteListStore(configuration(listOf(hidden, alpha), setOf("hidden")))
            val model = viewModel(store)

            model.refresh()
            advanceUntilIdle()

            val state = model.state.value
            assertFalse(state.loading)
            assertEquals(listOf("alpha"), state.remotes.map { it.name })
            assertEquals(listOf("alpha", "hidden"), state.allRemotes.map { it.name })
            assertEquals(setOf("hidden"), state.hiddenRemoteNames)
            assertTrue(state.supportsHomeScreenShortcuts)
        }

    @Test
    fun slowCatalogKeepsLoadingStateUntilResultArrives() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val store = FakeRemoteListStore(configuration(emptyList()))
            store.loadQueue += {
                gate.await()
                configuration(listOf(remote("alpha")))
            }
            val model = viewModel(store)

            model.refresh()
            advanceUntilIdle()

            assertTrue("Slow catalog load must keep loading visible", model.state.value.loading)
            assertFalse(model.state.value.loadError)
            assertTrue(
                model.state.value.remotes
                    .isEmpty(),
            )

            gate.complete(Unit)
            advanceUntilIdle()

            val state = model.state.value
            assertFalse(state.loading)
            assertFalse(state.loadError)
            assertEquals(listOf("alpha"), state.remotes.map { it.name })
        }

    @Test
    fun olderSlowCatalogResultDoesNotReplaceNewerRefresh() =
        runTest {
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val store = FakeRemoteListStore(configuration(emptyList()))
            store.loadQueue += {
                firstStarted.complete(Unit)
                withContext(NonCancellable) { releaseFirst.await() }
                configuration(listOf(remote("stale")))
            }
            store.loadQueue += { configuration(listOf(remote("fresh"))) }
            val model = viewModel(store)

            model.refresh()
            advanceUntilIdle()
            assertTrue(firstStarted.isCompleted)
            assertTrue(model.state.value.loading)
            model.refresh()
            advanceUntilIdle()

            assertEquals(
                listOf("fresh"),
                model.state.value.remotes
                    .map { it.name },
            )

            releaseFirst.complete(Unit)
            advanceUntilIdle()

            val state = model.state.value
            assertFalse(state.loading)
            assertFalse(state.loadError)
            assertEquals(
                "Stale result must not overwrite newer refresh",
                listOf("fresh"),
                state.remotes.map { it.name },
            )
        }

    @Test
    fun olderSlowCatalogFailureDoesNotReplaceNewerSuccess() =
        runTest {
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val store = FakeRemoteListStore(configuration(emptyList()))
            store.loadQueue += {
                firstStarted.complete(Unit)
                withContext(NonCancellable) { releaseFirst.await() }
                throw IOException("stale dump failure")
            }
            store.loadQueue += { configuration(listOf(remote("fresh"))) }
            val model = viewModel(store)

            model.refresh()
            advanceUntilIdle()
            assertTrue(firstStarted.isCompleted)
            model.refresh()
            advanceUntilIdle()

            assertEquals(
                listOf("fresh"),
                model.state.value.remotes
                    .map { it.name },
            )

            releaseFirst.complete(Unit)
            advanceUntilIdle()

            val state = model.state.value
            assertFalse(state.loading)
            assertFalse("Stale failure must not surface over newer success", state.loadError)
            assertEquals(listOf("fresh"), state.remotes.map { it.name })
        }

    @Test
    fun catalogFailureSurfacesErrorAndRetryRecovers() =
        runTest {
            val store = FakeRemoteListStore(configuration(emptyList()))
            store.loadQueue += { throw IOException("config dump failed") }
            store.loadQueue += { configuration(listOf(remote("alpha"))) }
            val model = viewModel(store)

            model.refresh()
            advanceUntilIdle()

            val failed = model.state.value
            assertFalse(failed.loading)
            assertTrue("Catalog failure must be visible", failed.loadError)
            assertTrue(failed.remotes.isEmpty())

            model.refresh()
            advanceUntilIdle()

            val recovered = model.state.value
            assertFalse(recovered.loading)
            assertFalse(recovered.loadError)
            assertEquals(listOf("alpha"), recovered.remotes.map { it.name })
        }

    @Test
    fun singleVisibleRemotePopulatesShortcutsOnRefresh() =
        runTest {
            val only = remote("only")
            val store = FakeRemoteListStore(configuration(listOf(only)))
            val model = viewModel(store)

            model.refresh(populateShortcutsWhenSingle = true)
            advanceUntilIdle()

            assertEquals(listOf("only"), store.populatedShortcuts.single().map { it.name })
        }

    @Test
    fun multipleVisibleRemotesDoNotPopulateShortcuts() =
        runTest {
            val store = FakeRemoteListStore(configuration(listOf(remote("alpha"), remote("bravo"))))
            val model = viewModel(store)

            model.refresh(populateShortcutsWhenSingle = true)
            advanceUntilIdle()

            assertTrue(store.populatedShortcuts.isEmpty())
        }

    @Test
    fun togglePinnedPersistsAndReorders() =
        runTest {
            val alpha = remote("alpha")
            val zulu = remote("zulu")
            val store = FakeRemoteListStore(configuration(listOf(alpha, zulu)))
            val model = viewModel(store)
            model.refresh()
            advanceUntilIdle()

            val zuluItem =
                model.state.value.remotes
                    .first { it.name == "zulu" }
            model.togglePinned(zuluItem)
            advanceUntilIdle()

            assertEquals(listOf("zulu" to true), store.pinnedUpdates)
            assertFalse(zulu.isPinned)
            val pinnedZulu =
                model.state.value.remotes
                    .first { it.name == "zulu" }
            assertTrue(pinnedZulu.isPinned)
            assertEquals(
                listOf("zulu", "alpha"),
                model.state.value.remotes
                    .map { it.name },
            )

            model.togglePinned(pinnedZulu)
            advanceUntilIdle()

            assertEquals(listOf("zulu" to true, "zulu" to false), store.pinnedUpdates)
            assertFalse(
                model.state.value.remotes
                    .first { it.name == "zulu" }
                    .isPinned,
            )
            assertEquals(
                listOf("alpha", "zulu"),
                model.state.value.remotes
                    .map { it.name },
            )
        }

    @Test
    fun toggleDrawerPinnedPersistsAndEmitsEffects() =
        runTest {
            val alpha = remote("alpha")
            val store = FakeRemoteListStore(configuration(listOf(alpha)))
            val model = viewModel(store)
            val effects = mutableListOf<RemoteListEffect>()
            val states = mutableListOf<RemoteListViewModel.UiState>()
            val effectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effects += it }
                }
            val stateJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.state.collect { states += it }
                }
            model.refresh()
            advanceUntilIdle()
            val initial = model.state.value
            val initialEmissionCount = states.size
            val alphaItem = initial.remotes.single()
            assertFalse(alphaItem.isDrawerPinned)

            model.toggleDrawerPinned(alphaItem)
            advanceUntilIdle()
            assertFalse(alpha.isDrawerPinned)
            assertTrue(states.size > initialEmissionCount)
            assertFalse(initial.remotes.single().isDrawerPinned)
            val pinnedAlpha =
                model.state.value.remotes
                    .single()
            assertTrue(pinnedAlpha.isDrawerPinned)
            assertEquals(
                initial.remotes.map { it.name },
                model.state.value.remotes
                    .map { it.name },
            )
            assertEquals(listOf("alpha" to true), store.drawerPinnedUpdates)
            assertEquals(listOf<RemoteListEffect>(RemoteListEffect.AddToNavDrawer), effects)

            val pinnedEmissionCount = states.size
            model.toggleDrawerPinned(pinnedAlpha)
            advanceUntilIdle()
            assertTrue(states.size > pinnedEmissionCount)
            assertTrue(pinnedAlpha.isDrawerPinned)
            assertFalse(
                model.state.value.remotes
                    .single()
                    .isDrawerPinned,
            )
            assertEquals(listOf("alpha" to true, "alpha" to false), store.drawerPinnedUpdates)
            assertEquals(
                listOf(RemoteListEffect.AddToNavDrawer, RemoteListEffect.RemoveFromNavDrawer),
                effects,
            )
            stateJob.cancel()
            effectJob.cancel()
        }

    @Test
    fun pinUnpinSingleRemoteEmitsStateWithoutReordering() =
        runTest {
            val store = FakeRemoteListStore(configuration(listOf(remote("alpha"))))
            val model = viewModel(store)
            val states = mutableListOf<RemoteListViewModel.UiState>()
            val stateJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.state.collect { states += it }
                }
            model.refresh()
            advanceUntilIdle()
            val initial = model.state.value
            val initialItem = initial.remotes.single()
            assertFalse(initialItem.isPinned)

            val initialCount = states.size
            model.togglePinned(initialItem)
            advanceUntilIdle()
            assertTrue(states.size > initialCount)
            assertFalse(initial.remotes.single().isPinned)
            val pinned =
                model.state.value.remotes
                    .single()
            assertTrue(pinned.isPinned)
            assertEquals(
                listOf("alpha"),
                model.state.value.remotes
                    .map { it.name },
            )
            assertEquals(listOf("alpha" to true), store.pinnedUpdates)

            val pinnedCount = states.size
            model.togglePinned(pinned)
            advanceUntilIdle()
            assertTrue(states.size > pinnedCount)
            assertTrue(pinned.isPinned)
            assertFalse(
                model.state.value.remotes
                    .single()
                    .isPinned,
            )
            assertEquals(listOf("alpha" to true, "alpha" to false), store.pinnedUpdates)
            stateJob.cancel()
        }

    @Test
    fun renamePersistsDisplayNameAndDismissesDialog() =
        runTest {
            val alpha = remote("alpha")
            val store = FakeRemoteListStore(configuration(listOf(alpha, remote("zulu"))))
            val model = viewModel(store)
            val states = mutableListOf<RemoteListViewModel.UiState>()
            val stateJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.state.collect { states += it }
                }
            model.refresh()
            advanceUntilIdle()

            val alphaItem =
                model.state.value.remotes
                    .first { it.name == "alpha" }
            model.showRenameDialog(alphaItem)
            assertEquals(RemoteListDialog.Rename(alphaItem), model.state.value.dialog)
            val beforeRename = model.state.value
            val beforeRenameCount = states.size

            model.renameRemote(alphaItem, "Photos")
            advanceUntilIdle()

            assertEquals(listOf("alpha" to "Photos"), store.renamedRemotes)
            assertEquals("alpha", alpha.displayName)
            assertNull(model.state.value.dialog)
            assertTrue(states.size > beforeRenameCount)
            assertFalse(
                beforeRename.remotes
                    .first { it.name == "alpha" }
                    .displayName == "Photos",
            )
            val renamed =
                model.state.value.remotes
                    .first { it.name == "alpha" }
            assertEquals("Photos", renamed.displayName)
            assertEquals(
                listOf("alpha", "zulu"),
                model.state.value.remotes
                    .map { it.name },
            )
            assertEquals(
                "Photos",
                model.state.value.allRemotes
                    .first { it.name == "alpha" }
                    .displayName,
            )
            stateJob.cancel()
        }

    @Test
    fun refreshPublishesPersistedDisplayChanges() =
        runTest {
            val alpha = remote("alpha")
            val store = FakeRemoteListStore(configuration(listOf(alpha)))
            val model = viewModel(store)
            val states = mutableListOf<RemoteListViewModel.UiState>()
            val stateJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.state.collect { states += it }
                }
            model.refresh()
            advanceUntilIdle()
            val initial =
                model.state.value.remotes
                    .single()

            val persisted =
                remote("alpha").also {
                    it.displayName = "Persisted Photos"
                    it.pin(true)
                    it.setDrawerPinned(true)
                }
            store.configuration = configuration(listOf(persisted))
            val beforeRefreshCount = states.size
            model.refresh()
            advanceUntilIdle()

            assertTrue(states.size > beforeRefreshCount)
            assertFalse(initial.isPinned)
            assertFalse(initial.isDrawerPinned)
            assertEquals("alpha", initial.displayName)
            val refreshed =
                model.state.value.remotes
                    .single()
            assertEquals("Persisted Photos", refreshed.displayName)
            assertTrue(refreshed.isPinned)
            assertTrue(refreshed.isDrawerPinned)
            assertEquals(
                "Persisted Photos",
                model.state.value.allRemotes
                    .single()
                    .displayName,
            )
            stateJob.cancel()
        }

    @Test
    fun deleteRemovesRemoteDataAndDrawerPin() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo").apply { setDrawerPinned(true) }
            val store =
                FakeRemoteListStore(
                    configuration(listOf(alpha, bravo), hidden = setOf("alpha", "bravo")),
                )
            val model = viewModel(store)
            val effects = mutableListOf<RemoteListEffect>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effects += it }
                }
            model.refresh()
            advanceUntilIdle()

            val bravoItem =
                model.state.value.allRemotes
                    .first { it.name == "bravo" }
            model.showDeleteDialog(bravoItem)
            assertEquals(RemoteListDialog.Delete(bravoItem), model.state.value.dialog)

            model.deleteRemote(bravoItem)
            advanceUntilIdle()

            assertNull(model.state.value.dialog)
            assertEquals(listOf("bravo"), store.deletedRemotes)
            assertEquals(listOf("bravo"), store.removedShortcuts)
            assertEquals(
                listOf("alpha"),
                model.state.value.allRemotes
                    .map { it.name },
            )
            assertEquals(setOf("alpha"), model.state.value.hiddenRemoteNames)
            assertEquals(listOf<RemoteListEffect>(RemoteListEffect.RemoveFromNavDrawer), effects)
            job.cancel()
        }

    @Test
    fun deleteFailurePreservesRemoteStateDialogAndEffects() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo").apply { setDrawerPinned(true) }
            val store =
                FakeRemoteListStore(
                    configuration(listOf(alpha, bravo), hidden = setOf("alpha", "bravo")),
                )
            store.deleteFailure = IOException("delete failed")
            val model = viewModel(store)
            val effects = mutableListOf<RemoteListEffect>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effects += it }
                }
            model.refresh()
            advanceUntilIdle()

            val bravoItem =
                model.state.value.allRemotes
                    .first { it.name == "bravo" }
            model.showDeleteDialog(bravoItem)
            model.deleteRemote(bravoItem)
            advanceUntilIdle()

            val state = model.state.value
            assertEquals(setOf("alpha", "bravo"), state.allRemotes.map { it.name }.toSet())
            assertEquals(setOf("alpha", "bravo"), state.hiddenRemoteNames)
            assertEquals(RemoteListDialog.Delete(bravoItem), state.dialog)
            assertEquals(
                RemoteDeleteError.Failed("bravo", "delete failed"),
                state.deleteError,
            )
            assertTrue(store.deletedRemotes.isEmpty())
            assertTrue(store.removedShortcuts.isEmpty())
            assertTrue(effects.isEmpty())
            job.cancel()
        }

    @Test
    fun deleteReferencedByTasksPreservesStateAndReportsTaskIds() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo").apply { setDrawerPinned(true) }
            val store =
                FakeRemoteListStore(
                    configuration(listOf(alpha, bravo), hidden = setOf("bravo")),
                )
            store.deleteFailure = RemoteInUseException("bravo", listOf(42L, 43L))
            val model = viewModel(store)
            val effects = mutableListOf<RemoteListEffect>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effects += it }
                }
            model.refresh()
            advanceUntilIdle()

            val bravoItem =
                model.state.value.allRemotes
                    .first { it.name == "bravo" }
            model.showDeleteDialog(bravoItem)
            model.deleteRemote(bravoItem)
            advanceUntilIdle()

            val state = model.state.value
            assertEquals(setOf("alpha", "bravo"), state.allRemotes.map { it.name }.toSet())
            assertEquals(listOf("alpha"), state.remotes.map { it.name })
            assertEquals(setOf("bravo"), state.hiddenRemoteNames)
            assertEquals(RemoteListDialog.Delete(bravoItem), state.dialog)
            assertEquals(
                RemoteDeleteError.ReferencedByTasks("bravo", listOf(42L, 43L)),
                state.deleteError,
            )
            assertTrue(store.deletedRemotes.isEmpty())
            assertTrue(store.removedShortcuts.isEmpty())
            assertTrue(effects.isEmpty())
            job.cancel()
        }

    @Test
    fun successfulDeleteRetryClearsPriorDeleteError() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo").apply { setDrawerPinned(true) }
            val store =
                FakeRemoteListStore(
                    configuration(listOf(alpha, bravo), hidden = setOf("alpha")),
                )
            store.deleteFailure = IOException("transient failure")
            val model = viewModel(store)
            val effects = mutableListOf<RemoteListEffect>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effects += it }
                }
            model.refresh()
            advanceUntilIdle()

            val bravoItem =
                model.state.value.remotes
                    .single()
            model.deleteRemote(bravoItem)
            advanceUntilIdle()
            assertEquals(
                RemoteDeleteError.Failed("bravo", "transient failure"),
                model.state.value.deleteError,
            )
            assertEquals(
                listOf("bravo"),
                model.state.value.remotes
                    .map { it.name },
            )

            store.deleteFailure = null
            model.deleteRemote(bravoItem)
            advanceUntilIdle()

            val state = model.state.value
            assertEquals(listOf("alpha"), state.allRemotes.map { it.name })
            assertEquals(setOf("alpha"), state.hiddenRemoteNames)
            assertTrue(state.remotes.isEmpty())
            assertNull(state.dialog)
            assertNull(state.deleteError)
            assertEquals(listOf("bravo"), store.removedShortcuts)
            assertEquals(listOf<RemoteListEffect>(RemoteListEffect.RemoveFromNavDrawer), effects)
            job.cancel()
        }

    @Test
    fun dismissDialogClearsStaleDeleteError() =
        runTest {
            val alpha = remote("alpha")
            val store = FakeRemoteListStore(configuration(listOf(alpha)))
            store.deleteFailure = IOException("delete failed")
            val model = viewModel(store)
            model.refresh()
            advanceUntilIdle()
            val alphaItem =
                model.state.value.remotes
                    .single()

            model.showDeleteDialog(alphaItem)
            model.deleteRemote(alphaItem)
            advanceUntilIdle()
            assertNotNull(model.state.value.deleteError)

            model.dismissDialog()

            assertNull(model.state.value.dialog)
            assertNull("Closing the delete dialog must clear deleteError", model.state.value.deleteError)
        }

    @Test
    fun openingAnotherDeleteDialogClearsStaleDeleteError() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo")
            val store = FakeRemoteListStore(configuration(listOf(alpha, bravo)))
            store.deleteFailure = IOException("delete failed")
            val model = viewModel(store)
            model.refresh()
            advanceUntilIdle()
            val alphaItem =
                model.state.value.remotes
                    .first { it.name == "alpha" }
            val bravoItem =
                model.state.value.remotes
                    .first { it.name == "bravo" }

            model.showDeleteDialog(alphaItem)
            model.deleteRemote(alphaItem)
            advanceUntilIdle()
            assertNotNull(model.state.value.deleteError)

            model.showDeleteDialog(bravoItem)

            assertEquals(RemoteListDialog.Delete(bravoItem), model.state.value.dialog)
            assertNull("Opening another delete dialog must clear stale deleteError", model.state.value.deleteError)
        }

    @Test
    fun rapidDuplicateDeleteStartsOnlyOneOperation() =
        runTest {
            val alpha = remote("alpha")
            val store = FakeRemoteListStore(configuration(listOf(alpha)))
            val gate = CompletableDeferred<Unit>()
            store.deleteGate = gate
            val model = viewModel(store)
            model.refresh()
            advanceUntilIdle()
            val alphaItem =
                model.state.value.remotes
                    .single()
            model.showDeleteDialog(alphaItem)

            model.deleteRemote(alphaItem)
            advanceUntilIdle()
            assertTrue("Delete should be marked in flight while awaiting store", model.state.value.deleting)
            assertEquals(1, store.deleteCalls)

            model.deleteRemote(alphaItem)
            advanceUntilIdle()
            assertEquals("Duplicate confirm must not start another delete", 1, store.deleteCalls)

            gate.complete(Unit)
            advanceUntilIdle()

            val state = model.state.value
            assertFalse(state.deleting)
            assertNull(state.dialog)
            assertEquals(listOf("alpha"), store.deletedRemotes)
            assertEquals(listOf("alpha"), store.removedShortcuts)
        }

    @Test
    fun deleteCompletesWhenShortcutCleanupFails() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo").apply { setDrawerPinned(true) }
            val store = FakeRemoteListStore(configuration(listOf(alpha, bravo)))
            store.removeShortcutFailure = IllegalStateException("shortcut cleanup failed")
            val model = viewModel(store)
            val effects = mutableListOf<RemoteListEffect>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effects += it }
                }
            model.refresh()
            advanceUntilIdle()
            val bravoItem =
                model.state.value.remotes
                    .first { it.name == "bravo" }

            model.showDeleteDialog(bravoItem)
            model.deleteRemote(bravoItem)
            advanceUntilIdle()

            val state = model.state.value
            assertEquals(listOf("alpha"), state.allRemotes.map { it.name })
            assertNull("Shortcut cleanup failure must not keep the delete dialog open", state.dialog)
            assertNull("Shortcut cleanup failure must not report remote deletion failure", state.deleteError)
            assertFalse(state.deleting)
            assertEquals(listOf("bravo"), store.deletedRemotes)
            assertEquals(listOf("bravo"), store.removedShortcuts)
            assertEquals(listOf<RemoteListEffect>(RemoteListEffect.RemoveFromNavDrawer), effects)
            job.cancel()
        }

    @Test
    fun refreshPreservesDeleteErrorWhileSameDeleteDialogIsOpen() =
        runTest {
            val alpha = remote("alpha")
            val store = FakeRemoteListStore(configuration(listOf(alpha)))
            store.deleteFailure = IOException("delete failed")
            val model = viewModel(store)
            model.refresh()
            advanceUntilIdle()
            val alphaItem =
                model.state.value.remotes
                    .single()

            model.showDeleteDialog(alphaItem)
            model.deleteRemote(alphaItem)
            advanceUntilIdle()
            val error = RemoteDeleteError.Failed("alpha", "delete failed")
            assertEquals(error, model.state.value.deleteError)

            model.refresh()
            advanceUntilIdle()

            val state = model.state.value
            assertEquals(RemoteListDialog.Delete(alphaItem), state.dialog)
            assertEquals("Refresh must preserve visible error for the open delete dialog", error, state.deleteError)
        }

    @Test
    fun deleteSuccessUpdatesStateEvenWhenEffectCollectorIsStalled() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo").apply { setDrawerPinned(true) }
            val charlie = remote("charlie")
            val store = FakeRemoteListStore(configuration(listOf(alpha, bravo, charlie)))
            val model = viewModel(store)
            val effectGate = CompletableDeferred<Unit>()
            val effects = mutableListOf<RemoteListEffect>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effect ->
                        effects += effect
                        effectGate.await()
                    }
                }
            model.refresh()
            advanceUntilIdle()
            val charlieItem =
                model.state.value.remotes
                    .first { it.name == "charlie" }

            // One effect is delivered to the blocked collector and one fills the buffer.
            model.toggleDrawerPinned(charlieItem)
            advanceUntilIdle()
            val pinnedCharlie =
                model.state.value.remotes
                    .first { it.name == "charlie" }
            model.toggleDrawerPinned(pinnedCharlie)
            advanceUntilIdle()

            val bravoItem =
                model.state.value.remotes
                    .first { it.name == "bravo" }
            model.showDeleteDialog(bravoItem)
            model.deleteRemote(bravoItem)
            advanceUntilIdle()

            val state = model.state.value
            assertNull("Dialog must close after successful delete even if effect collector stalls", state.dialog)
            assertFalse(state.deleting)
            assertEquals(listOf("alpha", "charlie"), state.allRemotes.map { it.name })
            assertEquals(listOf("bravo"), store.deletedRemotes)
            effectGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                "Delete nav-drawer effect must be queued and eventually delivered",
                listOf(
                    RemoteListEffect.AddToNavDrawer,
                    RemoteListEffect.RemoveFromNavDrawer,
                    RemoteListEffect.RemoveFromNavDrawer,
                ),
                effects,
            )
            job.cancel()
        }

    @Test
    fun setHiddenRemotesPersistsNormalizedSelection() =
        runTest {
            val alpha = remote("alpha")
            val bravo = remote("bravo")
            val store = FakeRemoteListStore(configuration(listOf(alpha, bravo)))
            val model = viewModel(store)
            model.refresh()
            advanceUntilIdle()

            model.showHiddenRemotesDialog()
            assertEquals(RemoteListDialog.HiddenRemotes, model.state.value.dialog)

            model.setHiddenRemotes(setOf("bravo", "unknown"))
            advanceUntilIdle()

            assertEquals(listOf(setOf("bravo")), store.hiddenUpdates)
            assertEquals(setOf("bravo"), model.state.value.hiddenRemoteNames)
            assertEquals(
                listOf("alpha"),
                model.state.value.remotes
                    .map { it.name },
            )
            assertNull(model.state.value.dialog)
        }
}
