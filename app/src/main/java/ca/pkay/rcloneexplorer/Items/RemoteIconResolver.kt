package ca.pkay.rcloneexplorer.Items

import ca.pkay.rcloneexplorer.R

/** Resolves the provider icon without allocating a [RemoteItem] for list rows. */
internal fun remoteIconRes(
    type: Int,
    isCrypt: Boolean = false,
): Int {
    if (isCrypt) {
        return R.drawable.ic_lock_black
    }
    return when (type) {
        RemoteItem.SAFW -> R.drawable.ic_tablet_cellphone
        RemoteItem.AMAZON_DRIVE -> R.drawable.ic_amazon
        RemoteItem.AZUREBLOB -> R.drawable.ic_azure_storage_blob_logo
        RemoteItem.B2 -> R.drawable.ic_backblaze_b2_black
        RemoteItem.GOOGLE_DRIVE -> R.drawable.ic_google_drive
        RemoteItem.DROPBOX -> R.drawable.ic_dropbox
        RemoteItem.GOOGLE_CLOUD_STORAGE -> R.drawable.ic_google
        RemoteItem.GOOGLE_PHOTOS -> R.drawable.ic_google_photos
        RemoteItem.KOOFR -> R.drawable.ic_koofr
        RemoteItem.MEGA -> R.drawable.ic_mega_logo_black
        RemoteItem.ONEDRIVE -> R.drawable.ic_onedrive
        RemoteItem.OPENDRIVE -> R.drawable.ic_open_drive
        RemoteItem.S3 -> R.drawable.ic_amazon
        RemoteItem.BOX -> R.drawable.ic_box
        RemoteItem.SFTP -> R.drawable.ic_terminal
        RemoteItem.LOCAL -> R.drawable.ic_tablet_cellphone
        RemoteItem.PCLOUD -> R.drawable.ic_pcloud
        RemoteItem.UNION -> R.drawable.ic_union_24dp
        RemoteItem.WEBDAV -> R.drawable.ic_webdav
        RemoteItem.YANDEX -> R.drawable.ic_yandex_mono
        else -> R.drawable.ic_cloud
    }
}
