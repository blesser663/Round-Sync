package io.github.x0b.safdav.saf;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.util.Log;
import androidx.documentfile.provider.DocumentFile;
import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemAccess;
import io.github.x0b.safdav.file.ItemExistsException;
import io.github.x0b.safdav.file.ItemNotFoundException;
import io.github.x0b.safdav.file.SafException;

import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A variant of an access provider using lower level DocumentsContract and ContentResolver#query apis.
 * Should be faster than the DocumentFile based access methods.
 *
 * Especially for directory lists, where all required parameters are queried at once for all files rather than letting
 * the framework create DocumentFiles for you which will query the content resolver for _each and every_ file property
 * on access, e.g. serialization query time == t_single-cell-query * num_files * num_properties.
 */
public class DocumentsContractAccess implements ItemAccess<SafFastItem> {

    private static final String TAG = "DocumentsContractAccess";
    private final Context context;
    private final SafFileAccess sfa;
    private final DocumentsContractOperations operations;

    interface DocumentsContractOperations {
        Uri createDocument(Uri parentUri, String mimeType, String displayName) throws FileNotFoundException;

        boolean deleteDocument(Uri documentUri) throws FileNotFoundException;

        Uri moveDocument(Uri sourceDocumentUri, Uri sourceParentDocumentUri,
                        Uri targetParentDocumentUri) throws FileNotFoundException;

        Uri renameDocument(Uri documentUri, String displayName) throws FileNotFoundException;

        String queryDisplayName(Uri documentUri);
    }

    private static final class AndroidDocumentsContractOperations implements DocumentsContractOperations {
        private final ContentResolver resolver;

        AndroidDocumentsContractOperations(ContentResolver resolver) {
            this.resolver = resolver;
        }

        @Override
        public Uri createDocument(Uri parentUri, String mimeType, String displayName)
                throws FileNotFoundException {
            return DocumentsContract.createDocument(resolver, parentUri, mimeType, displayName);
        }

        @Override
        public boolean deleteDocument(Uri documentUri) throws FileNotFoundException {
            return DocumentsContract.deleteDocument(resolver, documentUri);
        }

        @Override
        @android.annotation.TargetApi(Build.VERSION_CODES.N)
        public Uri moveDocument(Uri sourceDocumentUri, Uri sourceParentDocumentUri,
                                Uri targetParentDocumentUri) throws FileNotFoundException {
            return DocumentsContract.moveDocument(resolver, sourceDocumentUri,
                    sourceParentDocumentUri, targetParentDocumentUri);
        }

        @Override
        public Uri renameDocument(Uri documentUri, String displayName) throws FileNotFoundException {
            return DocumentsContract.renameDocument(resolver, documentUri, displayName);
        }

        @Override
        public String queryDisplayName(Uri documentUri) {
            String[] projection = new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME};
            try (Cursor cursor = resolver.query(documentUri, projection, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                    return cursor.getString(0);
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed querying display name: " + e);
            }
            return null;
        }
    }

    public DocumentsContractAccess(Context context) {
        this(context, new SafFileAccess(context),
                new AndroidDocumentsContractOperations(context.getContentResolver()));
    }

    DocumentsContractAccess(Context context, SafFileAccess sfa, DocumentsContractOperations operations) {
        this.context = context;
        this.sfa = sfa;
        this.operations = operations;
    }

    @Override
    public SafFastItem createFile(Uri uri, String name, String mimeType, InputStream content, long len) {
        Uri parentUri = getParent(uri);
        String targetName = getDisplayName(uri);
        if (targetName == null || targetName.isEmpty()) {
            targetName = name;
        }
        if (targetName == null || targetName.isEmpty()) {
            throw new FileAccessError();
        }
        Uri fileUri = null;
        try {
            fileUri = operations.createDocument(parentUri, mimeType, targetName);
            if (fileUri == null) {
                throw new FileAccessError();
            }
            verifyDocumentName(fileUri, targetName, true);
            sfa.writeFile(fileUri, content, len);
            return readMeta(uri);
        } catch (FileNotFoundException e) {
            if (fileUri != null) {
                deleteQuietly(fileUri);
            }
            throw new ItemNotFoundException(e);
        } catch (RuntimeException e) {
            if (fileUri != null) {
                deleteQuietly(fileUri);
            }
            throw e;
        }
    }

    @Override
    public void createDirectory(Uri uri) {
        try {
            readMeta(uri);
        } catch (ItemNotFoundException e) {
            String targetName = getDisplayName(uri);
            if (targetName == null || targetName.isEmpty()) {
                throw new FileAccessError();
            }
            Uri createdUri = null;
            try {
                createdUri = operations.createDocument(getParent(uri),
                        DocumentsContract.Document.MIME_TYPE_DIR, targetName);
                if (createdUri == null) {
                    throw new FileAccessError();
                }
                verifyDocumentName(createdUri, targetName, true);
            } catch (FileNotFoundException en) {
                if (createdUri != null) {
                    deleteQuietly(createdUri);
                }
                throw new ItemNotFoundException(en);
            } catch (RuntimeException en) {
                if (createdUri != null) {
                    deleteQuietly(createdUri);
                }
                throw en;
            }
            return;
        }
        throw new ItemExistsException();
    }

    @Override
    public void deleteItem(Uri uri) {
        try {
            if (!operations.deleteDocument(buildHierarchicalDocumentsUri(uri))) {
                throw new FileAccessError();
            }
        } catch (FileNotFoundException e) {
            throw new ItemNotFoundException(e);
        }
    }

    @Override
    public void copyItem(Uri srcUri, Uri dstUri) {
        sfa.copyItem(srcUri, dstUri);
    }

    @Override
    public void moveItem(Uri srcStubUri, Uri targetStubUri) {
        Uri srcUri = buildHierarchicalDocumentsUri(srcStubUri);
        Uri srcParentUri = getParent(srcStubUri);
        Uri dstParentUri = getParent(targetStubUri);

        if (srcParentUri.equals(dstParentUri)) {
            renameItem(srcStubUri, targetStubUri);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            String sourceName = getDisplayName(srcStubUri);
            String targetName = getDisplayName(targetStubUri);
            if (targetName == null || targetName.isEmpty()) {
                throw new FileAccessError();
            }
            Uri targetDocumentUri = buildHierarchicalDocumentsUri(targetStubUri);
            boolean targetExists = targetDocumentExists(targetDocumentUri);
            String backupName = null;
            Uri backupUri = null;
            boolean backupCreated = false;
            boolean moved = false;
            boolean renamed = false;
            Uri movedUri = null;
            try {
                if (targetExists) {
                    backupName = temporaryName("backup");
                    try {
                        backupUri = operations.renameDocument(targetDocumentUri, backupName);
                    } catch (FileNotFoundException e) {
                        throw new ItemNotFoundException(e);
                    }
                    if (backupUri == null) {
                        throw new FileAccessError("Could not stage existing destination for move");
                    }
                    backupCreated = true;
                    if (!documentNameMatches(backupUri, backupName)) {
                        throw new FileAccessError("Could not verify backup of existing destination");
                    }
                }
                try {
                    movedUri = operations.moveDocument(srcUri, srcParentUri, dstParentUri);
                } catch (FileNotFoundException e) {
                    throw new ItemNotFoundException(e);
                }
                if (movedUri == null) {
                    throw new FileAccessError();
                }
                moved = true;
                try {
                    if (sourceName == null || !targetName.equals(sourceName)) {
                        Uri renamedUri = operations.renameDocument(movedUri, targetName);
                        if (renamedUri == null) {
                            throw new FileAccessError();
                        }
                        movedUri = renamedUri;
                        renamed = true;
                    }
                    verifyDocumentName(movedUri, targetName, false);
                    verifyTargetExists(targetStubUri);
                    if (backupCreated) {
                        boolean deleted;
                        try {
                            deleted = operations.deleteDocument(backupUri);
                        } catch (FileNotFoundException e) {
                            if (documentNameMatches(backupUri, backupName)) {
                                throw new FileAccessError(
                                        "Could not remove previous destination backup");
                            }
                            deleted = true;
                        }
                        if (!deleted && documentNameMatches(backupUri, backupName)) {
                            throw new FileAccessError("Could not remove previous destination backup");
                        }
                        backupCreated = false;
                    }
                } catch (FileNotFoundException e) {
                    FileAccessError recovery = rollbackMoveWithBackup(
                            movedUri, srcParentUri, dstParentUri, sourceName, targetName,
                            targetDocumentUri, backupUri, backupName, backupCreated, renamed,
                            moved);
                    if (recovery != null) {
                        recovery.addSuppressed(e);
                        throw recovery;
                    }
                    throw new ItemNotFoundException(e);
                } catch (RuntimeException e) {
                    FileAccessError recovery = rollbackMoveWithBackup(
                            movedUri, srcParentUri, dstParentUri, sourceName, targetName,
                            targetDocumentUri, backupUri, backupName, backupCreated, renamed,
                            moved);
                    if (recovery != null) {
                        recovery.addSuppressed(e);
                        throw recovery;
                    }
                    throw e;
                }
            } catch (RuntimeException e) {
                if (!moved && targetExists) {
                    FileAccessError recovery = rollbackStagedTargetOnly(
                            targetDocumentUri, targetName, backupUri, backupName, backupCreated);
                    if (recovery != null) {
                        recovery.addSuppressed(e);
                        throw recovery;
                    }
                }
                throw e;
            }
        } else {
            sfa.moveItem(srcStubUri, targetStubUri);
        }
    }

    @Override
    public void renameItem(Uri item, Uri target) {
        if (samePermissionUri(item, target)) {
            return;
        }
        Uri itemParent = getParent(item);
        Uri targetParent = getParent(target);
        if (!itemParent.equals(targetParent)) {
            moveItem(item, target);
            return;
        }
        String targetName = getDisplayName(target);
        if (targetName == null || targetName.isEmpty()) {
            throw new FileAccessError();
        }
        Uri documentUri = buildHierarchicalDocumentsUri(item);
        Uri targetDocumentUri = buildHierarchicalDocumentsUri(target);
        boolean targetExists = targetDocumentExists(targetDocumentUri);
        String sourceName = getDisplayName(item);
        String backupName = null;
        Uri backupUri = null;
        boolean backupCreated = false;
        boolean renamed = false;
        Uri renamedUri = null;
        try {
            if (targetExists) {
                backupName = temporaryName("backup");
                try {
                    backupUri = operations.renameDocument(targetDocumentUri, backupName);
                } catch (FileNotFoundException e) {
                    throw new ItemNotFoundException(e);
                }
                if (backupUri == null) {
                    throw new FileAccessError("Could not stage existing destination for rename");
                }
                backupCreated = true;
                if (!documentNameMatches(backupUri, backupName)) {
                    throw new FileAccessError("Could not verify backup of existing destination");
                }
            }
            try {
                renamedUri = operations.renameDocument(documentUri, targetName);
            } catch (FileNotFoundException e) {
                throw new ItemNotFoundException(e);
            }
            if (renamedUri == null) {
                throw new FileAccessError();
            }
            renamed = true;
            try {
                verifyDocumentName(renamedUri, targetName, false);
                verifyTargetExists(target);
                if (backupCreated) {
                    boolean deleted;
                    try {
                        deleted = operations.deleteDocument(backupUri);
                    } catch (FileNotFoundException e) {
                        if (documentNameMatches(backupUri, backupName)) {
                            throw new FileAccessError("Could not remove previous destination backup");
                        }
                        deleted = true;
                    }
                    if (!deleted && documentNameMatches(backupUri, backupName)) {
                        throw new FileAccessError("Could not remove previous destination backup");
                    }
                    backupCreated = false;
                }
            } catch (RuntimeException e) {
                FileAccessError recovery = rollbackRenameWithBackup(
                        renamedUri, sourceName, targetName, targetDocumentUri,
                        backupUri, backupName, backupCreated, renamed);
                if (recovery != null) {
                    recovery.addSuppressed(e);
                    throw recovery;
                }
                throw e;
            }
        } catch (RuntimeException e) {
            if (!renamed && targetExists) {
                FileAccessError recovery = rollbackStagedTargetOnly(
                        targetDocumentUri, targetName, backupUri, backupName, backupCreated);
                if (recovery != null) {
                    recovery.addSuppressed(e);
                    throw recovery;
                }
            }
            throw e;
        }
    }

    private FileAccessError rollbackStagedTargetOnly(Uri targetDocumentUri, String targetName,
                                                     Uri backupUri, String backupName,
                                                     boolean backupCreated) {
        boolean backupPresent = backupCreated
                || (backupUri != null && documentNameMatches(backupUri, backupName));
        if (!backupPresent || backupUri == null) {
            return null;
        }
        if (targetDocumentExists(targetDocumentUri)) {
            return new FileAccessError(
                    "Previous destination remains at backup " + backupUri
                            + " because the destination could not be restored");
        }
        try {
            Uri restored = operations.renameDocument(backupUri, targetName);
            if (restored == null || !documentNameMatches(restored, targetName)) {
                return new FileAccessError(
                        "Could not restore previous destination; backup remains at " + backupUri);
            }
        } catch (Exception ignored) {
            return new FileAccessError(
                    "Could not restore previous destination; backup remains at " + backupUri);
        }
        return null;
    }

    private FileAccessError rollbackRenameWithBackup(Uri renamedUri, String sourceName, String targetName,
                                                     Uri targetDocumentUri, Uri backupUri,
                                                     String backupName, boolean backupCreated,
                                                     boolean renamed) {
        if (renamed && renamedUri != null && sourceName != null && !sourceName.isEmpty()
                && !sourceName.equals(targetName)) {
            try {
                operations.renameDocument(renamedUri, sourceName);
            } catch (Exception ignored) {
                // The renamed document remains; never delete it while recovering a failed rename.
            }
        }
        boolean backupPresent = backupCreated
                || (backupUri != null && documentNameMatches(backupUri, backupName));
        if (!backupPresent || backupUri == null) {
            return null;
        }
        if (targetDocumentExists(targetDocumentUri)) {
            return new FileAccessError(
                    "Previous destination remains at backup " + backupUri
                            + " because the replacement destination could not be moved");
        }
        try {
            Uri restored = operations.renameDocument(backupUri, targetName);
            if (restored == null || !documentNameMatches(restored, targetName)) {
                return new FileAccessError(
                        "Could not restore previous destination; backup remains at " + backupUri);
            }
        } catch (Exception ignored) {
            return new FileAccessError(
                    "Could not restore previous destination; backup remains at " + backupUri);
        }
        return null;
    }

    private FileAccessError rollbackMoveWithBackup(Uri movedUri, Uri sourceParentUri, Uri destParentUri,
                                                   String sourceName, String targetName,
                                                   Uri targetDocumentUri, Uri backupUri,
                                                   String backupName, boolean backupCreated,
                                                   boolean renamed, boolean moved) {
        if (moved && movedUri != null) {
            rollbackMove(movedUri, sourceParentUri, destParentUri, sourceName, targetName, renamed);
        }
        boolean backupPresent = backupCreated
                || (backupUri != null && documentNameMatches(backupUri, backupName));
        if (!backupPresent || backupUri == null) {
            return null;
        }
        if (targetDocumentExists(targetDocumentUri)) {
            return new FileAccessError(
                    "Previous destination remains at backup " + backupUri
                            + " because the moved destination could not be removed");
        }
        try {
            Uri restored = operations.renameDocument(backupUri, targetName);
            if (restored == null || !documentNameMatches(restored, targetName)) {
                return new FileAccessError(
                        "Could not restore previous destination; backup remains at " + backupUri);
            }
        } catch (Exception ignored) {
            return new FileAccessError(
                    "Could not restore previous destination; backup remains at " + backupUri);
        }
        return null;
    }

    private boolean targetDocumentExists(Uri targetDocumentUri) {
        return targetDocumentUri != null && operations.queryDisplayName(targetDocumentUri) != null;
    }

    private boolean documentNameMatches(Uri documentUri, String expectedName) {
        return documentUri != null && expectedName != null
                && expectedName.equals(operations.queryDisplayName(documentUri));
    }

    private static String temporaryName(String role) {
        return ".safdav-" + role + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    private void verifyDocumentName(Uri documentUri, String expectedName, boolean existsOnMismatch) {
        String actualName = operations.queryDisplayName(documentUri);
        if (actualName == null) {
            actualName = getDisplayName(documentUri);
        }
        if (actualName == null || !expectedName.equals(actualName)) {
            if (existsOnMismatch) {
                throw new ItemExistsException();
            }
            throw new FileAccessError();
        }
    }

    private void verifyTargetExists(Uri targetStubUri) {
        try {
            SafFastItem item = readMeta(targetStubUri);
            if (item == null) {
                throw new FileAccessError();
            }
        } catch (ItemNotFoundException e) {
            throw new FileAccessError(e);
        }
    }

    private void deleteQuietly(Uri documentUri) {
        try {
            operations.deleteDocument(documentUri);
        } catch (Exception ignored) {
            // Best effort cleanup of a file that could not be completed.
        }
    }

    private static boolean samePermissionUri(Uri first, Uri second) {
        if (first == null || second == null) {
            return false;
        }
        return first.toString().equals(second.toString());
    }

    @Override
    public List<SafFastItem> list(Uri treeUri) {
        ContentResolver contentResolver = context.getContentResolver();
        Uri childDocsUri;
        try {
            childDocsUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri,
                    DocumentsContract.getDocumentId(treeUri));
        } catch (IllegalArgumentException e) {
            throw new FileAccessError(e);
        }
        final ArrayList<SafFastItem> results = new ArrayList<>();

        try (Cursor cursor = contentResolver.query(childDocsUri, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE
        }, null, null, null)) {
            if (null == cursor) {
                throw new FileAccessError("Could not query directory listing");
            }
            while (cursor.moveToNext()) {
                final String documentId = cursor.getString(0);
                String mimeType = cursor.getString(2);
                boolean isDirectory = false;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                    mimeType = "inode/directory";
                    isDirectory = true;
                }
                SafFastItem item = new SafFastItem(
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId),
                        cursor.getString(1),
                        mimeType,
                        cursor.getLong(3),
                        cursor.getLong(4),
                        isDirectory
                );
                results.add(item);
            }
        } catch (FileAccessError e) {
            throw e;
        } catch (RuntimeException e) {
            throw new FileAccessError(e);
        }
        return results;
    }

    @Override
    public InputStream readFile(SafFastItem documentUri) {
        try {
            InputStream stream = context.getContentResolver().openInputStream(documentUri.getUri());
            if (stream == null) {
                throw new FileAccessError();
            }
            return stream;
        } catch (FileNotFoundException e) {
            throw new ItemNotFoundException(e);
        }
    }

    @Override
    public SafFastItem readMeta(Uri uri) {
        ContentResolver contentResolver = context.getContentResolver();
        Uri docUri = buildHierarchicalDocumentsUri(uri);
        try (Cursor cursor = contentResolver.query(docUri, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE
        }, null, null, null)) {
            if (null == cursor) {
                throw new ItemNotFoundException();
            }
            if (cursor.moveToNext()) {
                final String documentId = cursor.getString(0);
                String mimeType = cursor.getString(2);
                if (null == mimeType) {
                    mimeType = fixMimeType(uri);
                }
                boolean isDirectory = false;
                List<SafFastItem> childItems = null;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                    mimeType = "inode/directory";
                    isDirectory = true;
                    Uri childUri = DocumentsContract.buildDocumentUriUsingTree(buildHierarchicalDocumentsUri(uri), documentId);
                    childItems = list(childUri);
                }
                return new SafFastItem(
                        DocumentsContract.buildDocumentUriUsingTree(buildHierarchicalDocumentsUri(uri), documentId),
                        cursor.getString(1),
                        mimeType,
                        cursor.getLong(3),
                        cursor.getLong(4),
                        isDirectory,
                        childItems
                );
            }
        } catch (IllegalArgumentException e) {
            throw new ItemNotFoundException(e);
        } catch (Exception e) {
            Log.w("DocumentsContractAccess", "Failed query: " + e);
            throw new FileAccessError(e);
        }
        throw new ItemNotFoundException();
    }

    private String fixMimeType(Uri uri) {
        // Ensure that seafile libraries are handled like a folder.
        // On the initial query, DocumentFile.isDirectory() returns false.
        String mimeType = "application/octet-stream";
        if ("com.seafile.seadroid2".equals(uri.getAuthority())) {
            DocumentFile file = DocumentFile.fromTreeUri(context, buildHierarchicalDocumentsUri(uri));
            if (null != file && !file.isFile()) {
                mimeType = DocumentsContract.Document.MIME_TYPE_DIR;
            }
        }
        return mimeType;
    }

    @Override
    public void writeFile(Uri documentUri, InputStream outputStream, long len) {
        sfa.writeFile(resolveDocumentUri(documentUri), outputStream, len);
    }

    private Uri resolveDocumentUri(Uri uri) {
        if (uri == null) {
            throw new FileAccessError();
        }
        if (isTreeDocumentUri(uri)) {
            return uri;
        }
        String path = uri.getPath();
        if (path != null && path.startsWith("/tree/")) {
            return buildHierarchicalDocumentsUri(uri);
        }
        if (DocumentsContract.isDocumentUri(context, uri)) {
            return uri;
        }
        return uri;
    }

    private boolean isTreeDocumentUri(Uri uri) {
        String encodedPath = uri.getEncodedPath();
        String path = uri.getPath();
        if (encodedPath == null || path == null) {
            return false;
        }
        if (path.startsWith("/document/")) {
            return path.length() > "/document/".length();
        }
        String treePrefix = "/tree/";
        String documentMarker = "/document/";
        if (!encodedPath.startsWith(treePrefix)) {
            return false;
        }
        int marker = encodedPath.indexOf(documentMarker, treePrefix.length());
        if (marker < 0) {
            return false;
        }
        String encodedTreeId = encodedPath.substring(treePrefix.length(), marker);
        String encodedDocumentId = encodedPath.substring(marker + documentMarker.length());
        if (encodedTreeId.isEmpty() || encodedDocumentId.isEmpty()
                || encodedTreeId.indexOf('/') >= 0 || encodedDocumentId.indexOf('/') >= 0) {
            return false;
        }
        List<String> segments = uri.getPathSegments();
        if (segments.size() != 4 || !"tree".equals(segments.get(0))
                || !"document".equals(segments.get(2))) {
            return false;
        }
        String treeId = segments.get(1);
        String documentId = segments.get(3);
        if (treeId == null || treeId.isEmpty() || documentId == null || documentId.isEmpty()) {
            return false;
        }
        if (ProviderPaths.ANDROID_PROVIDER_AUTHORITY.equals(uri.getAuthority())) {
            return documentId.equals(treeId) || documentId.startsWith(treeId);
        }
        return true;
    }

    private void rollbackMove(Uri movedUri, Uri sourceParentUri, Uri destParentUri,
                              String sourceName, String targetName, boolean renamed) {
        if (movedUri == null) {
            return;
        }
        Uri rollbackUri = movedUri;
        try {
            if (renamed && sourceName != null && !sourceName.isEmpty()
                    && !sourceName.equals(targetName)) {
                try {
                    Uri restored = operations.renameDocument(rollbackUri, sourceName);
                    if (restored != null) {
                        rollbackUri = restored;
                    }
                } catch (Exception ignored) {
                    // Fall through and try moving the document back under its current name.
                }
            }
            try {
                operations.moveDocument(rollbackUri, destParentUri, sourceParentUri);
            } catch (Exception ignored) {
                // The moved document remains at the destination; never delete it during rollback.
            }
        } catch (RuntimeException ignored) {
            // Preserve the original failure; the document is not deleted.
        }
    }

    private Uri getParent(Uri uri) {
        return buildHierarchicalDocumentsUri(uri, true);
    }

    private Uri buildHierarchicalDocumentsUri(Uri uri) {
        return buildHierarchicalDocumentsUri(uri, false);
    }

    // Note: this is modelled to observed behavior, because the
    // DocumentsContract#fromXXUri APIs don't really work well
    private Uri buildHierarchicalDocumentsUri(Uri uri, boolean buildParent) {
        if(!ProviderPaths.ANDROID_PROVIDER_AUTHORITY.equals(uri.getAuthority())) {
            if (buildParent) {
                return DocumentFile.fromTreeUri(context, uri).getParentFile().getUri();
            } else {
                // This is a thirdparty provider. No assumptions regarding URL
                // structure are possible. Instead, follow documented semantics.
                return treeWalkCompat(uri);
            }
        }
        String path = uri.getPath();
        int treeIndex = path.indexOf("/tree/");
        if (0 != treeIndex) {
            throw new SafException("Unsupported DocumentsProvider: " + uri.toString());
        }
        int sep;
        if (-1 != (sep = path.indexOf(':', 6)) || -1 != (sep = path.indexOf('/', 6))) {
            try {
                String volume = URLEncoder.encode(path.substring(6, sep + 1), "UTF-8");
                String pathRaw = path.substring(sep + 1);
                String mediaPath = pathRaw.replaceAll("/", "%2F");

                if (buildParent) {
                    int parentSep = pathRaw.lastIndexOf('/');
                    // Check: format assumption - for collections, adjust path
                    if (parentSep == pathRaw.length() - 1) {
                        parentSep = pathRaw.lastIndexOf('/', parentSep - 1);
                    }
                    // Check: is there at least one subfolder?
                    if (parentSep != -1) {
                        mediaPath = pathRaw.substring(0, parentSep).replaceAll("/", "%2F");
                    } else {
                        mediaPath = "";
                    }
                }
                return Uri.parse(uri.getScheme() + "://" + uri.getAuthority() + "/tree/" + volume + "/document/" + volume + mediaPath);
            } catch (UnsupportedEncodingException e) {
                throw new RuntimeException("UTF-8 not available");
            }
        }
        throw new SafException("Unsupported DocumentsProvider: " + uri.toString());
    }

    // /tree/primary:DCIM
    // /tree/primary:DCIM/IMG_1.jpg
    private String getDisplayName(Uri uri) {
        List<String> segments = uri.getPathSegments();
        String displayName;
        String path = uri.getPath();
        int rootSep;
        if (segments.size() >= 3) {
            displayName = segments.get(segments.size() - 1);
        } else if ((rootSep = path.indexOf(':', 6)) != -1 || (rootSep = path.indexOf('/', 6)) != -1) {
            displayName = path.substring(rootSep + 1);
        } else {
            displayName = segments.get(segments.size() - 1);
        }

        if (displayName.lastIndexOf('/') == displayName.length() - 1) {
            displayName = displayName.substring(0, displayName.length() - 1);
        }

        return displayName;
    }

    /**
     * Get the display name, using standard contract APIs.
     * @param uri document uri
     * @return display name
     */
    private String getDisplayNameCompat(Uri uri) {
        String[] projection = new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = context.getContentResolver().query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getString(0);
            } else {
                return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

   private  Uri treeWalkCompat(Uri uri) {
        Uri baseUri = DocumentsContract.buildTreeDocumentUri(uri.getAuthority(), DocumentsContract.getTreeDocumentId(uri));
        Uri subFolder = DocumentFile.fromTreeUri(context, baseUri).getUri();
        String path = uri.getPath();
        String mediaPath = path.substring(baseUri.getPath().length());
        String[] directories = mediaPath.split("/");
        for (String directory : directories) {
            if("".equals(directory)) {
                continue;
            }
            List<SafFastItem> items = list(subFolder);
            for(SafFastItem item : items) {
                if (directory.equals(item.getName())) {
                    subFolder = item.getUri();
                    break;
                }
            }
        }
        return subFolder;
    }
}
