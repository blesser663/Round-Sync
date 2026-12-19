package ca.pkay.rcloneexplorer.Items

import android.os.Parcel
import android.os.Parcelable
import android.text.format.DateUtils
import android.webkit.MimeTypeMap
import ca.pkay.rcloneexplorer.feature.explorer.ExplorerItem
import java.text.DateFormat
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale

class FileItem :
    Parcelable,
    ExplorerItem {
    var remote: RemoteItem? = null
        private set
    private var rawPath: String = ""
    override var name: String = ""
        private set
    var mimeType: String = ""
        private set
    override var size: Long = 0
        private set
    override var isDir: Boolean = false
        private set

    private var startAtRoot: Boolean = false
    private var rawModTimeText: String? = null

    @Volatile
    private var cachedModTime: Long = UNINITIALIZED_MOD_TIME

    @Volatile
    private var cachedHumanReadableSize: String? = null

    @Volatile
    private var cachedHumanReadableModTime: String? = null

    @Volatile
    private var cachedFormattedModTime: String? = null

    @Volatile
    private var cachedPath: String? = null

    @Volatile
    private var cachedListKey: String? = null

    private var cachedIdentityHash: Int = 0

    override var modTime: Long
        get() {
            val cached = cachedModTime
            if (cached != UNINITIALIZED_MOD_TIME) return cached
            val parsed = parseModTime(rawModTimeText.orEmpty())
            cachedModTime = parsed
            return parsed
        }
        private set(value) {
            cachedModTime = value
        }

    var humanReadableSize: String
        get() =
            cachedHumanReadableSize ?: sizeToHumanReadable(size).also {
                cachedHumanReadableSize = it
            }
        private set(value) {
            cachedHumanReadableSize = value
        }

    var humanReadableModTime: String
        get() =
            cachedHumanReadableModTime ?: modTimeToHumanReadable(modTime).also {
                cachedHumanReadableModTime = it
            }
        private set(value) {
            cachedHumanReadableModTime = value
        }

    var formattedModTime: String
        get() =
            cachedFormattedModTime ?: formatModTime(modTime).also {
                cachedFormattedModTime = it
            }
        private set(value) {
            cachedFormattedModTime = value
        }

    /** Raw rclone mod-time string before it is parsed into [modTime]. */
    internal val rawModTime: String?
        get() = rawModTimeText

    /** Stable list identity used for LazyColumn keys; the exact legacy key format is preserved. */
    internal val listKey: String
        get() =
            cachedListKey ?: "${remote?.name}:${path.trimEnd('/')}".also {
                cachedListKey = it
            }

    @Suppress("LongParameterList")
    constructor(
        remote: RemoteItem,
        path: String,
        name: String,
        size: Long,
        modTime: String,
        mimeType: String,
        isDir: Boolean,
        startAtRoot: Boolean,
    ) {
        this.remote = remote
        this.rawPath = path
        this.name = name
        this.size = size
        this.rawModTimeText = modTime
        this.mimeType = getMimeType(mimeType, path) ?: mimeType
        this.isDir = isDir
        this.startAtRoot = startAtRoot
    }

    private constructor(inParcel: Parcel) {
        remote = inParcel.readParcelable(RemoteItem::class.java.classLoader)
        rawPath = inParcel.readString()!!
        name = inParcel.readString()!!
        size = inParcel.readLong()
        cachedHumanReadableSize = inParcel.readString()!!
        cachedModTime = inParcel.readLong()
        cachedHumanReadableModTime = inParcel.readString()!!
        cachedFormattedModTime = inParcel.readString()!!
        mimeType = inParcel.readString()!!
        isDir = inParcel.readByte() != 0.toByte()
        startAtRoot = inParcel.readByte() != 0.toByte()
    }

    val path: String
        get() =
            cachedPath ?: run {
                val computed = if (startAtRoot && !rawPath.startsWith("/")) "/" + rawPath else rawPath
                cachedPath = computed
                computed
            }

    /** Explicit root mode carried by the listing that produced this item. */
    val rootMode: Boolean
        get() = startAtRoot

    private fun parseModTime(modTime: String): Long =
        try {
            OffsetDateTime.parse(modTime).toInstant().toEpochMilli()
        } catch (e: DateTimeParseException) {
            -1
        }

    private fun sizeToHumanReadable(size: Long): String {
        val unit = 1000
        if (size < unit) return "$size B"
        val exp = (Math.log(size.toDouble()) / Math.log(unit.toDouble())).toInt()
        val pre = "kMGTPE"[exp - 1]
        return String.format(
            Locale.US,
            "%.1f %sB",
            size / Math.pow(unit.toDouble(), exp.toDouble()),
            pre,
        )
    }

    private fun modTimeToHumanReadable(modTime: Long): String {
        val now = System.currentTimeMillis()
        if (1 > modTime) {
            // mod time is invalid, don't show it
            return ""
        }

        var humanReadable: CharSequence =
            DateUtils.getRelativeTimeSpanString(modTime, now, DateUtils.MINUTE_IN_MILLIS)
        if (humanReadable.toString().startsWith("In") || humanReadable.toString().startsWith("0")) {
            humanReadable = "Now"
        }
        return humanReadable.toString()
    }

    private fun formatModTime(modTime: Long): String = DateFormat.getDateTimeInstance().format(modTime)

    override fun equals(obj: Any?): Boolean {
        if (obj !is FileItem) {
            return false
        }
        return obj.remote == this.remote &&
            obj.path == this.path &&
            obj.name == this.name
    }

    override fun hashCode(): Int {
        val cached = cachedIdentityHash
        if (cached != 0) return cached
        val computed =
            31 * (31 * (31 + (remote?.hashCode() ?: 0)) + path.hashCode()) + name.hashCode()
        if (computed != 0) {
            cachedIdentityHash = computed
        }
        return computed
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(
        dest: Parcel,
        flags: Int,
    ) {
        dest.writeParcelable(remote, 0)
        dest.writeString(rawPath)
        dest.writeString(name)
        dest.writeLong(size)
        dest.writeString(humanReadableSize)
        dest.writeLong(modTime)
        dest.writeString(humanReadableModTime)
        dest.writeString(formattedModTime)
        dest.writeString(mimeType)
        dest.writeByte((if (isDir) 1 else 0).toByte())
        dest.writeByte((if (startAtRoot) 1 else 0).toByte())
    }

    companion object {
        private const val UNINITIALIZED_MOD_TIME = Long.MIN_VALUE

        @JvmField
        val CREATOR: Parcelable.Creator<FileItem> =
            object : Parcelable.Creator<FileItem> {
                override fun createFromParcel(inParcel: Parcel): FileItem = FileItem(inParcel)

                override fun newArray(size: Int): Array<FileItem?> = arrayOfNulls(size)
            }

        @JvmStatic
        fun getMimeType(
            mimeType: String?,
            path: String,
        ): String? {
            var result = mimeType
            if ("application/octet-stream" == result) {
                var extension = MimeTypeMap.getFileExtensionFromUrl(path)
                if ((extension == null || "" == extension) && path.lastIndexOf('.') < path.length + 1) {
                    extension = path.substring(path.lastIndexOf('.') + 1)
                }
                if (extension != null) {
                    val mimeQueryResult: String? =
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                    if (null != mimeQueryResult) {
                        result = mimeQueryResult
                    }
                }
            }
            return result
        }
    }
}
