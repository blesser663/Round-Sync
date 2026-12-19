package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.rclone.Provider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderListModelTest {
    private fun provider(
        name: String,
        description: String = "",
    ): Provider {
        val provider = Provider(name)
        provider.description = description
        return provider
    }

    @Test
    fun filterMatchesNameOrDescriptionAndSortsByName() {
        val providers =
            listOf(
                provider("drive", "Google Drive"),
                provider("box", "Cloud storage"),
                provider("s3", "Amazon S3 compatible storage"),
            )

        assertEquals(
            listOf("box", "drive", "s3"),
            filterProviders(providers, "").map { it.name },
        )
        assertEquals(
            listOf("drive"),
            filterProviders(providers, "GOOGLE").map { it.name },
        )
        assertEquals(
            listOf("s3"),
            filterProviders(providers, "amazon").map { it.name },
        )
        assertEquals(
            listOf("box", "s3"),
            filterProviders(providers, "storage").map { it.name },
        )
    }

    @Test
    fun blankQueryIsTreatedAsNoFilter() {
        val providers = listOf(provider("drive"), provider("box"))
        assertEquals(listOf("box", "drive"), filterProviders(providers, "   ").map { it.name })
    }

    @Test
    fun initialSelectionUsesCaseInsensitivePreselectionMatch() {
        val drive = provider("drive")
        val googlePhotos = provider("google photos")
        val providers = listOf(drive, googlePhotos)

        val state = initialProviderListState(providers, "Google Photos")
        assertEquals("google photos", state.selectedProvider?.name)
        assertTrue(state.canContinue)
        assertEquals("Google Photos", state.selectedProvider?.getNameCapitalized())
    }

    @Test
    fun noPreselectionOrUnknownPreselectionLeavesNothingSelected() {
        val providers = listOf(provider("drive"))

        val noPreselection = initialProviderListState(providers, null)
        assertNull(noPreselection.selectedProvider)
        assertFalse(noPreselection.canContinue)

        val unknownPreselection = initialProviderListState(providers, "unknown")
        assertNull(unknownPreselection.selectedProvider)
        assertFalse(unknownPreselection.canContinue)
    }

    @Test
    fun queryFilteringKeepsExistingSelection() {
        val drive = provider("drive")
        val state =
            initialProviderListState(listOf(drive, provider("box")), null)
                .copy(selectedProvider = drive)
                .copy(query = "box")

        assertEquals(listOf("box"), state.filteredProviders.map { it.name })
        assertEquals("drive", state.selectedProvider?.name)
        assertTrue(state.canContinue)
    }

    @Test
    fun loadingStateHidesEmptyResultsAndContinueAction() {
        val drive = provider("drive")
        val loading = ProviderListUiState(isLoading = true, selectedProvider = drive)

        assertTrue(loading.isLoading)
        assertFalse(loading.canContinue)
        assertFalse(initialProviderListState(listOf(drive), null).isLoading)
    }

    @Test
    fun iconMappingPreservesKnownProvidersAndFallsBackToCloud() {
        val expected =
            mapOf(
                "box" to R.drawable.ic_box,
                "b2" to R.drawable.ic_backblaze_b2_black,
                "s3" to R.drawable.ic_amazon,
                "dropbox" to R.drawable.ic_dropbox,
                "pcloud" to R.drawable.ic_pcloud,
                "sftp" to R.drawable.ic_terminal,
                "yandex" to R.drawable.ic_yandex_mono,
                "webdav" to R.drawable.ic_webdav,
                "onedrive" to R.drawable.ic_onedrive,
                "alias" to R.drawable.ic_rclone_logo,
                "crypt" to R.drawable.ic_lock_black,
                "azureblob" to R.drawable.ic_azure_storage_blob_logo,
                "cache" to R.drawable.ic_rclone_logo,
                "local" to R.drawable.ic_tablet_cellphone,
                "drive" to R.drawable.ic_google_drive,
                "google photos" to R.drawable.ic_google_photos,
                "union" to R.drawable.ic_union_24dp,
                "mega" to R.drawable.ic_mega_logo_black,
            )
        expected.forEach { (name, icon) ->
            assertEquals(icon, providerIconRes(name))
        }
        assertEquals(R.drawable.ic_cloud, providerIconRes("unknown"))
    }
}
