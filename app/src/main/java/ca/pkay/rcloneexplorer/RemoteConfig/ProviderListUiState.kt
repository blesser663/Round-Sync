package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.rclone.Provider

internal data class ProviderListUiState(
    val providers: List<Provider> = emptyList(),
    val query: String = "",
    val selectedProvider: Provider? = null,
    val isLoading: Boolean = false,
) {
    val filteredProviders: List<Provider>
        get() = filterProviders(providers, query)

    val canContinue: Boolean
        get() = !isLoading && selectedProvider != null
}

internal fun initialProviderListState(
    providers: List<Provider>,
    preselection: String?,
): ProviderListUiState {
    val selectedName = preselectedProviderName(providers, preselection)
    return ProviderListUiState(
        providers = providers,
        selectedProvider = providers.firstOrNull { it.name == selectedName },
    )
}

internal fun filterProviders(
    providers: List<Provider>,
    query: String,
): List<Provider> {
    val filtered =
        if (query.isNotBlank()) {
            providers.filter {
                it.name.contains(query, true) || it.description.contains(query, true)
            }
        } else {
            providers
        }
    return filtered.sortedWith(compareBy { it.name })
}

internal fun preselectedProviderName(
    providers: List<Provider>,
    preselection: String?,
): String? {
    if (preselection == null) {
        return null
    }
    val normalized = preselection.lowercase()
    return providers.firstOrNull { it.name == normalized }?.name
}

private val PROVIDER_ICONS =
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

internal fun providerIconRes(providerName: String): Int = PROVIDER_ICONS[providerName] ?: R.drawable.ic_cloud
