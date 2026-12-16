package io.github.x0b.safdav.saf;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.util.Log;
import androidx.documentfile.provider.DocumentFile;
import io.github.x0b.safdav.file.ContentVerification;
import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemAccess;
import io.github.x0b.safdav.file.ItemExistsException;
import io.github.x0b.safdav.file.ItemNotFoundException;
import io.github.x0b.safdav.file.SafException;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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

        default DocumentLookup lookupDocument(Uri documentUri) {
            try {
                String name = queryDisplayName(documentUri);
                // A null display name from queryDisplayName is inconclusive, not proof of absence.
                return name == null ? DocumentLookup.UNKNOWN : DocumentLookup.present(name);
            } catch (RuntimeException e) {
                return DocumentLookup.UNKNOWN;
            }
        }

        default InputStream openDocument(Uri documentUri) throws FileNotFoundException {
            return new ByteArrayInputStream(new byte[0]);
        }

        default OutputStream openDocumentOutputStream(Uri documentUri) throws FileNotFoundException {
            return null;
        }

        default DocumentType documentType(Uri documentUri) {
            return DocumentType.UNKNOWN;
        }
    }

    enum DocumentType {
        FILE,
        DIRECTORY,
        UNKNOWN
    }

    enum LookupState {
        PRESENT,
        ABSENT,
        UNKNOWN
    }

    static final class DocumentLookup {
        static final DocumentLookup ABSENT = new DocumentLookup(LookupState.ABSENT, null);
        static final DocumentLookup UNKNOWN = new DocumentLookup(LookupState.UNKNOWN, null);

        final LookupState state;
        final String displayName;

        private DocumentLookup(LookupState state, String displayName) {
            this.state = state;
            this.displayName = displayName;
        }

        static DocumentLookup present(String displayName) {
            return new DocumentLookup(LookupState.PRESENT, displayName);
        }
    }

    static final class AndroidDocumentsContractOperations implements DocumentsContractOperations {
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
            DocumentLookup lookup = lookupDocument(documentUri);
            return lookup.state == LookupState.PRESENT ? lookup.displayName : null;
        }

        @Override
        public DocumentLookup lookupDocument(Uri documentUri) {
            String[] projection = new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME};
            try (Cursor cursor = resolver.query(documentUri, projection, null, null, null)) {
                if (cursor == null) {
                    return DocumentLookup.UNKNOWN;
                }
                if (!cursor.moveToFirst()) {
                    return DocumentLookup.ABSENT;
                }
                if (cursor.isNull(0)) {
                    return DocumentLookup.UNKNOWN;
                }
                String name = cursor.getString(0);
                return name == null ? DocumentLookup.UNKNOWN : DocumentLookup.present(name);
            } catch (Exception e) {
                Log.w(TAG, "Failed querying display name: " + e);
                return DocumentLookup.UNKNOWN;
            }
        }

        @Override
        public InputStream openDocument(Uri documentUri) throws FileNotFoundException {
            InputStream stream = resolver.openInputStream(documentUri);
            if (stream == null) {
                throw new FileNotFoundException("No content stream for " + documentUri);
            }
            return stream;
        }

        @Override
        public OutputStream openDocumentOutputStream(Uri documentUri)
                throws FileNotFoundException {
            OutputStream stream = resolver.openOutputStream(documentUri);
            if (stream == null) {
                throw new FileNotFoundException("No output stream for " + documentUri);
            }
            return stream;
        }

        @Override
        public DocumentType documentType(Uri documentUri) {
            if (documentUri == null) {
                return DocumentType.UNKNOWN;
            }
            try (Cursor cursor = resolver.query(documentUri,
                    new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE},
                    null, null, null)) {
                if (cursor == null || !cursor.moveToFirst() || cursor.isNull(0)) {
                    return DocumentType.UNKNOWN;
                }
                String mimeType = cursor.getString(0);
                if (mimeType == null || mimeType.isEmpty()) {
                    return DocumentType.UNKNOWN;
                }
                return DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)
                        ? DocumentType.DIRECTORY : DocumentType.FILE;
            } catch (Exception e) {
                Log.w(TAG, "Failed querying document type: " + e);
                return DocumentType.UNKNOWN;
            }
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
            sfa.writeDocumentContent(fileUri, content, len);
            return readMeta(uri);
        } catch (FileNotFoundException e) {
            FileAccessError cleanupFailure = fileUri == null
                    ? null : cleanupIncompleteDocumentChecked(fileUri);
            throw combineCleanupFailure(new ItemNotFoundException(e), cleanupFailure);
        } catch (RuntimeException e) {
            FileAccessError cleanupFailure = fileUri == null
                    ? null : cleanupIncompleteDocumentChecked(fileUri);
            throw combineCleanupFailure(e, cleanupFailure);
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
                FileAccessError cleanupFailure = createdUri == null
                        ? null : cleanupIncompleteDocumentChecked(createdUri);
                throw combineCleanupFailure(new ItemNotFoundException(en), cleanupFailure);
            } catch (RuntimeException en) {
                FileAccessError cleanupFailure = createdUri == null
                        ? null : cleanupIncompleteDocumentChecked(createdUri);
                throw combineCleanupFailure(en, cleanupFailure);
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
            DocumentLookup targetLookup = lookup(targetDocumentUri);
            if (targetLookup.state == LookupState.UNKNOWN) {
                throw new FileAccessError(
                        "Could not determine whether destination exists at " + targetStubUri);
            }
            boolean targetExists = targetLookup.state == LookupState.PRESENT;
            DocumentType sourceType = documentType(srcStubUri, srcUri);
            if (sourceType == DocumentType.UNKNOWN) {
                throw new FileAccessError(
                        "Could not determine source type for move at " + srcStubUri);
            }
            boolean sourceIsDirectory = sourceType == DocumentType.DIRECTORY;
            if (targetExists) {
                DocumentType targetType = documentType(targetStubUri, targetDocumentUri);
                if (targetType == DocumentType.UNKNOWN) {
                    throw new FileAccessError(
                            "Could not determine destination type for move at " + targetStubUri);
                }
                boolean targetIsDirectory = targetType == DocumentType.DIRECTORY;
                if (sourceIsDirectory || targetIsDirectory) {
                    throw new ItemExistsException();
                }
            }
            ContentVerification.Fingerprint expectedSource = sourceIsDirectory ? null
                    : fingerprintDocument(srcUri,
                    "Could not verify source content before move");
            ContentVerification.Fingerprint expectedTarget = targetExists
                    ? fingerprintDocument(targetDocumentUri,
                    "Could not verify existing destination before move") : null;
            File sourceContentBackup = sourceIsDirectory ? null
                    : backupSourceContent(srcUri, "Could not verify source content before move");
            boolean[] preserveSourceContentBackup = {true};
            try {
                String backupName = null;
                Uri backupUri = null;
                boolean backupCreated = false;
                boolean moved = false;
                boolean renamed = false;
                Uri movedUri = null;
                boolean moveAttempted = false;
                boolean rollbackAttempted = false;
                try {
                    if (targetExists) {
                        backupName = temporaryName("backup");
                        backupUri = stageBackupRename(targetStubUri, targetDocumentUri, targetName, backupName, "move");
                        backupCreated = true;
                        verifyLookupName(backupUri, backupName,
                                "Could not verify backup of existing destination");
                        verifyDocumentContent(backupUri, expectedTarget,
                                "Existing destination backup content verification failed");
                    }
                    FileNotFoundException moveNotFound = null;
                    RuntimeException moveRuntime = null;
                    try {
                        moveAttempted = true;
                        movedUri = operations.moveDocument(srcUri, srcParentUri, dstParentUri);
                    } catch (FileNotFoundException e) {
                        moveNotFound = e;
                    } catch (RuntimeException e) {
                        moveRuntime = e;
                    }
                    Exception moveFailure = moveNotFound != null ? moveNotFound : moveRuntime;
                    if (movedUri == null) {
                        Uri movedToUri = sourceName != null && !targetName.equals(sourceName)
                                ? buildHierarchicalDocumentsUri(
                                siblingPermissionUri(targetStubUri, sourceName))
                                : targetDocumentUri;
                        DocumentLookup sourceNow = lookup(srcUri);
                        DocumentLookup movedNow = lookup(movedToUri);
                        boolean sideEffectMoved = sourceNow.state == LookupState.ABSENT
                                && movedNow.state == LookupState.PRESENT;
                        if (sideEffectMoved) {
                            moved = true;
                            movedUri = movedToUri;
                            throw new FileAccessError(
                                    "Move returned no document for " + targetStubUri
                                            + " after moving content to " + movedToUri
                                            + describeError(moveFailure));
                        }
                        if (moveNotFound != null) {
                            throw new ItemNotFoundException(moveNotFound);
                        }
                        if (moveRuntime != null) {
                            throw moveRuntime;
                        }
                        throw new FileAccessError(
                                "Move returned no document for " + targetStubUri
                                        + "; source is " + describeLocation(srcUri, sourceNow)
                                        + "; destination is "
                                        + describeLocation(movedToUri, movedNow));
                    }
                    moved = true;
                    try {
                        if (sourceName == null || !targetName.equals(sourceName)) {
                            Uri renamedUri = null;
                            FileNotFoundException renameNotFound = null;
                            RuntimeException renameRuntime = null;
                            try {
                                renamedUri = operations.renameDocument(movedUri, targetName);
                            } catch (FileNotFoundException e) {
                                renameNotFound = e;
                            } catch (RuntimeException e) {
                                renameRuntime = e;
                            }
                            Exception renameFailure =
                                    renameNotFound != null ? renameNotFound : renameRuntime;
                            if (renamedUri == null) {
                                DocumentLookup movedNow = lookup(movedUri);
                                DocumentLookup targetNow = lookup(targetDocumentUri);
                                if (targetNow.state == LookupState.PRESENT
                                        && targetName.equals(targetNow.displayName)) {
                                    movedUri = targetDocumentUri;
                                    renamed = true;
                                    throw new FileAccessError(
                                            "Rename after move returned no document for "
                                                    + targetStubUri + " after renaming to "
                                                    + targetDocumentUri
                                                    + describeError(renameFailure));
                                }
                                if (renameNotFound != null) {
                                    throw new ItemNotFoundException(renameNotFound);
                                }
                                if (renameRuntime != null) {
                                    throw renameRuntime;
                                }
                                throw new FileAccessError(
                                        "Rename after move returned no document for "
                                                + targetStubUri + "; content is "
                                                + describeLocation(movedUri, movedNow)
                                                + "; destination is "
                                                + describeLocation(targetDocumentUri, targetNow));
                            }
                            movedUri = renamedUri;
                            renamed = true;
                        }
                        verifyLookupName(movedUri, targetName,
                                "Moved destination name verification failed");
                        verifyTargetExists(targetStubUri, targetDocumentUri);
                        verifyTargetType(targetStubUri, targetDocumentUri, movedUri,
                                sourceIsDirectory);
                        if (expectedSource != null) {
                            verifyDocumentContent(movedUri, expectedSource,
                                    "Moved destination content verification failed");
                        }
                        if (backupCreated) {
                            deleteBackupChecked(backupUri, backupName);
                            backupCreated = false;
                        }
                        preserveSourceContentBackup[0] = false;
                    } catch (RuntimeException e) {
                        rollbackAttempted = true;
                        FileAccessError recovery = rollbackMoveWithBackup(
                                movedUri, srcParentUri, dstParentUri, srcUri, targetDocumentUri,
                                sourceName, targetName, backupUri, backupName, backupCreated,
                                renamed, moved, expectedSource, expectedTarget,
                                sourceContentBackup, sourceIsDirectory,
                                preserveSourceContentBackup);
                        if (recovery != null) {
                            recovery.addSuppressed(e);
                            throw recovery;
                        }
                        throw e;
                    }
                } catch (RuntimeException e) {
                    if (!rollbackAttempted) {
                        rollbackAttempted = true;
                        FileAccessError recovery;
                        if (moved || moveAttempted) {
                            recovery = rollbackMoveWithBackup(
                                    movedUri, srcParentUri, dstParentUri, srcUri, targetDocumentUri,
                                    sourceName, targetName, backupUri, backupName, backupCreated,
                                    renamed, moved, expectedSource, expectedTarget,
                                    sourceContentBackup, sourceIsDirectory,
                                    preserveSourceContentBackup);
                        } else if (backupUri != null) {
                            preserveSourceContentBackup[0] = false;
                            recovery = rollbackStagedTargetOnly(
                                    targetDocumentUri, targetName, backupUri, backupName,
                                    backupCreated, expectedTarget);
                        } else {
                            preserveSourceContentBackup[0] = false;
                            recovery = null;
                        }
                        if (recovery != null) {
                            recovery.addSuppressed(e);
                            throw recovery;
                        }
                    }
                    throw e;
                }
            } finally {
                if (!preserveSourceContentBackup[0]) {
                    cleanupSourceBackupFile(sourceContentBackup);
                }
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
        DocumentLookup targetLookup = lookup(targetDocumentUri);
        if (targetLookup.state == LookupState.UNKNOWN) {
            throw new FileAccessError(
                    "Could not determine whether destination exists at " + target);
        }
        boolean targetExists = targetLookup.state == LookupState.PRESENT;
        DocumentType sourceType = documentType(item, documentUri);
        if (sourceType == DocumentType.UNKNOWN) {
            throw new FileAccessError(
                    "Could not determine source type for rename at " + item);
        }
        boolean sourceIsDirectory = sourceType == DocumentType.DIRECTORY;
        if (targetExists) {
            DocumentType targetType = documentType(target, targetDocumentUri);
            if (targetType == DocumentType.UNKNOWN) {
                throw new FileAccessError(
                        "Could not determine destination type for rename at " + target);
            }
            boolean targetIsDirectory = targetType == DocumentType.DIRECTORY;
            if (sourceIsDirectory || targetIsDirectory) {
                throw new ItemExistsException();
            }
        }
        String sourceName = getDisplayName(item);
        ContentVerification.Fingerprint expectedSource = sourceIsDirectory ? null
                : fingerprintDocument(documentUri,
                "Could not verify source content before rename");
        ContentVerification.Fingerprint expectedTarget = targetExists
                ? fingerprintDocument(targetDocumentUri,
                "Could not verify existing destination before rename") : null;
        File sourceContentBackup = sourceIsDirectory ? null
                : backupSourceContent(documentUri,
                "Could not verify source content before rename");
        boolean[] preserveSourceContentBackup = {true};
        try {
            String backupName = null;
            Uri backupUri = null;
            boolean backupCreated = false;
            boolean renamed = false;
            Uri renamedUri = null;
            boolean renameAttempted = false;
            boolean rollbackAttempted = false;
            try {
                if (targetExists) {
                    backupName = temporaryName("backup");
                    backupUri = stageBackupRename(target, targetDocumentUri, targetName, backupName, "rename");
                    backupCreated = true;
                    verifyLookupName(backupUri, backupName,
                            "Could not verify backup of existing destination");
                    verifyDocumentContent(backupUri, expectedTarget,
                            "Existing destination backup content verification failed");
                }
                try {
                    FileNotFoundException renameNotFound = null;
                    RuntimeException renameRuntime = null;
                    try {
                        renameAttempted = true;
                        renamedUri = operations.renameDocument(documentUri, targetName);
                    } catch (FileNotFoundException e) {
                        renameNotFound = e;
                    } catch (RuntimeException e) {
                        renameRuntime = e;
                    }
                    Exception renameFailure =
                            renameNotFound != null ? renameNotFound : renameRuntime;
                    if (renamedUri == null) {
                        DocumentLookup sourceNow = lookup(documentUri);
                        DocumentLookup targetNow = lookup(targetDocumentUri);
                        boolean sideEffectRenamed = sourceNow.state == LookupState.ABSENT
                                && targetNow.state == LookupState.PRESENT
                                && targetName.equals(targetNow.displayName);
                        if (sideEffectRenamed) {
                            renamed = true;
                            renamedUri = targetDocumentUri;
                            throw new FileAccessError(
                                    "Rename returned no document for " + target
                                            + " after renaming content to " + targetDocumentUri
                                            + describeError(renameFailure));
                        }
                        if (renameNotFound != null) {
                            throw new ItemNotFoundException(renameNotFound);
                        }
                        if (renameRuntime != null) {
                            throw renameRuntime;
                        }
                        throw new FileAccessError(
                                "Rename returned no document for " + target
                                        + "; source is " + describeLocation(documentUri, sourceNow)
                                        + "; destination is "
                                        + describeLocation(targetDocumentUri, targetNow));
                    }
                    renamed = true;
                    try {
                        verifyLookupName(renamedUri, targetName,
                                "Renamed destination name verification failed");
                        verifyTargetExists(target, targetDocumentUri);
                        verifyTargetType(target, targetDocumentUri, renamedUri, sourceIsDirectory);
                        if (expectedSource != null) {
                            verifyDocumentContent(renamedUri, expectedSource,
                                    "Renamed destination content verification failed");
                        }
                        if (backupCreated) {
                            deleteBackupChecked(backupUri, backupName);
                            backupCreated = false;
                        }
                        preserveSourceContentBackup[0] = false;
                    } catch (RuntimeException e) {
                        rollbackAttempted = true;
                        FileAccessError recovery = rollbackRenameWithBackup(
                                renamedUri, documentUri, sourceName, targetName, targetDocumentUri,
                                backupUri, backupName, backupCreated, renamed,
                                expectedSource, expectedTarget, sourceContentBackup,
                                sourceIsDirectory, preserveSourceContentBackup);
                        if (recovery != null) {
                            recovery.addSuppressed(e);
                            throw recovery;
                        }
                        throw e;
                    }
                } catch (RuntimeException e) {
                    if (!rollbackAttempted) {
                        rollbackAttempted = true;
                        FileAccessError recovery;
                        if (renamed || renameAttempted) {
                            recovery = rollbackRenameWithBackup(
                                    renamedUri, documentUri, sourceName, targetName,
                                    targetDocumentUri, backupUri, backupName, backupCreated,
                                    renamed, expectedSource, expectedTarget,
                                    sourceContentBackup, sourceIsDirectory,
                                    preserveSourceContentBackup);
                        } else if (backupUri != null) {
                            preserveSourceContentBackup[0] = false;
                            recovery = rollbackStagedTargetOnly(
                                    targetDocumentUri, targetName, backupUri, backupName,
                                    backupCreated, expectedTarget);
                        } else {
                            preserveSourceContentBackup[0] = false;
                            recovery = null;
                        }
                        if (recovery != null) {
                            recovery.addSuppressed(e);
                            throw recovery;
                        }
                    }
                    throw e;
                }
            } catch (RuntimeException e) {
                if (!rollbackAttempted) {
                    rollbackAttempted = true;
                    FileAccessError recovery;
                    if (renamed || renameAttempted) {
                        recovery = rollbackRenameWithBackup(
                                renamedUri, documentUri, sourceName, targetName,
                                targetDocumentUri, backupUri, backupName, backupCreated,
                                renamed, expectedSource, expectedTarget,
                                sourceContentBackup, sourceIsDirectory,
                                preserveSourceContentBackup);
                    } else if (backupUri != null) {
                        preserveSourceContentBackup[0] = false;
                        recovery = rollbackStagedTargetOnly(
                                targetDocumentUri, targetName, backupUri, backupName,
                                backupCreated, expectedTarget);
                    } else {
                        preserveSourceContentBackup[0] = false;
                        recovery = null;
                    }
                    if (recovery != null) {
                        recovery.addSuppressed(e);
                        throw recovery;
                    }
                }
                throw e;
            }
        } finally {
            if (!preserveSourceContentBackup[0]) {
                cleanupSourceBackupFile(sourceContentBackup);
            }
        }
    }

    private File backupSourceContent(Uri sourceDocumentUri, String failureMessage) {
        File backup;
        try {
            File cache = context.getCacheDir();
            if (cache == null) {
                throw new IOException("Cache directory unavailable");
            }
            backup = File.createTempFile("safdav-source-", ".bak", cache);
        } catch (IOException e) {
            throw new FileAccessError(failureMessage, e);
        }
        try (InputStream in = openDocumentStream(sourceDocumentUri, failureMessage);
             OutputStream out = new FileOutputStream(backup)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return backup;
        } catch (IOException e) {
            deleteBackupFile(backup);
            throw new FileAccessError(failureMessage, e);
        } catch (RuntimeException e) {
            deleteBackupFile(backup);
            throw e;
        }
    }

    private void cleanupSourceBackupFile(File backup) {
        if (backup != null) {
            deleteBackupFile(backup);
        }
    }

    private static void deleteBackupFile(File backup) {
        if (backup != null && backup.exists() && !backup.delete()) {
            backup.deleteOnExit();
        }
    }

    private FileAccessError restoreSourceContent(Uri sourceDocumentUri, File sourceContentBackup,
                                                 ContentVerification.Fingerprint expectedSource) {
        if (sourceContentBackup == null || expectedSource == null) {
            return null;
        }
        try {
            try (InputStream in = new FileInputStream(sourceContentBackup);
                 OutputStream out = operations.openDocumentOutputStream(sourceDocumentUri)) {
                if (out == null) {
                    throw new IOException("No output stream for " + sourceDocumentUri);
                }
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }
            verifyDocumentContent(sourceDocumentUri, expectedSource,
                    "Restored source content verification failed");
            return null;
        } catch (Exception e) {
            return new FileAccessError(
                    "Could not restore source content at " + sourceDocumentUri
                            + describeError(e), e);
        }
    }

    private Uri stageBackupRename(Uri targetStubUri, Uri targetDocumentUri, String targetName,
                                  String backupName, String operation) {
        Uri backupSiblingUri = backupDocumentUri(targetStubUri, backupName);
        Uri backupUri = null;
        Exception failure = null;
        try {
            backupUri = operations.renameDocument(targetDocumentUri, backupName);
        } catch (FileNotFoundException e) {
            failure = e;
        } catch (RuntimeException e) {
            failure = e;
        }
        if (backupUri != null) {
            return backupUri;
        }
        DocumentLookup targetAfter = lookup(targetDocumentUri);
        DocumentLookup backupAfter = backupSiblingUri == null
                ? DocumentLookup.UNKNOWN : lookup(backupSiblingUri);
        String operationFailure = failure == null
                ? " because rename returned no document" : describeError(failure);
        String probedLocations = "; destination is "
                + describeLocation(targetDocumentUri, targetAfter)
                + (backupSiblingUri == null
                ? "; backup candidate location is unknown"
                : "; backup candidate is "
                + describeLocation(backupSiblingUri, backupAfter));
        if (targetAfter.state == LookupState.UNKNOWN) {
            throw new FileAccessError(
                    "Could not determine destination state while staging existing destination for "
                            + operation + operationFailure + probedLocations);
        }
        if (targetAfter.state == LookupState.PRESENT
                && targetName != null && targetName.equals(targetAfter.displayName)) {
            String backupCopy = backupSiblingUri == null ? ""
                    : backupAfter.state == LookupState.PRESENT
                    ? "; backup copy remains at " + backupSiblingUri
                    : backupAfter.state == LookupState.UNKNOWN
                    ? "; backup candidate state is unknown at " + backupSiblingUri : "";
            throw new FileAccessError(
                    "Could not stage existing destination for " + operation
                            + operationFailure + probedLocations + backupCopy);
        }
        boolean sideEffect = backupSiblingUri != null
                && backupAfter.state == LookupState.PRESENT
                && backupName.equals(backupAfter.displayName);
        if (!sideEffect) {
            // Never assume the destination is intact or that a partial backup did not remain.
            throw new FileAccessError(
                    "Could not stage existing destination for " + operation
                            + operationFailure + probedLocations);
        }
        // The provider renamed the destination to the temporary backup before reporting failure.
        // Restore it when safe; never leave any copy of the destination unreported.
        Uri restored = null;
        Exception restoreError = null;
        try {
            restored = operations.renameDocument(backupSiblingUri, targetName);
        } catch (Exception e) {
            restoreError = e;
        }
        DocumentLookup restoredTarget = lookup(targetDocumentUri);
        DocumentLookup restoredBackup = lookup(backupSiblingUri);
        DocumentLookup restoredReturned = restored == null
                || restored.equals(targetDocumentUri) || restored.equals(backupSiblingUri)
                ? null : lookup(restored);
        String restoredLocations = "; destination is "
                + describeLocation(targetDocumentUri, restoredTarget)
                + "; previous destination candidate is "
                + describeLocation(backupSiblingUri, restoredBackup)
                + (restoredReturned != null
                ? "; rename result is " + describeLocation(restored, restoredReturned) : "");
        boolean targetRestored = restoredTarget.state == LookupState.PRESENT
                && targetName != null && targetName.equals(restoredTarget.displayName);
        if (targetRestored && restoredBackup.state == LookupState.ABSENT
                && (restoredReturned == null
                || restoredReturned.state == LookupState.ABSENT)) {
            throw new FileAccessError(
                    "Could not stage existing destination for " + operation
                            + operationFailure + "; destination restored at "
                            + describeLocation(targetDocumentUri, restoredTarget)
                            + describeError(restoreError));
        }
        if (targetRestored) {
            throw new FileAccessError(
                    "Could not stage existing destination for " + operation
                            + operationFailure + "; destination restored at "
                            + describeLocation(targetDocumentUri, restoredTarget)
                            + "; additional destination copies remain or could not be ruled out"
                            + restoredLocations + describeError(restoreError));
        }
        throw new FileAccessError(
                "Could not stage existing destination for " + operation
                        + operationFailure
                        + "; previous destination was not verified restored"
                        + restoredLocations + describeError(restoreError));
    }

    private Uri backupDocumentUri(Uri targetStubUri, String backupName) {
        if (targetStubUri == null || backupName == null) {
            return null;
        }
        try {
            return buildHierarchicalDocumentsUri(siblingPermissionUri(targetStubUri, backupName));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private DocumentType documentType(Uri stubUri, Uri documentUri) {
        DocumentType queriedType = DocumentType.UNKNOWN;
        if (documentUri != null) {
            try {
                DocumentType result = operations.documentType(documentUri);
                if (result != null) {
                    queriedType = result;
                }
            } catch (RuntimeException ignored) {
                queriedType = DocumentType.UNKNOWN;
            }
        }
        if (queriedType == DocumentType.DIRECTORY) {
            return DocumentType.DIRECTORY;
        }
        if (stubUri != null) {
            try {
                SafFastItem item = readMeta(stubUri);
                if (item != null && item.isTypeKnown()) {
                    return item.isCollection() ? DocumentType.DIRECTORY : DocumentType.FILE;
                }
            } catch (RuntimeException ignored) {
                // Fall back to the document query result below.
            }
        }
        return queriedType;
    }

    private DocumentLookup lookup(Uri documentUri) {
        if (documentUri == null) {
            return DocumentLookup.UNKNOWN;
        }
        try {
            DocumentLookup result = operations.lookupDocument(documentUri);
            return result == null ? DocumentLookup.UNKNOWN : result;
        } catch (RuntimeException e) {
            return DocumentLookup.UNKNOWN;
        }
    }

    private ContentVerification.Fingerprint fingerprintDocument(Uri documentUri,
                                                                String failureMessage) {
        InputStream stream = openDocumentStream(documentUri, failureMessage);
        try (InputStream in = stream) {
            return ContentVerification.fingerprint(in);
        } catch (IOException e) {
            throw new FileAccessError(failureMessage, e);
        }
    }

    private void verifyDocumentContent(Uri documentUri, ContentVerification.Fingerprint expected,
                                       String failureMessage) {
        if (expected == null) {
            throw new FileAccessError(failureMessage);
        }
        try {
            ContentVerification.verify(openDocumentStream(documentUri, failureMessage),
                    expected, failureMessage);
        } catch (RuntimeException e) {
            throw new FileAccessError(failureMessage, e);
        }
    }

    private InputStream openDocumentStream(Uri documentUri, String failureMessage) {
        try {
            InputStream stream = operations.openDocument(documentUri);
            if (stream == null) {
                throw new FileAccessError(failureMessage);
            }
            return stream;
        } catch (FileNotFoundException e) {
            throw new FileAccessError(failureMessage, e);
        } catch (RuntimeException e) {
            if (e instanceof FileAccessError) {
                throw e;
            }
            throw new FileAccessError(failureMessage, e);
        }
    }

    private void verifyLookupName(Uri documentUri, String expectedName,
                                  String failureMessage) {
        DocumentLookup lookup = lookup(documentUri);
        if (lookup.state == LookupState.UNKNOWN) {
            throw new FileAccessError(failureMessage + " (lookup inconclusive)");
        }
        if (lookup.state != LookupState.PRESENT
                || expectedName == null || !expectedName.equals(lookup.displayName)) {
            throw new FileAccessError(failureMessage + "; found " + describeLocation(documentUri, lookup));
        }
    }

    private void deleteBackupChecked(Uri backupUri, String backupName) {
        boolean deleted;
        try {
            deleted = operations.deleteDocument(backupUri);
        } catch (FileNotFoundException e) {
            DocumentLookup probe = lookup(backupUri);
            if (probe.state == LookupState.ABSENT) {
                return;
            }
            if (probe.state == LookupState.UNKNOWN) {
                throw new FileAccessError(
                        "Could not confirm removal of previous destination backup at " + backupUri);
            }
            throw new FileAccessError(
                    "Could not remove previous destination backup at " + backupUri);
        }
        DocumentLookup probe = lookup(backupUri);
        if (deleted) {
            if (probe.state == LookupState.PRESENT) {
                throw new FileAccessError(
                        "Previous destination backup still exists at " + backupUri);
            }
            if (probe.state == LookupState.UNKNOWN) {
                throw new FileAccessError(
                        "Could not determine whether previous destination backup was removed at "
                                + backupUri);
            }
            return;
        }
        if (probe.state == LookupState.ABSENT) {
            return;
        }
        if (probe.state == LookupState.UNKNOWN) {
            throw new FileAccessError(
                    "Could not determine whether previous destination backup was removed at "
                            + backupUri);
        }
        throw new FileAccessError(
                "Could not remove previous destination backup at " + backupUri);
    }

    private FileAccessError rollbackStagedTargetOnly(Uri targetDocumentUri, String targetName,
                                                     Uri backupUri, String backupName,
                                                     boolean backupCreated,
                                                     ContentVerification.Fingerprint expectedTarget) {
        if (backupUri == null) {
            return backupCreated ? new FileAccessError(
                    "Previous destination backup location is unknown; destination preserved at "
                            + targetDocumentUri) : null;
        }
        DocumentLookup backupLookup = lookup(backupUri);
        if (backupLookup.state == LookupState.UNKNOWN) {
            return new FileAccessError(
                    "Could not determine whether previous destination backup exists at "
                            + backupUri + "; current destination preserved at "
                            + describeLocation(targetDocumentUri, lookup(targetDocumentUri)));
        }
        if (backupLookup.state == LookupState.ABSENT) {
            if (backupCreated) {
                return new FileAccessError(
                        "Previous destination backup is missing at " + backupUri
                                + "; destination state is "
                                + describeLocation(targetDocumentUri, lookup(targetDocumentUri)));
            }
            return null;
        }
        if (expectedTarget != null) {
            try {
                verifyDocumentContent(backupUri, expectedTarget,
                        "Previous destination backup content verification failed");
            } catch (RuntimeException e) {
                return new FileAccessError(
                        "Previous destination backup content could not be verified at "
                                + backupUri + "; current destination preserved at "
                                + describeLocation(targetDocumentUri, lookup(targetDocumentUri)));
            }
        }
        return restoreDestinationBackup(targetDocumentUri, targetName, backupUri, backupName,
                backupCreated, expectedTarget);
    }

    private FileAccessError restoreDestinationBackup(Uri targetDocumentUri, String targetName,
                                                     Uri backupUri, String backupName,
                                                     boolean backupCreated,
                                                     ContentVerification.Fingerprint expectedTarget) {
        if (backupUri == null) {
            return backupCreated ? new FileAccessError(
                    "Previous destination backup location is unknown; destination preserved at "
                            + targetDocumentUri) : null;
        }
        DocumentLookup backupLookup = lookup(backupUri);
        if (backupLookup.state == LookupState.UNKNOWN) {
            return new FileAccessError(
                    "Could not determine whether previous destination backup exists at "
                            + backupUri + "; current destination preserved at "
                            + describeLocation(targetDocumentUri, lookup(targetDocumentUri)));
        }
        if (backupLookup.state == LookupState.ABSENT) {
            if (backupCreated) {
                return new FileAccessError(
                        "Previous destination backup is missing at " + backupUri
                                + "; current destination preserved at "
                                + describeLocation(targetDocumentUri, lookup(targetDocumentUri)));
            }
            return null;
        }
        if (expectedTarget != null) {
            try {
                verifyDocumentContent(backupUri, expectedTarget,
                        "Previous destination backup content verification failed");
            } catch (RuntimeException e) {
                return new FileAccessError(
                        "Previous destination backup content could not be verified at "
                                + backupUri + "; current destination preserved at "
                                + describeLocation(targetDocumentUri, lookup(targetDocumentUri)));
            }
        }
        DocumentLookup targetLookup = lookup(targetDocumentUri);
        if (targetLookup.state == LookupState.UNKNOWN) {
            return new FileAccessError(
                    "Could not determine destination state at " + targetDocumentUri
                            + "; previous destination backup remains at " + backupUri);
        }
        if (targetLookup.state == LookupState.PRESENT) {
            return new FileAccessError(
                    "Previous destination backup remains at " + backupUri
                            + " because destination remains at "
                            + describeLocation(targetDocumentUri, targetLookup));
        }
        Uri restored = null;
        Exception restoreError = null;
        try {
            restored = operations.renameDocument(backupUri, targetName);
        } catch (Exception e) {
            restoreError = e;
        }
        DocumentLookup targetAfter = lookup(targetDocumentUri);
        DocumentLookup backupAfter = lookup(backupUri);
        String actualState = "; destination " + describeLocation(targetDocumentUri, targetAfter)
                + "; backup " + describeLocation(backupUri, backupAfter);
        if (restored == null) {
            return new FileAccessError(
                    "Could not restore previous destination because rename returned no document"
                            + describeError(restoreError) + actualState);
        }
        DocumentLookup restoredLookup = lookup(restored);
        boolean targetVerified = targetAfter.state == LookupState.PRESENT
                && targetName != null && targetName.equals(targetAfter.displayName)
                && restoredLookup.state == LookupState.PRESENT
                && targetName.equals(restoredLookup.displayName);
        if (!targetVerified && targetAfter.state == LookupState.PRESENT
                && targetName != null && targetName.equals(targetAfter.displayName)) {
            // Some providers return a stale/alias handle; the destination lookup is authoritative.
            targetVerified = true;
            restored = targetDocumentUri;
            restoredLookup = targetAfter;
        }
        if (!targetVerified) {
            return new FileAccessError(
                    "Could not verify restored destination at " + targetName
                            + "; retained content is at " + describeLocation(restored, restoredLookup)
                            + actualState);
        }
        if (expectedTarget != null) {
            try {
                verifyDocumentContent(restored, expectedTarget,
                        "Restored destination content verification failed");
            } catch (RuntimeException e) {
                return new FileAccessError(
                        "Restored destination content verification failed at "
                                + describeLocation(restored, restoredLookup)
                                + actualState);
            }
        }
        if (backupAfter.state == LookupState.PRESENT) {
            return new FileAccessError(
                    "Previous destination restored, but backup remains at " + backupUri);
        }
        if (backupAfter.state == LookupState.UNKNOWN) {
            return new FileAccessError(
                    "Previous destination restored, but could not confirm backup cleanup at "
                            + backupUri);
        }
        return null;
    }

    private FileAccessError rollbackRenameWithBackup(Uri renamedUri, Uri sourceDocumentUri,
                                                     String sourceName, String targetName,
                                                     Uri targetDocumentUri, Uri backupUri,
                                                     String backupName, boolean backupCreated,
                                                     boolean renamed,
                                                     ContentVerification.Fingerprint expectedSource,
                                                     ContentVerification.Fingerprint expectedTarget,
                                                     File sourceContentBackup,
                                                     boolean sourceIsDirectory,
                                                     boolean[] preserveSourceContentBackup) {
        FileAccessError failure = null;
        boolean sourceRestored = false;
        if (renamed && renamedUri != null) {
            Uri rollbackResult = null;
            Exception rollbackError = null;
            try {
                rollbackResult = operations.renameDocument(renamedUri, sourceName);
            } catch (Exception e) {
                rollbackError = e;
            }
            DocumentLookup rollbackLookup = rollbackResult == null
                    ? null : lookup(rollbackResult);
            DocumentLookup sourceAfterRollback = lookup(sourceDocumentUri);
            DocumentLookup renamedAfterRollback = lookup(renamedUri);
            boolean rollbackReportedSuccess = rollbackResult != null && rollbackError == null
                    && rollbackLookup.state == LookupState.PRESENT
                    && sourceName != null && sourceName.equals(rollbackLookup.displayName);
            boolean sourceAtOriginal = sourceAfterRollback.state == LookupState.PRESENT
                    && sourceName != null
                    && sourceName.equals(sourceAfterRollback.displayName)
                    && (!sourceIsDirectory
                    || documentType(null, sourceDocumentUri) == DocumentType.DIRECTORY);
            if (rollbackError != null || rollbackResult == null) {
                sourceRestored = sourceAtOriginal;
                failure = combine(failure, new FileAccessError(
                        "Could not restore renamed source " + sourceName + " at "
                                + sourceDocumentUri
                                + (rollbackResult == null
                                ? " because rename rollback returned no document" : "")
                                + describeError(rollbackError)
                                + "; source is "
                                + describeLocation(sourceDocumentUri, sourceAfterRollback)
                                + "; rollback result is "
                                + describeLocation(rollbackResult, rollbackLookup)
                                + "; renamed content is "
                                + describeLocation(renamedUri, renamedAfterRollback)));
            } else if (rollbackReportedSuccess) {
                if (sourceAtOriginal) {
                    sourceRestored = true;
                } else {
                    failure = combine(failure, new FileAccessError(
                            "Rename rollback returned "
                                    + describeLocation(rollbackResult, rollbackLookup)
                                    + " but source " + sourceDocumentUri + " is "
                                    + describeLocation(sourceDocumentUri, sourceAfterRollback)
                                    + "; renamed content is "
                                    + describeLocation(renamedUri, renamedAfterRollback)));
                }
            } else {
                sourceRestored = sourceAtOriginal;
                String location = rollbackResult != null
                        ? describeLocation(rollbackResult, rollbackLookup)
                        : describeLocation(renamedUri, renamedAfterRollback);
                failure = combine(failure, new FileAccessError(
                        "Rename rollback did not restore " + sourceName + " at "
                                + sourceDocumentUri
                                + describeError(rollbackError)
                                + "; source is "
                                + describeLocation(sourceDocumentUri, sourceAfterRollback)
                                + "; rollback result is " + location
                                + "; renamed content is "
                                + describeLocation(renamedUri, renamedAfterRollback)));
            }
        } else {
            DocumentLookup sourceLookup = lookup(sourceDocumentUri);
            if (sourceLookup.state == LookupState.PRESENT
                    && sourceName != null && sourceName.equals(sourceLookup.displayName)
                    && (!sourceIsDirectory
                    || documentType(null, sourceDocumentUri) == DocumentType.DIRECTORY)) {
                sourceRestored = true;
            } else if (sourceLookup.state == LookupState.UNKNOWN) {
                failure = combine(failure, new FileAccessError(
                        "Could not determine source state at " + sourceDocumentUri
                                + "; source preserved at " + sourceDocumentUri));
            } else {
                failure = combine(failure, new FileAccessError(
                        "Source content is unavailable at " + sourceDocumentUri
                                + "; source location state is "
                                + describeLocation(sourceDocumentUri, sourceLookup)));
            }
        }
        if (sourceRestored && expectedSource != null) {
            try {
                verifyDocumentContent(sourceDocumentUri, expectedSource,
                        "Restored renamed source content verification failed");
                preserveSourceContentBackup[0] = false;
            } catch (RuntimeException e) {
                FileAccessError restoreFailure = restoreSourceContent(sourceDocumentUri,
                        sourceContentBackup, expectedSource);
                if (restoreFailure != null) {
                    failure = combine(failure, new FileAccessError(
                            "Restored renamed source content verification failed at "
                                    + sourceDocumentUri));
                    failure = combine(failure, restoreFailure);
                    if (sourceContentBackup != null) {
                        preserveSourceContentBackup[0] = true;
                        failure = combine(failure, new FileAccessError(
                                "Source content backup retained at " + sourceContentBackup));
                    }
                } else {
                    preserveSourceContentBackup[0] = false;
                }
            }
        } else if (sourceRestored) {
            preserveSourceContentBackup[0] = false;
        }
        if (!sourceRestored && sourceContentBackup != null) {
            preserveSourceContentBackup[0] = true;
            failure = combine(failure, new FileAccessError(
                    "Source content backup retained at " + sourceContentBackup));
        }
        if (backupUri != null) {
            DocumentLookup targetLookup = lookup(targetDocumentUri);
            FileAccessError backupFailure;
            if (!sourceRestored && targetLookup.state == LookupState.PRESENT) {
                backupFailure = new FileAccessError(
                        "Previous destination backup remains at " + backupUri
                                + " because renamed content remains at "
                                + describeLocation(targetDocumentUri, targetLookup));
            } else {
                backupFailure = restoreDestinationBackup(targetDocumentUri, targetName,
                        backupUri, backupName, backupCreated, expectedTarget);
            }
            failure = combine(failure, backupFailure);
        }
        return failure;
    }

    private FileAccessError rollbackMoveWithBackup(Uri movedUri, Uri srcParentUri,
                                                   Uri dstParentUri, Uri sourceDocumentUri,
                                                   Uri targetDocumentUri, String sourceName,
                                                   String targetName, Uri backupUri,
                                                   String backupName, boolean backupCreated,
                                                   boolean renamed, boolean moved,
                                                   ContentVerification.Fingerprint expectedSource,
                                                   ContentVerification.Fingerprint expectedTarget,
                                                   File sourceContentBackup,
                                                   boolean sourceIsDirectory,
                                                   boolean[] preserveSourceContentBackup) {
        FileAccessError failure = null;
        String strandedLocation = null;
        boolean sourceRestored = false;
        Uri current = movedUri;
        if (!moved || movedUri == null) {
            DocumentLookup sourceLookup = lookup(sourceDocumentUri);
            if (sourceLookup.state == LookupState.PRESENT
                    && sourceName != null && sourceName.equals(sourceLookup.displayName)
                    && (!sourceIsDirectory
                    || documentType(null, sourceDocumentUri) == DocumentType.DIRECTORY)) {
                sourceRestored = true;
            } else {
                failure = combine(failure, new FileAccessError(
                        "Moved content location is unknown; source " + sourceDocumentUri + " is "
                                + describeLocation(sourceDocumentUri, sourceLookup)));
            }
        } else {
            DocumentLookup currentLookup = lookup(current);
            if (currentLookup.state == LookupState.UNKNOWN) {
                failure = combine(failure, new FileAccessError(
                        "Could not determine state of moved content at " + current
                                + "; content retained at " + current));
                strandedLocation = current.toString();
            } else if (currentLookup.state == LookupState.ABSENT) {
                failure = combine(failure, new FileAccessError(
                        "Moved content is missing at " + current
                                + "; source not restored at " + sourceDocumentUri));
                strandedLocation = current.toString() + " (absent)";
            } else {
                if (sourceName != null && !sourceName.isEmpty()
                        && !sourceName.equals(currentLookup.displayName)) {
                    Uri renameBack = null;
                    Exception renameError = null;
                    try {
                        renameBack = operations.renameDocument(current, sourceName);
                    } catch (Exception e) {
                        renameError = e;
                    }
                    DocumentLookup renameLookup = renameBack == null
                            ? null : lookup(renameBack);
                    if (renameBack != null && renameLookup.state == LookupState.PRESENT
                            && sourceName.equals(renameLookup.displayName)) {
                        current = renameBack;
                    } else if (renameBack != null && renameLookup.state == LookupState.UNKNOWN) {
                        failure = combine(failure, new FileAccessError(
                                "Could not verify rename of moved content back to " + sourceName
                                        + " at " + renameBack + describeError(renameError)));
                        current = renameBack;
                    } else {
                        Uri siblingCandidate = renameBack == null || renameLookup.state == LookupState.ABSENT
                                ? siblingDocumentUri(current, sourceName) : null;
                        DocumentLookup siblingLookup = siblingCandidate == null
                                ? null : lookup(siblingCandidate);
                        boolean observedAtSibling = siblingLookup != null
                                && siblingLookup.state == LookupState.PRESENT
                                && sourceName.equals(siblingLookup.displayName);
                        String location = renameBack != null
                                ? describeLocation(renameBack, renameLookup)
                                : observedAtSibling
                                ? "observed at " + siblingCandidate
                                : describeLocation(current, lookup(current));
                        failure = combine(failure, new FileAccessError(
                                "Could not rename moved content back to " + sourceName
                                        + (renameBack == null
                                        ? "; rename rollback returned no document" : "")
                                        + describeError(renameError)
                                        + "; content is " + location));
                        if (renameBack != null && renameLookup.state == LookupState.PRESENT) {
                            current = renameBack;
                        } else if (observedAtSibling) {
                            current = siblingCandidate;
                        }
                    }
                }
                DocumentLookup beforeMove = lookup(current);
                if (beforeMove.state == LookupState.PRESENT) {
                    Uri moveBack = null;
                    Exception moveError = null;
                    try {
                        moveBack = operations.moveDocument(current, dstParentUri, srcParentUri);
                    } catch (Exception e) {
                        moveError = e;
                    }
                    if (moveBack != null) {
                        DocumentLookup movedBackLookup = lookup(moveBack);
                        if (movedBackLookup.state == LookupState.PRESENT
                                && sourceName != null
                                && sourceName.equals(movedBackLookup.displayName)) {
                            current = moveBack;
                        } else if (movedBackLookup.state == LookupState.UNKNOWN) {
                            failure = combine(failure, new FileAccessError(
                                    "Could not verify rollback move result at " + moveBack
                                            + describeError(moveError)));
                            current = moveBack;
                        } else {
                            String location = describeLocation(moveBack, movedBackLookup);
                            failure = combine(failure, new FileAccessError(
                                    "Rollback move did not restore " + sourceName + " at "
                                            + sourceDocumentUri + describeError(moveError)
                                            + "; moved content remains at " + location));
                            if (movedBackLookup.state == LookupState.PRESENT) {
                                current = moveBack;
                            }
                        }
                    } else {
                        DocumentLookup sourceAfterMove = lookup(sourceDocumentUri);
                        if (sourceAfterMove.state == LookupState.PRESENT) {
                            current = sourceDocumentUri;
                        }
                        failure = combine(failure, new FileAccessError(
                                "Rollback move returned no document" + describeError(moveError)
                                        + "; content location is "
                                        + describeLocation(current, lookup(current))));
                    }
                } else if (beforeMove.state == LookupState.UNKNOWN) {
                    failure = combine(failure, new FileAccessError(
                            "Could not determine moved content state before rollback move at "
                                    + current + "; content retained at " + current));
                } else {
                    failure = combine(failure, new FileAccessError(
                            "Moved content disappeared at " + current
                                    + " before rollback move"));
                }
                DocumentLookup sourceFinal = lookup(sourceDocumentUri);
                if (sourceFinal.state == LookupState.PRESENT
                        && sourceName != null && sourceName.equals(sourceFinal.displayName)
                        && (!sourceIsDirectory
                        || documentType(null, sourceDocumentUri) == DocumentType.DIRECTORY)) {
                    sourceRestored = true;
                } else {
                    failure = combine(failure, new FileAccessError(
                            "Source was not restored at " + sourceDocumentUri
                                    + "; source location is "
                                    + describeLocation(sourceDocumentUri, sourceFinal)
                                    + "; moved content state is "
                                    + describeLocation(current, lookup(current))));
                }
            }
        }
        if (sourceRestored && expectedSource != null) {
            try {
                verifyDocumentContent(sourceDocumentUri, expectedSource,
                        "Restored source content verification failed");
                preserveSourceContentBackup[0] = false;
            } catch (RuntimeException e) {
                FileAccessError restoreFailure = restoreSourceContent(sourceDocumentUri,
                        sourceContentBackup, expectedSource);
                if (restoreFailure != null) {
                    failure = combine(failure, new FileAccessError(
                            "Restored source content verification failed at "
                                    + sourceDocumentUri));
                    failure = combine(failure, restoreFailure);
                    if (sourceContentBackup != null) {
                        preserveSourceContentBackup[0] = true;
                        failure = combine(failure, new FileAccessError(
                                "Source content backup retained at " + sourceContentBackup));
                    }
                } else {
                    preserveSourceContentBackup[0] = false;
                }
            }
        } else if (sourceRestored) {
            preserveSourceContentBackup[0] = false;
        }
        if (!sourceRestored && sourceContentBackup != null) {
            preserveSourceContentBackup[0] = true;
            failure = combine(failure, new FileAccessError(
                    "Source content backup retained at " + sourceContentBackup));
        }
        if (backupUri != null) {
            DocumentLookup targetLookup = lookup(targetDocumentUri);
            FileAccessError backupFailure;
            if (!sourceRestored && targetLookup.state == LookupState.PRESENT) {
                backupFailure = new FileAccessError(
                        "Previous destination backup remains at " + backupUri
                                + " because moved content remains at "
                                + describeLocation(targetDocumentUri, targetLookup));
            } else {
                backupFailure = restoreDestinationBackup(targetDocumentUri, targetName,
                        backupUri, backupName, backupCreated, expectedTarget);
            }
            failure = combine(failure, backupFailure);
        }
        if (strandedLocation != null && failure != null
                && !failure.getMessage().contains(strandedLocation)) {
            failure = combine(failure, new FileAccessError(
                    "Retained moved content location: " + strandedLocation));
        }
        return failure;
    }

    private static String temporaryName(String role) {
        return ".safdav-" + role + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    private static FileAccessError combine(FileAccessError first, FileAccessError second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        FileAccessError combined = new FileAccessError(
                first.getMessage() + "; " + second.getMessage());
        combined.addSuppressed(first);
        combined.addSuppressed(second);
        return combined;
    }

    private static String describeError(Throwable error) {
        if (error == null) {
            return "";
        }
        String message = error.getMessage();
        return message == null || message.isEmpty() ? " (" + error.getClass().getSimpleName() + ")"
                : " (" + message + ")";
    }

    private static String describeLocation(Uri uri, DocumentLookup lookup) {
        String base = uri == null ? "unknown" : uri.toString();
        if (lookup == null) {
            return base + " (state unknown)";
        }
        switch (lookup.state) {
            case PRESENT:
                return base + " (name " + lookup.displayName + ")";
            case ABSENT:
                return base + " (absent)";
            default:
                return base + " (state unknown)";
        }
    }

    private void verifyDocumentName(Uri documentUri, String expectedName, boolean existsOnMismatch) {
        DocumentLookup lookup = lookup(documentUri);
        if (lookup.state == LookupState.UNKNOWN) {
            throw new FileAccessError("Could not verify document name at " + documentUri);
        }
        if (lookup.state != LookupState.PRESENT
                || lookup.displayName == null || !expectedName.equals(lookup.displayName)) {
            if (lookup.state == LookupState.PRESENT && existsOnMismatch) {
                throw new ItemExistsException();
            }
            throw new FileAccessError();
        }
    }

    private void verifyTargetExists(Uri targetStubUri, Uri targetDocumentUri) {
        try {
            SafFastItem item = readMeta(targetStubUri);
            if (item != null) {
                return;
            }
        } catch (RuntimeException ignored) {
            // Fall back to the document lookup below.
        }
        DocumentLookup lookup = lookup(targetDocumentUri);
        if (lookup.state != LookupState.PRESENT) {
            throw new FileAccessError(
                    "Could not verify destination exists at " + targetStubUri
                            + " (" + describeLocation(targetDocumentUri, lookup) + ")");
        }
    }

    private void verifyTargetType(Uri targetStubUri, Uri targetDocumentUri, Uri movedUri,
                                  boolean sourceIsDirectory) {
        try {
            SafFastItem item = readMeta(targetStubUri);
            if (item != null && item.isTypeKnown()) {
                if (item.isCollection() != sourceIsDirectory) {
                    throw new FileAccessError(
                            "Target type verification failed at " + targetStubUri);
                }
                return;
            }
        } catch (FileAccessError e) {
            throw e;
        } catch (RuntimeException ignored) {
            // Fall back to the document lookup below.
        }
        DocumentType movedType = documentType(null, movedUri);
        DocumentType targetType = documentType(null, targetDocumentUri);
        if (sourceIsDirectory) {
            if (movedType == DocumentType.FILE || targetType == DocumentType.FILE) {
                throw new FileAccessError(
                        "Target is not a directory at " + targetStubUri);
            }
            if (movedType != DocumentType.DIRECTORY
                    && targetType != DocumentType.DIRECTORY) {
                throw new FileAccessError(
                        "Could not verify target type at " + targetStubUri
                                + " (document type is unknown)");
            }
        } else {
            if (movedType == DocumentType.DIRECTORY
                    || targetType == DocumentType.DIRECTORY) {
                throw new FileAccessError("Target is a directory at " + targetStubUri);
            }
            if (movedType != DocumentType.FILE && targetType != DocumentType.FILE) {
                throw new FileAccessError(
                        "Could not verify target type at " + targetStubUri
                                + " (document type is unknown)");
            }
        }
    }

    private static Uri siblingDocumentUri(Uri documentUri, String name) {
        if (documentUri == null || name == null) {
            return null;
        }
        String encoded = documentUri.getEncodedPath();
        if (encoded == null) {
            return null;
        }
        int marker = encoded.indexOf("/document/");
        if (marker < 0) {
            return null;
        }
        String docId = Uri.decode(encoded.substring(marker + "/document/".length()));
        int slash = docId.lastIndexOf('/');
        String siblingId = slash >= 0 ? docId.substring(0, slash + 1) + name : name;
        return Uri.parse(documentUri.getScheme() + "://" + documentUri.getAuthority()
                + encoded.substring(0, marker + "/document/".length()) + Uri.encode(siblingId));
    }

    private static Uri siblingPermissionUri(Uri uri, String name) {
        String path = uri.getPath();
        if (path == null || path.isEmpty()) {
            return uri;
        }
        int slash = path.lastIndexOf('/');
        String parent = slash < 0 ? "" : path.substring(0, slash + 1);
        return new Uri.Builder()
                .scheme(uri.getScheme())
                .authority(uri.getAuthority())
                .path(parent + name)
                .build();
    }

    private FileAccessError cleanupIncompleteDocumentChecked(Uri documentUri) {
        DocumentLookup before = lookup(documentUri);
        if (before.state == LookupState.ABSENT) {
            return null;
        }
        try {
            operations.deleteDocument(documentUri);
        } catch (Exception ignored) {
            // Never trust delete results; always post-probe below.
        }
        DocumentLookup after = lookup(documentUri);
        if (after.state == LookupState.ABSENT) {
            return null;
        }
        if (after.state == LookupState.UNKNOWN) {
            return new FileAccessError(
                    "Could not confirm cleanup of incomplete destination at " + documentUri);
        }
        return new FileAccessError("Incomplete destination remains at " + documentUri);
    }

    private static RuntimeException combineCleanupFailure(RuntimeException original,
                                                          FileAccessError cleanupFailure) {
        if (cleanupFailure == null) {
            return original;
        }
        String originalMessage = original.getMessage();
        String combinedMessage = originalMessage == null || originalMessage.isEmpty()
                ? cleanupFailure.getMessage()
                : originalMessage + "; " + cleanupFailure.getMessage();
        FileAccessError combined = original.getCause() != null
                ? new FileAccessError(combinedMessage, original.getCause())
                : new FileAccessError(combinedMessage);
        combined.addSuppressed(original);
        combined.addSuppressed(cleanupFailure);
        return combined;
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
                boolean typeKnown = mimeType != null && !mimeType.isEmpty();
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
                        isDirectory,
                        null,
                        typeKnown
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
                boolean typeKnown = mimeType != null && !mimeType.isEmpty();
                if (null == mimeType || mimeType.isEmpty()) {
                    mimeType = fixMimeType(uri);
                }
                boolean isDirectory = false;
                List<SafFastItem> childItems = null;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                    mimeType = "inode/directory";
                    isDirectory = true;
                    typeKnown = true;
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
                        childItems,
                        typeKnown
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
