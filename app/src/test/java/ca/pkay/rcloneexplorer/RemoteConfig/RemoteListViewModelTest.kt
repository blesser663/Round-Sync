package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.MainDispatcherRule
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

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

        override fun loadConfiguration(): RemoteListConfiguration = configuration

        override fun setHiddenRemotes(names: Set<String>) {
            hiddenUpdates += names
            configuration = configuration.copy(hiddenRemoteNames = names)
        }

        override fun setRemotePinned(
            remoteName: String,
            pinned: Boolean,
        ) {
            pinnedUpdates += remoteName to pinned
        }

        override fun setRemoteDrawerPinned(
            remoteName: String,
            pinned: Boolean,
        ) {
            drawerPinnedUpdates += remoteName to pinned
        }

        override fun renameRemote(
            remoteName: String,
            displayName: String,
        ) {
            renamedRemotes += remoteName to displayName
        }

        override suspend fun deleteRemote(remoteName: String) {
            deletedRemotes += remoteName
        }

        override suspend fun removeShortcut(remoteName: String) {
            removedShortcuts += remoteName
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
        val pinned = remote("zulu").pin(true)
        val alpha = remote("alpha")
        val hidden = remote("hidden")
        val visible = visibleRemotes(listOf(pinned, alpha, hidden), setOf("hidden"))
        assertEquals(listOf("zulu", "alpha"), visible.map { it.name })
    }

    @Test
    fun hiddenRemotesDropUnknownNames() {
        val remotes = listOf(remote("alpha"), remote("bravo"))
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

            model.togglePinned(zulu)
            advanceUntilIdle()

            assertEquals(listOf("zulu" to true), store.pinnedUpdates)
            assertTrue(zulu.isPinned)
            assertEquals(
                listOf("zulu", "alpha"),
                model.state.value.remotes
                    .map { it.name },
            )

            model.togglePinned(zulu)
            advanceUntilIdle()

            assertEquals(listOf("zulu" to true, "zulu" to false), store.pinnedUpdates)
            assertFalse(zulu.isPinned)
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
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    model.effects.collect { effects += it }
                }
            model.refresh()
            advanceUntilIdle()

            model.toggleDrawerPinned(alpha)
            advanceUntilIdle()
            assertTrue(alpha.isDrawerPinned)
            assertEquals(listOf("alpha" to true), store.drawerPinnedUpdates)
            assertEquals(listOf<RemoteListEffect>(RemoteListEffect.AddToNavDrawer), effects)

            model.toggleDrawerPinned(alpha)
            advanceUntilIdle()
            assertFalse(alpha.isDrawerPinned)
            assertEquals(listOf("alpha" to true, "alpha" to false), store.drawerPinnedUpdates)
            assertEquals(
                listOf(RemoteListEffect.AddToNavDrawer, RemoteListEffect.RemoveFromNavDrawer),
                effects,
            )
            job.cancel()
        }

    @Test
    fun renamePersistsDisplayNameAndDismissesDialog() =
        runTest {
            val alpha = remote("alpha")
            val store = FakeRemoteListStore(configuration(listOf(alpha)))
            val model = viewModel(store)
            model.refresh()
            advanceUntilIdle()

            model.showRenameDialog(alpha)
            assertEquals(RemoteListDialog.Rename(alpha), model.state.value.dialog)

            model.renameRemote(alpha, "Photos")
            advanceUntilIdle()

            assertEquals(listOf("alpha" to "Photos"), store.renamedRemotes)
            assertEquals("Photos", alpha.displayName)
            assertNull(model.state.value.dialog)
            assertEquals(
                "Photos",
                model.state.value.remotes
                    .single()
                    .displayName,
            )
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

            model.showDeleteDialog(bravo)
            assertEquals(RemoteListDialog.Delete(bravo), model.state.value.dialog)

            model.deleteRemote(bravo)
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
