package ca.pkay.rcloneexplorer.rclone

import android.os.Build
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessRequest
import ca.pkay.rcloneexplorer.util.FLog
import java.io.File
import java.io.IOException
import java.util.ArrayList
import java.util.Locale

internal sealed interface DirectListingResult {
    class Listed(
        val items: List<FileItem>,
    ) : DirectListingResult

    data object Fallback : DirectListingResult

    data object Cancelled : DirectListingResult
}

/**
 * Lists plain local path aliases directly from the filesystem without spawning rclone.
 * Any unusual alias target, path shape, entry type, extension or unreadable entry falls back
 * to rclone so metadata stays identical to the local backend.
 */
@Suppress("ReturnCount")
internal class DirectLocalAliasLister(
    private val configFilePath: () -> String,
) {
    fun list(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        request: ProcessRequest,
    ): DirectListingResult {
        if (!remote.isPathAlias || remote.isCrypt || remote.isCache) return DirectListingResult.Fallback
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return DirectListingResult.Fallback
        val listingPath = path ?: return DirectListingResult.Fallback
        val aliasRoot = resolveLocalPathAliasTarget(remote.name) ?: return DirectListingResult.Fallback
        val relativePath =
            directListingRelativePath(remote.name, listingPath, startAtRoot)
                ?: return DirectListingResult.Fallback
        val directory = if (relativePath.isEmpty()) aliasRoot else File(aliasRoot, relativePath)
        request.checkActive()
        if (!DirectLocalListing.isPlainDirectory(directory)) return DirectListingResult.Fallback
        val children =
            listDirectChildren(directory, remote.name) ?: return DirectListingResult.Fallback
        val entries = ArrayList<FileItem>(children.size)
        val filePathPrefix = if (listingPath == "//${remote.name}") "" else "$listingPath/"
        for (child in children) {
            request.checkActive()
            val entry = DirectLocalListing.readEntry(child) ?: return DirectListingResult.Fallback
            entries.add(
                FileItem(
                    remote,
                    filePathPrefix + entry.name,
                    entry.name,
                    entry.size,
                    entry.modTime,
                    entry.mimeType,
                    entry.isDirectory,
                    startAtRoot,
                ),
            )
        }
        entries.sortBy { it.name }
        return DirectListingResult.Listed(entries)
    }

    private fun listDirectChildren(
        directory: File,
        remoteName: String,
    ): Array<File>? =
        try {
            directory.listFiles()
        } catch (e: SecurityException) {
            FLog.d(TAG, "Direct local listing unavailable for '$remoteName'", e)
            null
        }

    private fun resolveLocalPathAliasTarget(remoteName: String): File? =
        readAliasConfigText()
            ?.let { AliasConfigParser.resolveAliasTarget(it, remoteName) }
            ?.let { validateAliasRemotePath(it) }

    private fun readAliasConfigText(): String? {
        val configFile = File(configFilePath())
        return try {
            if (!configFile.isFile || configFile.length() !in 1..MAX_DIRECT_ALIAS_CONFIG_BYTES) {
                null
            } else {
                configFile.readText()
            }
        } catch (e: IOException) {
            FLog.d(TAG, "Direct local listing: unable to read rclone config", e)
            null
        } catch (e: SecurityException) {
            FLog.d(TAG, "Direct local listing: unable to access rclone config", e)
            null
        }
    }

    private fun validateAliasRemotePath(remotePath: String): File? {
        if (!isSimpleAbsolutePath(remotePath) || remotePath.contains('\u0000')) return null
        val normalizedPath = if (remotePath.length > 1) remotePath.trimEnd('/') else remotePath
        return if (normalizedPath.isEmpty()) null else File(normalizedPath)
    }

    private fun isSimpleAbsolutePath(remotePath: String): Boolean =
        remotePath.startsWith("/") && !remotePath.startsWith("//") && !remotePath.contains(':')

    private fun directListingRelativePath(
        remoteName: String,
        path: String,
        startAtRoot: Boolean,
    ): String? {
        val relative =
            when {
                path.isEmpty() || path == "//$remoteName" -> ""
                startAtRoot -> path.trimStart('/')
                else -> path
            }
        return when {
            relative.isEmpty() -> ""
            isSafeRelativePath(relative) -> relative
            else -> null
        }
    }

    private fun isSafeRelativePath(relative: String): Boolean =
        !relative.startsWith("/") &&
            !relative.endsWith("/") &&
            relative.split('/').all(::isSafeRelativeSegment)

    private fun isSafeRelativeSegment(segment: String): Boolean =
        when {
            segment.isEmpty() -> false
            segment == "." || segment == ".." -> false
            segment.contains('\u0000') -> false
            else -> true
        }

    private companion object {
        const val TAG = "RcloneFileSystem"
        const val MAX_DIRECT_ALIAS_CONFIG_BYTES = 1024L * 1024L
    }
}

private data class DirectListingEntry(
    val name: String,
    val size: Long,
    val modTime: String,
    val mimeType: String,
    val isDirectory: Boolean,
)

/** API 26+ filesystem attribute access kept out of the older-API verification path. */
@RequiresApi(Build.VERSION_CODES.O)
private object DirectLocalListing {
    fun isPlainDirectory(directory: File): Boolean {
        val attributes = readAttributes(directory) ?: return false
        return !attributes.isSymbolicLink && attributes.isDirectory
    }

    fun readEntry(child: File): DirectListingEntry? =
        readAttributes(child)
            ?.takeIf(::isListable)
            ?.let { attributes ->
                entryMimeType(attributes, child.name)?.let { mimeType ->
                    DirectListingEntry(
                        name = child.name,
                        size = attributes.size(),
                        modTime = attributes.lastModifiedTime().toInstant().toString(),
                        mimeType = mimeType,
                        isDirectory = attributes.isDirectory,
                    )
                }
            }

    fun mimeType(name: String): String? {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return OCTET_STREAM_MIME_TYPE
        val extension = name.substring(dot + 1).lowercase(Locale.US)
        return directLocalMimeTypes[extension]
    }

    private fun isListable(attributes: java.nio.file.attribute.BasicFileAttributes): Boolean =
        !attributes.isSymbolicLink && (attributes.isDirectory || attributes.isRegularFile)

    private fun entryMimeType(
        attributes: java.nio.file.attribute.BasicFileAttributes,
        name: String,
    ): String? = if (attributes.isDirectory) DIRECTORY_MIME_TYPE else mimeType(name)

    private fun readAttributes(file: File): java.nio.file.attribute.BasicFileAttributes? =
        try {
            java.nio.file.Files.readAttributes(
                file.toPath(),
                java.nio.file.attribute.BasicFileAttributes::class.java,
                java.nio.file.LinkOption.NOFOLLOW_LINKS,
            )
        } catch (e: IOException) {
            FLog.d(TAG, "Direct local listing skipped: unable to read attributes", e)
            null
        } catch (e: SecurityException) {
            FLog.d(TAG, "Direct local listing skipped: unable to access attributes", e)
            null
        } catch (e: UnsupportedOperationException) {
            FLog.d(TAG, "Direct local listing skipped: attributes unsupported", e)
            null
        }
}

private const val TAG = "RcloneFileSystem"

// Matches the extension metadata rclone's local backend reports, including the charset suffix
// and octet-stream results. Unknown extensions fall back to rclone so metadata cannot drift.
private val directLocalMimeTypes: Map<String, String> =
    mapOf(
        "3gp" to "application/octet-stream",
        "7z" to "application/octet-stream",
        "aac" to "application/octet-stream",
        "avi" to "video/x-msvideo",
        "avif" to "image/avif",
        "bmp" to "image/bmp",
        "bz2" to "application/octet-stream",
        "css" to "text/css; charset=utf-8",
        "csv" to "text/csv; charset=utf-8",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "epub" to "application/epub+zip",
        "flac" to "audio/flac",
        "gif" to "image/gif",
        "gz" to "application/octet-stream",
        "heic" to "application/octet-stream",
        "heif" to "application/octet-stream",
        "htm" to "text/html; charset=utf-8",
        "html" to "text/html; charset=utf-8",
        "ico" to "application/octet-stream",
        "jpeg" to "image/jpeg",
        "jpg" to "image/jpeg",
        "js" to "text/javascript; charset=utf-8",
        "json" to "application/json",
        "m4a" to "audio/mpeg",
        "m4v" to "application/octet-stream",
        "md" to "text/markdown; charset=utf-8",
        "mid" to "application/octet-stream",
        "midi" to "application/octet-stream",
        "mjs" to "text/javascript; charset=utf-8",
        "mkv" to "video/x-matroska",
        "mov" to "video/quicktime",
        "mp3" to "audio/mpeg",
        "mp4" to "video/mp4",
        "mpeg" to "video/mpeg",
        "mpg" to "video/mpeg",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odt" to "application/vnd.oasis.opendocument.text",
        "oga" to "audio/ogg",
        "ogg" to "audio/ogg",
        "opus" to "audio/ogg",
        "pdf" to "application/pdf",
        "png" to "image/png",
        "ppt" to "application/octet-stream",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "rar" to "application/octet-stream",
        "rtf" to "application/rtf",
        "svg" to "image/svg+xml",
        "tar" to "application/octet-stream",
        "tif" to "image/tiff",
        "tiff" to "image/tiff",
        "ts" to "video/MP2T",
        "txt" to "text/plain; charset=utf-8",
        "wasm" to "application/wasm",
        "wav" to "audio/x-wav",
        "webm" to "video/webm",
        "webp" to "image/webp",
        "wma" to "application/octet-stream",
        "wmv" to "application/octet-stream",
        "xhtml" to "application/octet-stream",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "xml" to "text/xml; charset=utf-8",
        "xz" to "application/octet-stream",
        "yaml" to "application/octet-stream",
        "yml" to "application/octet-stream",
        "zip" to "application/zip",
    )

private const val DIRECTORY_MIME_TYPE = "inode/directory"
private const val OCTET_STREAM_MIME_TYPE = "application/octet-stream"
