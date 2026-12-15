package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.rclone.Provider

internal data class ProviderListUiState(
    val providers: List<Provider> = emptyList(),
    val query: String = "",
    val selectedProvider: Provider? = null,
) {
    val filteredProviders: List<Provider>
        get() = filterProviders(providers, query)

    val canContinue: Boolean
        get() = selectedProvider != null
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

internal fun providerIconRes(providerName: String): Int =
    when (providerName) {
        "box" -> R.drawable.ic_box
        "b2" -> R.drawable.ic_backblaze_b2_black
        "s3" -> R.drawable.ic_amazon
        "dropbox" -> R.drawable.ic_dropbox
        "pcloud" -> R.drawable.ic_pcloud
        "sftp" -> R.drawable.ic_terminal
        "yandex" -> R.drawable.ic_yandex_mono
        "webdav" -> R.drawable.ic_webdav
        "onedrive" -> R.drawable.ic_onedrive
        "alias" -> R.drawable.ic_rclone_logo
        "crypt" -> R.drawable.ic_lock_black
        "azureblob" -> R.drawable.ic_azure_storage_blob_logo
        "cache" -> R.drawable.ic_rclone_logo
        "local" -> R.drawable.ic_tablet_cellphone
        "drive" -> R.drawable.ic_google_drive
        "google photos" -> R.drawable.ic_google_photos
        "union" -> R.drawable.ic_union_24dp
        "mega" -> R.drawable.ic_mega_logo_black
        else -> R.drawable.ic_cloud
    }
