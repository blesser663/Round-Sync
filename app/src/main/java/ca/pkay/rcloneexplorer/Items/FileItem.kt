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
import java.util.Objects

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
    var humanReadableSize: String = ""
        private set
    override var modTime: Long = 0
        private set
    var humanReadableModTime: String = ""
        private set
    var formattedModTime: String = ""
        private set
    override var isDir: Boolean = false
        private set

    private var startAtRoot: Boolean = false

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
        this.humanReadableSize = sizeToHumanReadable(size)
        this.modTime =
            try {
                OffsetDateTime.parse(modTime).toInstant().toEpochMilli()
            } catch (e: DateTimeParseException) {
                -1
            }
        this.humanReadableModTime = modTimeToHumanReadable(this.modTime)
        this.formattedModTime = modTimeToFormattedTime(this.modTime)
        this.mimeType = getMimeType(mimeType, path) ?: mimeType
        this.isDir = isDir
        this.startAtRoot = startAtRoot
    }

    protected constructor(inParcel: Parcel) {
        remote = inParcel.readParcelable(RemoteItem::class.java.classLoader)
        rawPath = inParcel.readString()!!
        name = inParcel.readString()!!
        size = inParcel.readLong()
        humanReadableSize = inParcel.readString()!!
        modTime = inParcel.readLong()
        humanReadableModTime = inParcel.readString()!!
        formattedModTime = inParcel.readString()!!
        mimeType = inParcel.readString()!!
        isDir = inParcel.readByte() != 0.toByte()
        startAtRoot = inParcel.readByte() != 0.toByte()
    }

    val path: String
        get() {
            if (startAtRoot && !rawPath.startsWith("/")) {
                return "/" + rawPath
            }
            return rawPath
        }

    /** Explicit root mode carried by the listing that produced this item. */
    val rootMode: Boolean
        get() = startAtRoot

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

    private fun modTimeToFormattedTime(modTime: Long): String {
        formattedModTime = DateFormat.getDateTimeInstance().format(modTime)
        return formattedModTime
    }

    override fun equals(obj: Any?): Boolean {
        if (obj !is FileItem) {
            return false
        }
        return obj.remote == this.remote &&
            obj.path == this.path &&
            obj.name == this.name
    }

    override fun hashCode(): Int = Objects.hash(remote, path, name)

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
