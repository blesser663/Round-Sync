@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Items

import ca.pkay.rcloneexplorer.R

private val remoteIconByType: Map<Int, Int> =
    mapOf(
        RemoteItem.SAFW to R.drawable.ic_tablet_cellphone,
        RemoteItem.AMAZON_DRIVE to R.drawable.ic_amazon,
        RemoteItem.AZUREBLOB to R.drawable.ic_azure_storage_blob_logo,
        RemoteItem.B2 to R.drawable.ic_backblaze_b2_black,
        RemoteItem.GOOGLE_DRIVE to R.drawable.ic_google_drive,
        RemoteItem.DROPBOX to R.drawable.ic_dropbox,
        RemoteItem.GOOGLE_CLOUD_STORAGE to R.drawable.ic_google,
        RemoteItem.GOOGLE_PHOTOS to R.drawable.ic_google_photos,
        RemoteItem.KOOFR to R.drawable.ic_koofr,
        RemoteItem.MEGA to R.drawable.ic_mega_logo_black,
        RemoteItem.ONEDRIVE to R.drawable.ic_onedrive,
        RemoteItem.OPENDRIVE to R.drawable.ic_open_drive,
        RemoteItem.S3 to R.drawable.ic_amazon,
        RemoteItem.BOX to R.drawable.ic_box,
        RemoteItem.SFTP to R.drawable.ic_terminal,
        RemoteItem.LOCAL to R.drawable.ic_tablet_cellphone,
        RemoteItem.PCLOUD to R.drawable.ic_pcloud,
        RemoteItem.UNION to R.drawable.ic_union_24dp,
        RemoteItem.WEBDAV to R.drawable.ic_webdav,
        RemoteItem.YANDEX to R.drawable.ic_yandex_mono,
    )

/** Resolves the provider icon without allocating a [RemoteItem] for list rows. */
internal fun remoteIconRes(
    type: Int,
    isCrypt: Boolean = false,
): Int =
    when {
        isCrypt -> R.drawable.ic_lock_black
        else -> remoteIconByType[type] ?: R.drawable.ic_cloud
    }
