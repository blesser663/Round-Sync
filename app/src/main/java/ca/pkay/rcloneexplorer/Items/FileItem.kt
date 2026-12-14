package ca.pkay.rcloneexplorer.Items

import android.os.Parcel
import android.os.Parcelable
import android.text.format.DateUtils
import android.webkit.MimeTypeMap
import io.github.x0b.rfc3339parser.Rfc3339Parser
import io.github.x0b.rfc3339parser.Rfc3339Strict
import java.text.DateFormat
import java.text.ParseException
import java.util.Locale

class FileItem : Parcelable {

    var remote: RemoteItem? = null
        private set
    private var rawPath: String = ""
    var name: String = ""
        private set
    var mimeType: String = ""
        private set
    var size: Long = 0
        private set
    var humanReadableSize: String = ""
        private set
    var modTime: Long = 0
        private set
    var humanReadableModTime: String = ""
        private set
    var formattedModTime: String = ""
        private set
    var isDir: Boolean = false
        private set

    private var startAtRoot: Boolean = false

    constructor(
        remote: RemoteItem,
        path: String,
        name: String,
        size: Long,
        modTime: String,
        mimeType: String,
        isDir: Boolean,
        startAtRoot: Boolean
    ) {
        this.remote = remote
        this.rawPath = path
        this.name = name
        this.size = size
        this.humanReadableSize = sizeToHumanReadable(size)
        this.modTime = try {
            rfc3339Parser.parseCalendar(modTime).timeInMillis
        } catch (e: ParseException) {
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

    private fun sizeToHumanReadable(size: Long): String {
        val unit = 1000
        if (size < unit) return "$size B"
        val exp = (Math.log(size.toDouble()) / Math.log(unit.toDouble())).toInt()
        val pre = "kMGTPE"[exp - 1]
        return String.format(
            Locale.US,
            "%.1f %sB",
            size / Math.pow(unit.toDouble(), exp.toDouble()),
            pre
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

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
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
        private val rfc3339Parser: Rfc3339Parser = Rfc3339Strict()

        @JvmField
        val CREATOR: Parcelable.Creator<FileItem> = object : Parcelable.Creator<FileItem> {
            override fun createFromParcel(inParcel: Parcel): FileItem {
                return FileItem(inParcel)
            }

            override fun newArray(size: Int): Array<FileItem?> {
                return arrayOfNulls(size)
            }
        }

        @JvmStatic
        fun getMimeType(mimeType: String?, path: String): String? {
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
