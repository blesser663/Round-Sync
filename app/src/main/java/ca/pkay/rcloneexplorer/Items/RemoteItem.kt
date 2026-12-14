package ca.pkay.rcloneexplorer.Items

import android.content.Context
import android.os.Parcel
import android.os.Parcelable
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import io.github.x0b.safdav.file.SafConstants
import java.util.HashSet
import java.util.Locale
import java.util.Objects

class RemoteItem : Comparable<RemoteItem>, Parcelable {

    var name: String = ""
        private set

    @Deprecated("Deprecated in Java")
    var type: Int = 0
        private set

    var typeReadable: String = ""
        private set

    private var crypt = false
    private var alias = false
    private var pathAlias = false
    private var cache = false
    private var pinned = false
    private var drawerPinned = false
    private var displayNameRaw: String? = null

    val isCrypt: Boolean
        get() = crypt

    val isAlias: Boolean
        get() = alias

    /**
     * If the remote is an alias to a local path like /storage/c0ffe.
     */
    val isPathAlias: Boolean
        get() = pathAlias

    val isCache: Boolean
        get() = cache

    val isPinned: Boolean
        get() = pinned

    val isDrawerPinned: Boolean
        get() = drawerPinned

    var displayName: String
        get() = displayNameRaw ?: name
        set(value) {
            displayNameRaw = value
        }

    constructor(name: String, type: String) {
        this.name = name
        this.typeReadable = type
        this.type = getTypeFromString(type)
    }

    @Deprecated("Deprecated in Java")
    constructor(name: String, type: Int, typeReadable: String) {
        this.name = name
        this.typeReadable = typeReadable
        this.type = type
    }

    private constructor(parcel: Parcel) {
        name = parcel.readString()!!
        displayNameRaw = parcel.readString()
        type = parcel.readInt()
        typeReadable = parcel.readString()!!
        crypt = parcel.readByte() != 0.toByte()
        alias = parcel.readByte() != 0.toByte()
        cache = parcel.readByte() != 0.toByte()
        pinned = parcel.readByte() != 0.toByte()
        drawerPinned = parcel.readByte() != 0.toByte()
        pathAlias = parcel.readByte() != 0.toByte()
    }

    fun hasTrashCan(): Boolean {
        return when (type) {
            GOOGLE_DRIVE, PCLOUD, YANDEX -> true
            else -> false
        }
    }

    fun isDirectoryModifiedTimeSupported(): Boolean {
        return when (type) {
            DROPBOX, B2, GOOGLE_PHOTOS -> false
            else -> true
        }
    }

    fun isOAuth(): Boolean {
        return when (type) {
            PCLOUD, PREMIUMIZEME, BOX, PUTIO, SHAREFILE, ONEDRIVE, YANDEX,
            AMAZON_DRIVE, GOOGLE_PHOTOS, GOOGLE_DRIVE, GOOGLE_CLOUD_STORAGE,
            DROPBOX, JOTTACLOUD, MAILRU -> true
            else -> false
        }
    }

    fun hasLinkSupport(): Boolean {
        if (isRemoteType(CRYPT, LOCAL, SAFW) || isPathAlias) {
            return false
        }
        return true
    }

    // TODO: check callers once destination sync is added
    fun hasSyncSupport(): Boolean {
        if (isRemoteType(LOCAL, SAFW) || isPathAlias) {
            return false
        }
        return true
    }

    fun setType(type: String) {
        this.typeReadable = type
        this.type = getTypeFromString(type)
    }

    fun setIsCrypt(isCrypt: Boolean): RemoteItem {
        this.crypt = isCrypt
        return this
    }

    fun setIsAlias(isAlias: Boolean): RemoteItem {
        this.alias = isAlias
        return this
    }

    fun setIsPathAlias(pathAlias: Boolean) {
        this.pathAlias = pathAlias
    }

    fun setIsCache(isCache: Boolean): RemoteItem {
        this.cache = isCache
        return this
    }

    fun pin(isPinned: Boolean): RemoteItem {
        this.pinned = isPinned
        return this
    }

    fun setDrawerPinned(isPinned: Boolean): RemoteItem {
        this.drawerPinned = isPinned
        return this
    }

    @Deprecated("Deprecated in Java")
    fun isRemoteType(vararg remotes: Int): Boolean {
        var isSameType = false

        for (remote in remotes) {
            if (this.type == remote) {
                isSameType = true
            }
        }
        return isSameType
    }

    @Deprecated("Deprecated in Java")
    private fun getTypeFromString(type: String): Int {
        return when (type) {
            SafConstants.SAF_REMOTE_NAME -> SAFW
            "alias" -> ALIAS
            "amazon cloud drive" -> AMAZON_DRIVE
            "azureblob" -> AZUREBLOB
            "b2" -> B2
            "box" -> BOX
            "cache" -> CACHE
            "chunker" -> CHUNKER
            "crypt" -> CRYPT
            "dropbox" -> DROPBOX
            "drive" -> GOOGLE_DRIVE
            "fichier" -> FICHIER
            "ftp" -> FTP
            "google cloud storage" -> GOOGLE_CLOUD_STORAGE
            "google photos" -> GOOGLE_PHOTOS
            "http" -> HTTP
            "swift" -> SWIFT
            "jottacloud" -> JOTTACLOUD
            "koofr" -> KOOFR
            "local" -> LOCAL
            "mega" -> MEGA
            "onedrive" -> ONEDRIVE
            "opendrive" -> OPENDRIVE
            "pcloud" -> PCLOUD
            "qingstor" -> QINGSTOR
            "s3" -> S3
            "sftp" -> SFTP
            "union" -> UNION
            "webdav" -> WEBDAV
            "yandex" -> YANDEX
            "sharefile" -> SHAREFILE
            "mailru" -> MAILRU
            "putio" -> PUTIO
            "premiumizeme" -> PREMIUMIZEME
            else -> -1
        }
    }

    fun getRemoteIcon(): Int {
        return getRemoteIcon(type)
    }

    fun getRemoteIcon(type: Int): Int {
        if (isCrypt) {
            return R.drawable.ic_lock_black
        } else {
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
    }

    override fun compareTo(remoteItem: RemoteItem): Int {
        if (this.isPinned && !remoteItem.isPinned) {
            return -1
        } else if (!this.isPinned && remoteItem.isPinned) {
            return 1
        }
        val thisName = displayName
        val otherName = remoteItem.displayName
        return thisName.toLowerCase(Locale.getDefault())
            .compareTo(otherName.toLowerCase(Locale.getDefault()))
    }

    override fun equals(obj: Any?): Boolean {
        return obj is RemoteItem && obj.name == this.name && obj.type == this.type
    }

    override fun hashCode(): Int {
        return Objects.hash(name, type)
    }

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(name)
        dest.writeString(displayNameRaw)
        dest.writeInt(type)
        dest.writeString(typeReadable)
        dest.writeByte((if (crypt) 1 else 0).toByte())
        dest.writeByte((if (alias) 1 else 0).toByte())
        dest.writeByte((if (cache) 1 else 0).toByte())
        dest.writeByte((if (isPinned) 1 else 0).toByte())
        dest.writeByte((if (drawerPinned) 1 else 0).toByte())
        dest.writeByte((if (pathAlias) 1 else 0).toByte())
    }

    companion object {
        /**
         * A remote of type SAFW, a virtual WebDAV remote made backed by Storage
         * Access Framework (SAF).
         */
        const val SAFW = -10

        // All recognized remote types. Must correspond to the numbering when
        // running rclone config (for remotes that can only be configured
        // interactively).
        // Updated to: rclone 1.50.2
        const val FICHIER = 1
        const val ALIAS = 2
        const val AMAZON_DRIVE = 3
        const val S3 = 4
        const val B2 = 5
        const val BOX = 6
        const val CACHE = 7
        const val SHAREFILE = 8
        const val DROPBOX = 9
        const val CRYPT = 10
        const val FTP = 11
        const val GOOGLE_CLOUD_STORAGE = 12
        const val GOOGLE_DRIVE = 13
        const val GOOGLE_PHOTOS = 14
        const val JOTTACLOUD = 16
        const val KOOFR = 17
        const val LOCAL = 18
        const val MAILRU = 19
        const val MEGA = 20
        const val AZUREBLOB = 21
        const val ONEDRIVE = 22
        const val OPENDRIVE = 23
        const val SWIFT = 24
        const val PCLOUD = 25
        const val PUTIO = 26
        const val QINGSTOR = 27
        const val SFTP = 28
        const val CHUNKER = 29
        const val UNION = 30
        const val WEBDAV = 31
        const val YANDEX = 32
        const val HTTP = 33
        const val PREMIUMIZEME = 34

        @JvmField
        val CREATOR: Parcelable.Creator<RemoteItem> = object : Parcelable.Creator<RemoteItem> {
            override fun createFromParcel(parcel: Parcel): RemoteItem {
                return RemoteItem(parcel)
            }

            override fun newArray(size: Int): Array<RemoteItem?> {
                return arrayOfNulls(size)
            }
        }

        @JvmStatic
        fun prepareDisplay(context: Context, items: List<RemoteItem>): List<RemoteItem> {
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            val renamedRemotes: Set<String> = pref.getStringSet(
                context.getString(R.string.pref_key_renamed_remotes), HashSet()
            ) ?: HashSet()
            for (item in items) {
                if (renamedRemotes.contains(item.name)) {
                    val displayName = pref.getString(
                        context.getString(R.string.pref_key_renamed_remote_prefix, item.name), item.name
                    )
                    item.displayName = displayName ?: item.name
                }
            }
            return items
        }
    }
}
