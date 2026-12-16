package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.util.FLog

/** Pure document-id transformations and URIs for the SAF provider. */
internal object DocumentIds {
    private const val TAG = "VirtualContentProvider"
    const val ROOT_ID = "rclone"
    const val ROOT_DOC_ID_VALUE = "$ROOT_ID/remotes"
    const val ROOT_DOC_PREFIX_VALUE = "$ROOT_DOC_ID_VALUE/"

    class DocumentIdException : RuntimeException()

    fun getRemoteName(documentId: String): String {
        val nameEnd = documentId.indexOf(':')
        var nameStart = documentId.lastIndexOf('/') + 1
        if (nameStart > nameEnd) {
            nameStart = 0
        }
        return documentId.substring(nameStart, nameEnd)
    }

    fun getRcloneFullPath(documentId: String): String {
        val remoteName = getRemoteName(documentId)
        var path = ""
        var pathStart = documentId.indexOf(':') + 1
        if (pathStart < documentId.length) {
            if ('/' == documentId[pathStart]) {
                pathStart++
            }
            path = documentId.substring(pathStart)
        }
        return "$remoteName:$path"
    }

    fun getChildName(documentId: String): String {
        var lastSlash = documentId.lastIndexOf('/')
        val endsWithSlash = documentId.length - 1 == lastSlash
        if (endsWithSlash) {
            lastSlash = documentId.lastIndexOf('/', lastSlash - 1)
        }
        val colon = documentId.indexOf(':')
        val firstSlash = documentId.indexOf('/', colon)

        if (lastSlash > colon) {
            if (!endsWithSlash) {
                return documentId.substring(lastSlash + 1)
            } else if (firstSlash > colon && firstSlash <= lastSlash) {
                return documentId.substring(lastSlash + 1, documentId.length - 1)
            } else {
                return documentId
            }
        }
        return if (documentId.length - 1 <= colon) {
            documentId
        } else {
            documentId.substring(colon + 1)
        }
    }

    fun getParent(documentId: String): String {
        var lastSlash = documentId.lastIndexOf('/')
        val endsWithSlash = documentId.length - 1 == lastSlash
        if (endsWithSlash) {
            lastSlash = documentId.lastIndexOf('/', lastSlash - 1)
        }
        val colon = documentId.indexOf(':')
        val firstSlash = documentId.indexOf('/', colon)

        if (lastSlash > colon) {
            if (!endsWithSlash) {
                return documentId.substring(0, lastSlash)
            } else if (firstSlash > colon && firstSlash <= lastSlash) {
                return documentId.substring(0, lastSlash)
            } else {
                return documentId
            }
        }
        return if (documentId.length - 1 <= colon) {
            documentId
        } else {
            documentId.substring(0, colon + 1)
        }
    }

    fun getTargetDocumentId(
        srcDocumentId: String,
        targetParentDocId: String,
    ): String {
        throwOnRootId(srcDocumentId)
        throwOnRootId(targetParentDocId)
        val childName = getChildName(srcDocumentId)
        return if ('/' == targetParentDocId[targetParentDocId.length - 1]) {
            targetParentDocId + childName
        } else {
            targetParentDocId + '/' + childName
        }
    }

    fun getTargetByChild(
        parentDocId: String,
        childName: String,
    ): String =
        if ('/' == parentDocId[parentDocId.length - 1]) {
            parentDocId + childName
        } else {
            parentDocId + '/' + childName
        }

    fun getRclonePath(documentId: String): String {
        var idx = documentId.indexOf(':')
        if ('/' == documentId[idx + 1]) {
            idx++
        }
        return documentId.substring(idx + 1)
    }

    fun getNoRootId(rootedDocumentId: String): String {
        if (rootedDocumentId.length < ROOT_DOC_ID_VALUE.length + 1) {
            throw IllegalArgumentException("Invalid document id")
        }
        return rootedDocumentId.substring(ROOT_DOC_ID_VALUE.length + 1)
    }

    fun getRootedDocumentId(unrootedDocumentId: String): String =
        if (unrootedDocumentId.startsWith(ROOT_DOC_PREFIX_VALUE)) {
            unrootedDocumentId
        } else {
            ROOT_DOC_PREFIX_VALUE + unrootedDocumentId
        }

    fun getShortId(documentIdMaybeMalformed: String): String {
        var id = documentIdMaybeMalformed
        var extraneousRoots = -1
        while (id.startsWith(ROOT_DOC_PREFIX_VALUE)) {
            id = getNoRootId(id)
            extraneousRoots++
        }
        if (extraneousRoots > 0) {
            FLog.w(
                TAG,
                "getNormalRootId: documentId malformed, multiple root doc id: %d",
                extraneousRoots,
            )
        }
        return id
    }

    fun isRemoteDocument(rootedDocumentId: String): Boolean =
        rootedDocumentId.startsWith(ROOT_DOC_PREFIX_VALUE) &&
            rootedDocumentId.indexOf(':') == rootedDocumentId.length - 1 &&
            rootedDocumentId.lastIndexOf('/') == ROOT_DOC_PREFIX_VALUE.length - 1

    fun buildUriFromId(rootedId: String): Uri {
        val documentId = getRootedDocumentId(rootedId)
        return DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)
    }

    fun buildUriFromRemote(remoteName: String): Uri {
        val documentId = getRootedDocumentId("$remoteName:")
        return DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)
    }

    fun buildRemotesUri(): Uri = DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, ROOT_DOC_ID_VALUE)

    fun throwOnRootId(documentId: String) {
        if (documentId.startsWith("$ROOT_DOC_ID_VALUE/")) {
            throw DocumentIdException()
        }
    }

    fun getRootUri(): Uri = DocumentsContract.buildRootsUri(BuildConfig.VCP_AUTHORITY)

    fun getRelativeItemPath(path: String): String {
        var normalized = path
        if (0 != normalized.indexOf("/")) {
            normalized = "/$normalized"
        }
        return normalized
    }

    /** Returns a short document id with exactly one slash between the remote and its path. */
    fun getCanonicalDocumentId(documentIdMaybeMalformed: String): String {
        val shortId = getShortId(documentIdMaybeMalformed)
        val colon = shortId.indexOf(':')
        if (colon <= 0) {
            throw IllegalArgumentException("Invalid document id")
        }
        val remoteName = shortId.substring(0, colon)
        val path = shortId.substring(colon + 1).trimStart('/').trimEnd('/')
        return if (path.isEmpty()) "$remoteName:/" else "$remoteName:/$path"
    }

    fun getItemDocumentId(
        remoteName: String,
        itemPath: String,
    ): String = getCanonicalDocumentId("$remoteName:${getRelativeItemPath(itemPath)}")

    fun getPathAfterColon(documentId: String): String {
        val canonical = getCanonicalDocumentId(documentId)
        return canonical.substring(canonical.indexOf(':') + 2)
    }
}
