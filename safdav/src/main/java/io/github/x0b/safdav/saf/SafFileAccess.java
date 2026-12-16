package io.github.x0b.safdav.saf;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import androidx.documentfile.provider.DocumentFile;
import io.github.x0b.safdav.file.ContentVerification;
import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemAccess;
import io.github.x0b.safdav.file.ItemExistsException;
import io.github.x0b.safdav.file.ItemNotFoundException;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Uses {@link DocumentFile} APIs to access files. This makes it incredibly
 * slow, but highly compatible against any DocumentProvider.
 */
public class SafFileAccess implements ItemAccess<SafFileItem> {

    private static final String TAG = "SafAccess";
    private static final int BUFFER_SIZE = 1024;

    interface FileStreamProvider {
        InputStream openInputStream(Uri uri) throws FileNotFoundException;

        OutputStream openOutputStream(Uri uri) throws FileNotFoundException;
    }

    interface DocumentTreeProvider {
        DocumentFile fromTreeUri(Context context, Uri uri);

        DocumentFile fromSingleUri(Context context, Uri uri);
    }

    private static final class ContentResolverStreamProvider implements FileStreamProvider {
        private final ContentResolver resolver;

        ContentResolverStreamProvider(ContentResolver resolver) {
            this.resolver = resolver;
        }

        @Override
        public InputStream openInputStream(Uri uri) throws FileNotFoundException {
            return resolver.openInputStream(uri);
        }

        @Override
        public OutputStream openOutputStream(Uri uri) throws FileNotFoundException {
            return resolver.openOutputStream(uri);
        }
    }

    private final Context context;
    private final FileStreamProvider streams;
    private final DocumentTreeProvider trees;

    public SafFileAccess(Context context) {
        this(context,
                new ContentResolverStreamProvider(context.getContentResolver()),
                new DocumentTreeProvider() {
                    @Override
                    public DocumentFile fromTreeUri(Context ctx, Uri uri) {
                        return DocumentFile.fromTreeUri(ctx, uri);
                    }

                    @Override
                    public DocumentFile fromSingleUri(Context ctx, Uri uri) {
                        return DocumentFile.fromSingleUri(ctx, uri);
                    }
                });
    }

    SafFileAccess(Context context, FileStreamProvider streams, DocumentTreeProvider trees) {
        this.context = context;
        this.streams = streams;
        this.trees = trees;
    }

    private DocumentFile fromTreeUri(Uri uri) {
        return trees.fromTreeUri(context, uri);
    }

    private DocumentFile fromSingleUri(Uri uri) {
        return trees.fromSingleUri(context, uri);
    }

    public List<SafFileItem> list(Uri treeUri) {
        DocumentFile tree = fromTreeUri(treeUri);
        if (tree == null) {
            throw new ItemNotFoundException();
        }
        DocumentFile[] children = tree.listFiles();
        if (children == null) {
            throw new FileAccessError("Could not list directory");
        }
        List<SafFileItem> items = new ArrayList<>();
        for (DocumentFile file : children) {
            if (file == null) {
                throw new FileAccessError("Directory entry unavailable");
            }
            items.add(new SafFileItem(file));
        }
        return items;
    }

    @Override
    public InputStream readFile(SafFileItem documentUri) {
        if (documentUri == null || documentUri.getFile() == null) {
            throw new ItemNotFoundException();
        }
        Uri uri = documentUri.getFile().getUri();
        try {
            InputStream stream = streams.openInputStream(uri);
            if (stream == null) {
                throw new FileAccessError();
            }
            return stream;
        } catch (FileNotFoundException e) {
            throw new ItemNotFoundException(e);
        }
    }

    @Override
    public SafFileItem readMeta(Uri uri) {
        SafFileItem item;
        uri = normalizeTreeUri(uri);
        if (uri.getPath().endsWith(":")) {
            // Only Root URIs can be used to build from tree
            DocumentFile root = fromTreeUri(uri);
            if (root == null) {
                throw new ItemNotFoundException();
            }
            item = new SafFileItem(root);
        } else {
            DocumentFile file = treeWalk(uri, false);
            if (null == file) {
                throw new ItemNotFoundException();
            }
            item = new SafFileItem(file);
        }
        return item;
    }

    @Override
    public void writeFile(Uri documentUri, InputStream stream, long len) {
        if (stream == null) {
            throw new FileAccessError();
        }
        Uri targetUri = normalizeTreeUri(documentUri);
        DocumentFile existing = existingFileForReplacement(documentUri, targetUri);
        if (existing != null) {
            writeFileReplacingExisting(targetUri, existing, stream, len);
        } else {
            writeDocument(documentUri, stream, len);
        }
    }

    private DocumentFile existingFileForReplacement(Uri originalUri, Uri targetUri) {
        if (originalUri == null || originalUri.getPath() == null) {
            return null;
        }
        boolean documentStyle = isTreeDocumentUri(originalUri);
        boolean safTree = isSafTreeUri(targetUri);
        if (documentStyle || safTree) {
            String targetPath = targetUri.getPath();
            boolean treeWalkable = targetPath != null && targetPath.indexOf(':') >= 0;
            if (treeWalkable) {
                DocumentFile existing;
                try {
                    existing = treeWalk(targetUri, false);
                } catch (RuntimeException e) {
                    throw new FileAccessError("Could not inspect existing document: " + originalUri);
                }
                if (existing != null && existing.exists()) {
                    if (existing.isFile()) {
                        return existing;
                    }
                    throw new FileAccessError("Cannot replace a collection with a file");
                }
                if (documentStyle) {
                    DocumentFile single = lookupSingleDocumentChecked(originalUri);
                    if (single != null) {
                        if (single.isFile()) {
                            return single;
                        }
                        throw new FileAccessError("Cannot replace a collection with a file");
                    }
                }
                return null;
            }
            if (documentStyle) {
                DocumentFile single = lookupSingleDocumentChecked(originalUri);
                if (single == null) {
                    throw new FileAccessError(
                            "Cannot safely inspect document without tree parent: " + originalUri);
                }
                if (single.isFile()) {
                    throw new FileAccessError(
                            "Cannot safely stage replacement for document without tree parent: "
                                    + originalUri);
                }
                throw new FileAccessError("Cannot replace a collection with a file");
            }
            throw new FileAccessError("Could not inspect existing document: " + originalUri);
        }
        try {
            DocumentFile existing = treeWalk(targetUri, false);
            if (existing != null && existing.exists() && existing.isFile()) {
                return existing;
            }
        } catch (RuntimeException ignored) {
            // Non-SAF stream URIs are written directly.
        }
        return null;
    }

    private DocumentFile lookupSingleDocumentChecked(Uri uri) {
        DocumentFile single;
        try {
            single = fromSingleUri(uri);
        } catch (RuntimeException e) {
            throw new FileAccessError("Could not inspect existing document: " + uri);
        }
        if (single == null) {
            throw new FileAccessError("Could not inspect existing document: " + uri);
        }
        boolean exists;
        try {
            exists = single.exists();
        } catch (RuntimeException e) {
            throw new FileAccessError("Could not inspect existing document: " + uri);
        }
        return exists ? single : null;
    }

    private DocumentFile findSingleDocument(Uri uri) {
        try {
            DocumentFile single = fromSingleUri(uri);
            if (single == null) {
                return null;
            }
            return single.exists() ? single : null;
        } catch (RuntimeException e) {
            throw new FileAccessError("Could not inspect document: " + uri);
        }
    }

    /**
     * Writes to a document and verifies persisted bytes without staging a replacement of the
     * existing content. Used for freshly created staging/copy documents.
     */
    ContentVerification.Fingerprint writeDocumentContent(Uri documentUri, InputStream stream, long len) {
        return writeDocument(documentUri, stream, len);
    }

    private void writeFileReplacingExisting(Uri dstUri, DocumentFile existingDestination,
                                            InputStream stream, long len) {
        String targetName = displayName(dstUri);
        if (targetName == null || targetName.isEmpty()) {
            throw new FileAccessError();
        }
        String stagingName = uniqueSiblingName(dstUri, "copy");
        Uri stagingUri = siblingUri(dstUri, stagingName);
        String backupName = uniqueSiblingName(dstUri, "backup");
        Uri backupUri = siblingUri(dstUri, backupName);
        ContentVerification.Fingerprint expectedOriginal = fingerprintDocument(
                existingDestination, "Could not verify existing destination before replacement");
        ContentVerification.Fingerprint expected;
        try {
            String mimeType = existingDestination.getType();
            if (mimeType == null || mimeType.isEmpty()) {
                mimeType = "application/octet-stream";
            }
            SafFileItem stagingItem = createFile(stagingUri, stagingName, mimeType);
            expected = writeDocument(stagingItem.getFile().getUri(), stream, len);
            DocumentFile staging = treeWalk(stagingUri, false);
            if (!isExpected(staging, stagingName)) {
                throw new FileAccessError("Could not verify staged write");
            }
            verifyDocumentContent(staging, expected, "Staged write content verification failed");
        } catch (RuntimeException e) {
            cleanupStaging(stagingUri);
            throw e;
        }
        boolean backupCreated = false;
        boolean targetRenamed = false;
        DocumentFile newContentHandle = null;
        try {
            DocumentFile staging = treeWalk(stagingUri, false);
            if (!isExpected(staging, stagingName)) {
                throw new FileAccessError("Could not verify staged write");
            }
            verifyDocumentContent(staging, expected, "Staged write content verification failed");

            if (!existingDestination.renameTo(backupName)) {
                throw new FileAccessError("Could not stage existing destination for safe replacement");
            }
            backupCreated = true;
            DocumentFile backup = treeWalk(backupUri, false);
            if (!isExpected(backup, backupName)) {
                throw new FileAccessError("Could not verify existing destination backup");
            }
            verifyDocumentContent(backup, expectedOriginal,
                    "Existing destination backup content verification failed");

            newContentHandle = treeWalk(stagingUri, false);
            if (!isExpected(newContentHandle, stagingName)
                    || !newContentHandle.renameTo(targetName)) {
                throw new FileAccessError("Could not move staged write into place");
            }
            targetRenamed = true;
            DocumentFile replaced;
            try {
                replaced = treeWalk(dstUri, false);
            } catch (RuntimeException e) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            if (!isExpected(replaced, targetName)) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            verifyDocumentContent(replaced, expected,
                    "Replaced destination content verification failed");

            FileAccessError backupCleanup = deleteReplacementBackup(backupUri, backupName);
            if (backupCleanup != null) {
                backupCreated = true;
                throw backupCleanup;
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackDestinationReplacement(dstUri, targetName,
                    stagingUri, stagingName, backupUri, backupName,
                    existingDestination, newContentHandle,
                    backupCreated, targetRenamed, expected, expectedOriginal);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    /**
     * Write a stream to a document and return the number of bytes written.
     *
     * For {@code len >= 0} exactly {@code len} bytes are expected and read; a premature end of
     * stream is an error and no more than {@code len} bytes are consumed. For {@code len < 0}
     * the stream is copied until EOF. A zero length write consumes no bytes from the stream.
     */
    private ContentVerification.Fingerprint writeDocument(Uri documentUri, InputStream stream, long len) {
        if (stream == null) {
            throw new FileAccessError();
        }
        ContentVerification.FingerprintingInputStream tracked =
                new ContentVerification.FingerprintingInputStream(stream);
        long written;
        try (OutputStream os = streams.openOutputStream(documentUri)) {
            if (os == null) {
                throw new FileAccessError();
            }
            try {
                written = copyStream(tracked, os, len);
                os.flush();
            } catch (IOException e) {
                throw new FileAccessError(e);
            }
        } catch (FileNotFoundException e) {
            throw new ItemNotFoundException(e);
        } catch (IOException e) {
            throw new FileAccessError(e);
        }
        if (len >= 0 && written != len) {
            throw new FileAccessError("Incomplete write: expected " + len + " bytes, wrote " + written);
        }
        ContentVerification.Fingerprint expected = tracked.finish();
        verifyPersistedContent(documentUri, expected, "Persisted content does not match written content");
        return expected;
    }

    private void verifyPersistedContent(Uri documentUri, ContentVerification.Fingerprint expected,
                                        String failureMessage) {
        InputStream persisted;
        try {
            persisted = streams.openInputStream(documentUri);
        } catch (FileNotFoundException e) {
            throw new FileAccessError(failureMessage);
        }
        ContentVerification.verify(persisted, expected, failureMessage);
    }

    private void verifyDocumentContent(DocumentFile file, ContentVerification.Fingerprint expected,
                                       String failureMessage) {
        if (file == null || !file.exists() || file.isDirectory()) {
            throw new FileAccessError(failureMessage);
        }
        InputStream persisted;
        try {
            persisted = readFile(new SafFileItem(file));
        } catch (RuntimeException e) {
            throw new FileAccessError(failureMessage);
        }
        ContentVerification.verify(persisted, expected, failureMessage);
    }

    private ContentVerification.Fingerprint fingerprintDocument(DocumentFile file, String failureMessage) {
        if (file == null || !file.exists() || file.isDirectory()) {
            throw new FileAccessError(failureMessage);
        }
        InputStream stream;
        try {
            stream = readFile(new SafFileItem(file));
        } catch (RuntimeException e) {
            throw new FileAccessError(failureMessage);
        }
        if (stream == null) {
            throw new FileAccessError(failureMessage);
        }
        try (InputStream in = stream) {
            return ContentVerification.fingerprint(in);
        } catch (IOException e) {
            throw new FileAccessError(failureMessage);
        }
    }

    static long copyStream(InputStream in, OutputStream out, long len) throws IOException {
        if (len == 0) {
            return 0;
        }
        byte[] buffer = new byte[BUFFER_SIZE];
        boolean knownLength = len >= 0;
        long remaining = len;
        long copied = 0;
        while (!knownLength || remaining > 0) {
            int maxRead = knownLength ? (int) Math.min(buffer.length, remaining) : buffer.length;
            int read = in.read(buffer, 0, maxRead);
            if (read == -1) {
                if (knownLength && remaining > 0) {
                    throw new IOException("Unexpected end of stream with " + remaining + " bytes remaining");
                }
                return copied;
            }
            if (read == 0) {
                // Defensive fallback for InputStreams that return 0 without blocking.
                int single = in.read();
                if (single == -1) {
                    if (knownLength && remaining > 0) {
                        throw new IOException("Unexpected end of stream with " + remaining + " bytes remaining");
                    }
                    return copied;
                }
                out.write(single);
                copied++;
                if (knownLength) {
                    remaining--;
                }
                continue;
            }
            out.write(buffer, 0, read);
            copied += read;
            if (knownLength) {
                remaining -= read;
            }
        }
        return copied;
    }

    public SafFileItem createFile(Uri uri, String name, String mimeType) {
        DocumentFile parent = treeWalk(uri, true);
        if (parent == null) {
            throw new ItemNotFoundException();
        }
        DocumentFile file = parent.createFile(mimeType, name);
        if (file == null) {
            throw new FileAccessError();
        }

        return new SafFileItem(file);
    }

    @Override
    public SafFileItem createFile(Uri uri, String name, String mimeType, InputStream content, long len) {
        SafFileItem item = createFile(uri, name, mimeType);
        try {
            writeDocument(item.getFile().getUri(), content, len);
        } catch (RuntimeException e) {
            deleteQuietly(item.getFile());
            throw e;
        }
        return item;
    }

    @Override
    public void createDirectory(Uri uri) {
        // TODO: technically a WebDAV violation (fail with 409 Conflict missing)
        //  https://tools.ietf.org/html/rfc4918#section-9.3
        DocumentFile file = treeCreate(uri);
        if (null == file) {
            throw new FileAccessError();
        }
    }

    @Override
    public void deleteItem(Uri uri) {
        DocumentFile file = treeWalk(uri, false);
        if (file == null) {
            throw new ItemNotFoundException();
        } else if (!file.delete()) {
            throw new FileAccessError();
        }
    }

    @Override
    public void copyItem(Uri srcUri, Uri dstUri) {
        if (sameItemUri(srcUri, dstUri)) {
            throw new FileAccessError();
        }
        DocumentFile srcFile = treeWalk(srcUri, false);
        if (srcFile == null || !srcFile.exists()) {
            throw new ItemNotFoundException();
        }
        if (srcFile.isDirectory()) {
            copyDirectory(srcUri, dstUri, srcFile);
        } else {
            copyFile(srcFile, dstUri);
        }
    }

    private void copyFile(DocumentFile srcFile, Uri dstUri) {
        DocumentFile existingDestination = treeWalk(dstUri, false);
        if (existingDestination != null && existingDestination.exists()) {
            if (existingDestination.isDirectory()) {
                throw new ItemExistsException();
            }
            copyFileReplacingDestination(srcFile, dstUri, existingDestination);
            return;
        }

        SafFileItem createdDestination = null;
        try (InputStream srcStream = openSourceStream(srcFile)) {
            createdDestination = createFile(dstUri, displayName(dstUri), srcFile.getType());
            writeDocument(createdDestination.getFile().getUri(), srcStream, -1L);
        } catch (IOException e) {
            if (createdDestination != null) {
                deleteQuietly(createdDestination.getFile());
            }
            throw new FileAccessError(e);
        } catch (RuntimeException e) {
            if (createdDestination != null) {
                deleteQuietly(createdDestination.getFile());
            }
            throw e;
        }
    }

    private ContentVerification.Fingerprint stageCopy(DocumentFile srcFile, Uri stagingUri,
                                                       String stagingName) {
        try (InputStream srcStream = openSourceStream(srcFile)) {
            SafFileItem stagingItem = createFile(stagingUri, stagingName, srcFile.getType());
            ContentVerification.Fingerprint expected =
                    writeDocument(stagingItem.getFile().getUri(), srcStream, -1L);
            DocumentFile staging = treeWalk(stagingUri, false);
            if (!isExpected(staging, stagingName)) {
                throw new FileAccessError("Could not verify staged copy");
            }
            verifyDocumentContent(staging, expected, "Staged copy content verification failed");
            return expected;
        } catch (IOException e) {
            cleanupStaging(stagingUri);
            throw new FileAccessError(e);
        } catch (RuntimeException e) {
            cleanupStaging(stagingUri);
            throw e;
        }
    }

    private void copyFileReplacingDestination(DocumentFile srcFile, Uri dstUri,
                                               DocumentFile existingDestination) {
        if (srcFile.isDirectory() || existingDestination.isDirectory()) {
            throw new ItemExistsException();
        }
        String targetName = displayName(dstUri);
        if (targetName == null || targetName.isEmpty()) {
            throw new FileAccessError();
        }
        String stagingName = uniqueSiblingName(dstUri, "copy");
        Uri stagingUri = siblingUri(dstUri, stagingName);
        String backupName = uniqueSiblingName(dstUri, "backup");
        Uri backupUri = siblingUri(dstUri, backupName);
        ContentVerification.Fingerprint expectedOriginal = fingerprintDocument(
                existingDestination, "Could not verify existing destination before replacement");
        ContentVerification.Fingerprint expected = stageCopy(srcFile, stagingUri, stagingName);
        boolean backupCreated = false;
        boolean targetRenamed = false;
        DocumentFile newContentHandle = null;
        try {
            DocumentFile staging = treeWalk(stagingUri, false);
            if (!isExpected(staging, stagingName)) {
                throw new FileAccessError("Could not verify staged copy");
            }
            verifyDocumentContent(staging, expected, "Staged copy content verification failed");

            if (!existingDestination.renameTo(backupName)) {
                throw new FileAccessError("Could not stage existing destination for safe replacement");
            }
            backupCreated = true;
            DocumentFile backup = treeWalk(backupUri, false);
            if (!isExpected(backup, backupName)) {
                throw new FileAccessError("Could not verify existing destination backup");
            }
            verifyDocumentContent(backup, expectedOriginal,
                    "Existing destination backup content verification failed");

            newContentHandle = treeWalk(stagingUri, false);
            if (!isExpected(newContentHandle, stagingName) || !newContentHandle.renameTo(targetName)) {
                throw new FileAccessError("Could not move staged copy into place");
            }
            targetRenamed = true;
            DocumentFile replaced;
            try {
                replaced = treeWalk(dstUri, false);
            } catch (RuntimeException e) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            if (!isExpected(replaced, targetName)) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            verifyDocumentContent(replaced, expected,
                    "Replaced destination content verification failed");

            FileAccessError backupCleanup = deleteReplacementBackup(backupUri, backupName);
            if (backupCleanup != null) {
                backupCreated = true;
                throw backupCleanup;
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackDestinationReplacement(dstUri, targetName,
                    stagingUri, stagingName, backupUri, backupName,
                    existingDestination, newContentHandle,
                    backupCreated, targetRenamed, expected, expectedOriginal);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private static final class PreservedContent {
        final Uri uri;
        final String name;
        final DocumentFile handle;

        PreservedContent(Uri uri, String name, DocumentFile handle) {
            this.uri = uri;
            this.name = name;
            this.handle = handle;
        }
    }

    private FileAccessError rollbackDestinationReplacement(
            Uri dstUri, String targetName, Uri stagingUri, String stagingName,
            Uri backupUri, String backupName, DocumentFile backupHandle,
            DocumentFile newContentHandle, boolean backupCreated, boolean targetRenamed,
            ContentVerification.Fingerprint expectedNew,
            ContentVerification.Fingerprint expectedOriginal) {
        dstUri = normalizeTreeUri(dstUri);
        stagingUri = normalizeTreeUri(stagingUri);
        backupUri = normalizeTreeUri(backupUri);
        Presence backupProbe = probeBackupForRollback(backupUri, backupName, backupCreated);
        boolean backupMissing = backupCreated && backupProbe == Presence.ABSENT;
        boolean backupConfirmed = backupProbe == Presence.PRESENT;
        FileAccessError recoveryFailure = null;
        PreservedContent preserved = null;
        if (backupMissing) {
            recoveryFailure = new FileAccessError(
                    "Previous destination backup is missing at " + backupUri
                            + "; current content preserved at " + dstUri);
        } else if (backupConfirmed) {
            DocumentFile target;
            try {
                target = treeWalk(dstUri, false);
            } catch (RuntimeException e) {
                recoveryFailure = new FileAccessError(
                        "Could not determine destination state at " + dstUri
                                + "; previous destination backup remains at " + backupUri);
                target = null;
            }
            boolean targetPresent = false;
            if (recoveryFailure == null && target != null) {
                try {
                    targetPresent = target.exists();
                } catch (RuntimeException e) {
                    recoveryFailure = new FileAccessError(
                            "Could not determine destination state at " + dstUri
                                    + "; previous destination backup remains at " + backupUri);
                }
            }
            if (recoveryFailure == null && targetPresent) {
                boolean knownReplacement = targetRenamed;
                if (!knownReplacement && expectedNew != null) {
                    knownReplacement = contentMatches(target, expectedNew);
                }
                if (!knownReplacement) {
                    recoveryFailure = new FileAccessError(
                            "Destination content remains at " + dstUri
                                    + "; previous destination backup remains at " + backupUri);
                } else {
                    preserved = preserveReplacementTarget(dstUri, targetName);
                    if (preserved == null) {
                        recoveryFailure = new FileAccessError(
                                "Could not vacate replacement destination " + dstUri
                                        + "; previous destination backup remains at " + backupUri);
                    }
                }
            }
            if (recoveryFailure == null) {
                DocumentFile targetNow;
                try {
                    targetNow = treeWalk(dstUri, false);
                    if (targetNow == null || !targetNow.exists()) {
                        if (restoreBackup(backupHandle, backupUri, backupName,
                                dstUri, targetName, expectedOriginal)) {
                            backupConfirmed = false;
                        } else {
                            restorePreservedIfTargetMissing(preserved, dstUri, targetName);
                            recoveryFailure = new FileAccessError(
                                    "Could not restore previous destination; backup remains at "
                                            + backupUri
                                            + (preserved != null
                                            ? "; replacement content preserved at " + preserved.uri
                                            : ""));
                        }
                    } else {
                        recoveryFailure = new FileAccessError(
                                "Previous destination remains at backup " + backupUri
                                        + " because destination " + dstUri
                                        + " could not be removed");
                    }
                } catch (RuntimeException e) {
                    recoveryFailure = new FileAccessError(
                            "Could not confirm destination state at " + dstUri
                                    + "; previous destination backup remains at " + backupUri);
                }
            }
            if (recoveryFailure == null && preserved != null) {
                if (!deletePreservedContent(preserved)) {
                    recoveryFailure = new FileAccessError(
                            "Previous destination restored, but replacement content remains at "
                                    + preserved.uri);
                }
            }
        } else if (backupProbe == Presence.UNKNOWN) {
            recoveryFailure = new FileAccessError(
                    "Could not determine whether previous destination backup exists at "
                            + backupUri + "; current content preserved at " + dstUri);
        }
        return finishReplacementRollback(recoveryFailure, stagingUri, stagingName,
                newContentHandle, targetName, backupName);
    }

    private PreservedContent preserveReplacementTarget(Uri dstUri, String targetName) {
        DocumentFile target;
        try {
            target = treeWalk(dstUri, false);
            if (target == null || !target.exists()) {
                return null;
            }
        } catch (RuntimeException e) {
            return null;
        }
        String preserveName = uniqueSiblingName(dstUri, "rollback");
        Uri preserveUri = siblingUri(dstUri, preserveName);
        try {
            target.renameTo(preserveName);
        } catch (RuntimeException ignored) {
            // Re-probe below; never delete the target as a fallback.
        }
        try {
            DocumentFile dstProbe = treeWalk(dstUri, false);
            DocumentFile preservedProbe = treeWalk(preserveUri, false);
            if (isExpected(preservedProbe, preserveName)
                    && (dstProbe == null || !dstProbe.exists())) {
                return new PreservedContent(preserveUri, preserveName, preservedProbe);
            }
            if ((dstProbe == null || !dstProbe.exists())
                    && target.exists() && target.getName() != null
                    && !targetName.equals(target.getName())) {
                Uri uri = target.getUri() != null ? target.getUri() : preserveUri;
                return new PreservedContent(uri, target.getName(), target);
            }
        } catch (RuntimeException ignored) {
            // Never assume preservation succeeded when a probe failed.
        }
        return null;
    }

    private boolean deletePreservedContent(PreservedContent preserved) {
        if (preserved == null) {
            return true;
        }
        DocumentFile candidate = preserved.handle;
        try {
            if (candidate != null && candidate.exists()) {
                candidate.delete();
            }
        } catch (RuntimeException ignored) {
            // Fall through to re-probe; never assume deletion succeeded.
        }
        try {
            DocumentFile probe = treeWalk(preserved.uri, false);
            if (probe != null && probe.exists()) {
                return false;
            }
            if (candidate != null && candidate.exists()) {
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void restorePreservedIfTargetMissing(PreservedContent preserved,
                                                 Uri dstUri, String targetName) {
        if (preserved == null) {
            return;
        }
        try {
            DocumentFile targetNow = treeWalk(dstUri, false);
            if (targetNow != null && targetNow.exists()) {
                return;
            }
            DocumentFile candidate = preserved.handle;
            if (candidate == null || !candidate.exists()) {
                candidate = treeWalk(preserved.uri, false);
            }
            if (candidate == null || !candidate.exists()) {
                return;
            }
            candidate.renameTo(targetName);
        } catch (RuntimeException ignored) {
            // Both the preserved and backup content remain for manual recovery.
        }
    }

    private void cleanupAutoRenamedNewContent(DocumentFile newContentHandle,
                                              String targetName, String backupName) {
        try {
            if (newContentHandle == null || !newContentHandle.exists()) {
                return;
            }
            String name = newContentHandle.getName();
            if (name == null || targetName.equals(name) || backupName.equals(name)) {
                return;
            }
            newContentHandle.delete();
        } catch (RuntimeException ignored) {
            // Preserve unresolvable auto-renamed content rather than touching the restored target.
        }
    }

    private boolean restoreBackup(DocumentFile backupHandle, Uri backupUri, String backupName,
                                  Uri dstUri, String targetName,
                                  ContentVerification.Fingerprint expectedOriginal) {
        backupUri = normalizeTreeUri(backupUri);
        dstUri = normalizeTreeUri(dstUri);
        DocumentFile backup = null;
        try {
            backup = treeWalk(backupUri, false);
        } catch (RuntimeException ignored) {
            // Treat a failed probe as unconfirmed; never delete or overwrite current content.
        }
        DocumentFile candidate = null;
        try {
            candidate = isExpected(backup, backupName) ? backup : null;
            if (candidate == null && isExpected(backupHandle, backupName)) {
                candidate = backupHandle;
            }
            if (candidate == null && backup != null && backup.exists()) {
                candidate = backup;
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        if (candidate == null) {
            return false;
        }
        try {
            candidate.renameTo(targetName);
        } catch (RuntimeException ignored) {
            // Re-probe below in case the rename completed before throwing.
        }
        DocumentFile restored;
        try {
            restored = treeWalk(dstUri, false);
            if (!isExpected(restored, targetName)) {
                return false;
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        if (expectedOriginal != null) {
            try {
                verifyDocumentContent(restored, expectedOriginal,
                        "Restored destination content verification failed");
            } catch (RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    private boolean contentMatches(DocumentFile file, ContentVerification.Fingerprint expected) {
        try {
            verifyDocumentContent(file, expected, "Content does not match");
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private FileAccessError deleteReplacementBackup(Uri backupUri, String backupName) {
        backupUri = normalizeTreeUri(backupUri);
        Presence before = presence(backupUri, backupName);
        if (before == Presence.ABSENT) {
            return new FileAccessError(
                    "Previous destination backup is missing at " + backupUri);
        }
        if (before == Presence.UNKNOWN) {
            return new FileAccessError(
                    "Could not determine previous destination backup state at " + backupUri);
        }
        DocumentFile backup;
        try {
            backup = treeWalk(backupUri, false);
        } catch (RuntimeException e) {
            return new FileAccessError(
                    "Could not remove previous destination backup at " + backupUri);
        }
        if (backup == null) {
            return new FileAccessError(
                    "Could not confirm previous destination backup state at " + backupUri);
        }
        try {
            backup.delete();
        } catch (RuntimeException ignored) {
            // Always post-probe below; provider delete results are not authoritative.
        }
        Presence after = presence(backupUri, backupName);
        if (after == Presence.ABSENT) {
            return null;
        }
        if (after == Presence.PRESENT) {
            return new FileAccessError(
                    "Previous destination backup remains at " + backupUri);
        }
        return new FileAccessError(
                "Could not determine whether previous destination backup was removed at "
                        + backupUri);
    }

    private FileAccessError cleanupStagingChecked(Uri stagingUri, String stagingName) {
        stagingUri = normalizeTreeUri(stagingUri);
        Presence presence = presence(stagingUri, stagingName);
        if (presence == Presence.ABSENT) {
            return null;
        }
        if (presence == Presence.UNKNOWN) {
            return new FileAccessError(
                    "Could not confirm cleanup of temporary file at " + stagingUri);
        }
        DocumentFile staging;
        try {
            staging = treeWalk(stagingUri, false);
        } catch (RuntimeException e) {
            return new FileAccessError(
                    "Could not confirm cleanup of temporary file at " + stagingUri);
        }
        if (staging == null) {
            return null;
        }
        try {
            staging.delete();
        } catch (RuntimeException ignored) {
            // Never trust delete() results; always post-probe below.
        }
        Presence afterDelete = presence(stagingUri, stagingName);
        if (afterDelete == Presence.ABSENT) {
            return null;
        }
        if (afterDelete == Presence.UNKNOWN) {
            return new FileAccessError(
                    "Could not confirm cleanup of temporary file at " + stagingUri);
        }
        return new FileAccessError("Temporary file remains at " + stagingUri);
    }

    private void cleanupStaging(Uri stagingUri) {
        stagingUri = normalizeTreeUri(stagingUri);
        try {
            Presence present = presence(stagingUri, null);
            if (present != Presence.PRESENT) {
                return;
            }
            DocumentFile staging = treeWalk(stagingUri, false);
            if (staging != null && staging.exists()) {
                deleteQuietly(staging);
            }
        } catch (RuntimeException ignored) {
            // Best effort cleanup; the caller reports the original failure.
        }
    }

    private void copyDirectory(Uri srcUri, Uri dstUri, DocumentFile srcDir) {
        if (treeWalk(dstUri, false) != null) {
            throw new ItemExistsException();
        }
        createDirectory(dstUri);
        DocumentFile dstDir = treeWalk(dstUri, false);
        if (dstDir == null || !dstDir.exists()) {
            throw new FileAccessError();
        }
        try {
            DocumentFile[] children = srcDir.listFiles();
            if (children == null) {
                throw new FileAccessError("Could not list source directory");
            }
            for (DocumentFile child : children) {
                String name = child.getName();
                if (name == null || name.isEmpty()) {
                    throw new FileAccessError("Directory entry without a name");
                }
                copyItem(appendChildUri(srcUri, name), appendChildUri(dstUri, name));
            }
            verifyDirectoryInventory(srcDir, dstUri);
        } catch (RuntimeException e) {
            deleteQuietly(dstDir);
            throw e;
        }
    }

    private void verifyDirectoryInventory(DocumentFile srcDir, Uri dstUri) {
        DocumentFile dstDir = treeWalk(dstUri, false);
        if (dstDir == null || !dstDir.exists() || !dstDir.isDirectory()) {
            throw new FileAccessError("Copied directory is missing");
        }
        DocumentFile[] srcChildren = srcDir.listFiles();
        DocumentFile[] dstChildren = dstDir.listFiles();
        if (srcChildren == null || dstChildren == null) {
            throw new FileAccessError("Could not verify directory listing");
        }
        Set<String> srcNames = childNames(srcChildren);
        Set<String> dstNames = childNames(dstChildren);
        if (!srcNames.equals(dstNames)) {
            throw new FileAccessError("Directory copy is incomplete");
        }
    }

    private static Set<String> childNames(DocumentFile[] children) {
        Set<String> names = new HashSet<>();
        for (DocumentFile child : children) {
            String name = child.getName();
            if (name == null || name.isEmpty()) {
                throw new FileAccessError("Directory entry without a name");
            }
            if (!names.add(name)) {
                throw new FileAccessError("Duplicate directory entry: " + name);
            }
        }
        return names;
    }

    private Set<String> directoryInventory(DocumentFile dir) {
        Set<String> inventory = new HashSet<>();
        collectDirectoryInventory(dir, "", inventory);
        return inventory;
    }

    private void collectDirectoryInventory(DocumentFile dir, String prefix,
                                           Set<String> inventory) {
        DocumentFile[] children = dir.listFiles();
        if (children == null) {
            throw new FileAccessError("Could not list directory for verification");
        }
        for (DocumentFile child : children) {
            String name = child.getName();
            if (name == null || name.isEmpty()) {
                throw new FileAccessError("Directory entry without a name");
            }
            String path = prefix.isEmpty() ? name : prefix + "/" + name;
            if (!inventory.add(path)) {
                throw new FileAccessError("Duplicate directory entry: " + path);
            }
            if (child.isDirectory()) {
                collectDirectoryInventory(child, path, inventory);
            }
        }
    }

    private InputStream openSourceStream(DocumentFile srcFile) {
        InputStream stream = readFile(new SafFileItem(srcFile));
        if (stream == null) {
            throw new FileAccessError();
        }
        return stream;
    }

    @Override
    public void moveItem(Uri srcUri, Uri dstUri) {
        DocumentFile srcFile = treeWalk(srcUri, false);
        if (srcFile == null || !srcFile.exists()) {
            throw new ItemNotFoundException();
        }
        if (sameItemUri(srcUri, dstUri)) {
            return;
        }
        if (sameParentUri(srcUri, dstUri)) {
            renameItem(srcUri, dstUri);
            return;
        }
        boolean sourceIsDirectory = srcFile.isDirectory();
        if (sourceIsDirectory) {
            copyItem(srcUri, dstUri);
            DocumentFile destination = treeWalk(dstUri, false);
            if (destination == null || !destination.exists()) {
                throw new FileAccessError();
            }
            verifyDirectoryInventory(srcFile, dstUri);
            deleteSourceAfterMove(srcUri);
            return;
        }
        DocumentFile existingDestination = treeWalk(dstUri, false);
        if (existingDestination != null && existingDestination.exists()) {
            if (existingDestination.isDirectory()) {
                throw new ItemExistsException();
            }
            moveFileReplacingDestination(srcFile, srcUri, dstUri, existingDestination);
            return;
        }
        copyItem(srcUri, dstUri);
        DocumentFile destination = treeWalk(dstUri, false);
        if (destination == null || !destination.exists()) {
            throw new FileAccessError();
        }
        deleteSourceAfterMove(srcUri);
    }

    private void deleteSourceAfterMove(Uri srcUri) {
        DocumentFile sourceAfterCopy = treeWalk(srcUri, false);
        if (sourceAfterCopy == null || !sourceAfterCopy.exists()) {
            throw new ItemNotFoundException();
        }
        if (!sourceAfterCopy.delete()) {
            throw new FileAccessError();
        }
    }

    private void moveFileReplacingDestination(DocumentFile srcFile, Uri srcUri, Uri dstUri,
                                              DocumentFile existingDestination) {
        if (srcFile.isDirectory() || existingDestination.isDirectory()) {
            throw new ItemExistsException();
        }
        String sourceName = srcFile.getName();
        if (sourceName == null || sourceName.isEmpty()) {
            sourceName = displayName(srcUri);
        }
        String targetName = displayName(dstUri);
        if (sourceName == null || sourceName.isEmpty()
                || targetName == null || targetName.isEmpty()) {
            throw new FileAccessError();
        }
        String stagingName = uniqueSiblingName(dstUri, "copy");
        Uri stagingUri = siblingUri(dstUri, stagingName);
        String backupName = uniqueSiblingName(dstUri, "backup");
        Uri backupUri = siblingUri(dstUri, backupName);
        ContentVerification.Fingerprint expectedOriginal = fingerprintDocument(
                existingDestination, "Could not verify existing destination before replacement");
        ContentVerification.Fingerprint expected = stageCopy(srcFile, stagingUri, stagingName);
        boolean backupCreated = false;
        boolean targetRenamed = false;
        DocumentFile newContentHandle = null;
        try {
            DocumentFile staging = treeWalk(stagingUri, false);
            if (!isExpected(staging, stagingName)) {
                throw new FileAccessError("Could not verify staged copy");
            }
            verifyDocumentContent(staging, expected, "Staged copy content verification failed");

            if (!existingDestination.renameTo(backupName)) {
                throw new FileAccessError("Could not stage existing destination for safe replacement");
            }
            backupCreated = true;
            DocumentFile backup = treeWalk(backupUri, false);
            if (!isExpected(backup, backupName)) {
                throw new FileAccessError("Could not verify existing destination backup");
            }
            verifyDocumentContent(backup, expectedOriginal,
                    "Existing destination backup content verification failed");

            newContentHandle = treeWalk(stagingUri, false);
            if (!isExpected(newContentHandle, stagingName) || !newContentHandle.renameTo(targetName)) {
                throw new FileAccessError("Could not move staged copy into place");
            }
            targetRenamed = true;
            DocumentFile replaced;
            try {
                replaced = treeWalk(dstUri, false);
            } catch (RuntimeException e) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            if (!isExpected(replaced, targetName)) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            verifyDocumentContent(replaced, expected,
                    "Replaced destination content verification failed");

            deleteSourceAfterMove(srcUri);

            FileAccessError backupCleanup = deleteReplacementBackup(backupUri, backupName);
            if (backupCleanup != null) {
                backupCreated = true;
                throw backupCleanup;
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackMoveFileReplacement(
                    srcUri, sourceName, dstUri, targetName,
                    stagingUri, stagingName, backupUri, backupName,
                    existingDestination, newContentHandle,
                    backupCreated, targetRenamed, expected, expectedOriginal);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private FileAccessError rollbackMoveFileReplacement(
            Uri sourceUri, String sourceName, Uri targetUri, String targetName,
            Uri stagingUri, String stagingName, Uri backupUri, String backupName,
            DocumentFile backupHandle, DocumentFile newContentHandle,
            boolean backupCreated, boolean targetRenamed,
            ContentVerification.Fingerprint expectedNew,
            ContentVerification.Fingerprint expectedOriginal) {
        sourceUri = normalizeTreeUri(sourceUri);
        targetUri = normalizeTreeUri(targetUri);
        stagingUri = normalizeTreeUri(stagingUri);
        backupUri = normalizeTreeUri(backupUri);
        Presence backupProbe = probeBackupForRollback(backupUri, backupName, backupCreated);
        boolean backupMissing = backupCreated && backupProbe == Presence.ABSENT;
        boolean backupConfirmed = backupProbe == Presence.PRESENT;
        FileAccessError recoveryFailure = null;

        DocumentFile sourceNow = null;
        boolean sourceProbeFailed = false;
        boolean sourcePresent = false;
        try {
            sourceNow = treeWalk(sourceUri, false);
            sourcePresent = sourceNow != null && sourceNow.exists();
        } catch (RuntimeException e) {
            sourceProbeFailed = true;
        }
        boolean sourceSafe = false;
        if (!sourceProbeFailed && sourcePresent) {
            try {
                sourceSafe = sourceName != null && sourceName.equals(sourceNow.getName())
                        && contentMatches(sourceNow, expectedNew);
            } catch (RuntimeException e) {
                sourceProbeFailed = true;
                sourceSafe = false;
            }
        }
        if (!sourceSafe && !sourceProbeFailed) {
            boolean sourceMissing = !sourcePresent;
            if (sourceMissing) {
                DocumentFile targetNow = null;
                boolean targetAvailable = false;
                try {
                    targetNow = treeWalk(targetUri, false);
                    targetAvailable = targetNow != null && targetNow.exists();
                } catch (RuntimeException e) {
                    targetAvailable = false;
                }
                if (targetAvailable && contentMatches(targetNow, expectedNew)) {
                    try {
                        copyItem(targetUri, sourceUri);
                    } catch (RuntimeException ignored) {
                        // Source remains unavailable; the replacement content is kept at target.
                    }
                    try {
                        DocumentFile restoredSource = treeWalk(sourceUri, false);
                        sourceSafe = isExpected(restoredSource, sourceName)
                                && contentMatches(restoredSource, expectedNew);
                    } catch (RuntimeException ignored) {
                        sourceSafe = false;
                    }
                }
            }
        }
        if (!sourceSafe) {
            DocumentFile targetNow = null;
            boolean targetProbeFailed = false;
            try {
                targetNow = treeWalk(targetUri, false);
            } catch (RuntimeException e) {
                targetProbeFailed = true;
            }
            boolean targetPresent = false;
            if (!targetProbeFailed && targetNow != null) {
                try {
                    targetPresent = targetNow.exists();
                } catch (RuntimeException e) {
                    targetProbeFailed = true;
                }
            }
            if (backupConfirmed) {
                if (targetProbeFailed) {
                    recoveryFailure = new FileAccessError(
                            "Could not restore moved source " + sourceUri
                                    + "; could not inspect destination " + targetUri
                                    + "; previous destination backup remains at " + backupUri);
                } else if (!targetPresent) {
                    if (restoreBackup(backupHandle, backupUri, backupName,
                            targetUri, targetName, expectedOriginal)) {
                        backupConfirmed = false;
                        recoveryFailure = new FileAccessError(
                                "Could not restore moved source " + sourceUri
                                        + "; previous destination restored at " + targetUri);
                    } else {
                        recoveryFailure = new FileAccessError(
                                "Could not restore moved source " + sourceUri
                                        + "; previous destination backup remains at " + backupUri
                                        + "; destination is absent at " + targetUri);
                    }
                } else {
                    boolean knownReplacement = targetRenamed
                            || (expectedNew != null && contentMatches(targetNow, expectedNew));
                    if (!knownReplacement) {
                        recoveryFailure = new FileAccessError(
                                "Could not restore moved source " + sourceUri
                                        + "; destination content remains at " + targetUri
                                        + "; previous destination backup remains at " + backupUri);
                    } else {
                        PreservedContent preserved =
                                preserveReplacementTarget(targetUri, targetName);
                        if (preserved == null) {
                            recoveryFailure = new FileAccessError(
                                    "Could not restore moved source " + sourceUri
                                            + "; could not preserve replacement destination "
                                            + targetUri
                                            + "; previous destination backup remains at "
                                            + backupUri);
                        } else if (restoreBackup(backupHandle, backupUri, backupName,
                                targetUri, targetName, expectedOriginal)) {
                            backupConfirmed = false;
                            recoveryFailure = new FileAccessError(
                                    "Could not restore moved source " + sourceUri
                                            + "; previous destination restored at " + targetUri
                                            + "; replacement content preserved at "
                                            + preserved.uri);
                        } else {
                            restorePreservedIfTargetMissing(preserved, targetUri, targetName);
                            recoveryFailure = new FileAccessError(
                                    "Could not restore moved source " + sourceUri
                                            + "; could not restore previous destination; backup "
                                            + "remains at " + backupUri
                                            + "; replacement content preserved at "
                                            + preserved.uri);
                        }
                    }
                }
            } else {
                String targetLocation = targetProbeFailed
                        ? targetUri + " (state unknown)"
                        : targetPresent ? targetUri.toString() : targetUri + " (absent)";
                String backupLocation = backupMissing
                        ? "; previous destination backup is missing at " + backupUri
                        : backupProbe == Presence.UNKNOWN
                        ? "; previous destination backup state is unknown at " + backupUri : "";
                recoveryFailure = new FileAccessError(
                        "Could not restore moved source " + sourceUri
                                + "; preserved content remains at " + targetLocation
                                + backupLocation);
            }
        } else if (backupMissing) {
            recoveryFailure = new FileAccessError(
                    "Previous destination backup is missing at " + backupUri
                            + "; current content preserved at " + targetUri);
        } else if (backupConfirmed) {
            DocumentFile targetNow;
            try {
                targetNow = treeWalk(targetUri, false);
            } catch (RuntimeException e) {
                recoveryFailure = new FileAccessError(
                        "Could not inspect destination " + targetUri
                                + "; previous destination backup remains at " + backupUri);
                targetNow = null;
            }
            if (recoveryFailure != null) {
                // Keep the destination and previous backup untouched on a failed probe.
            } else if (targetNow != null && targetNow.exists()) {
                boolean knownReplacement = targetRenamed
                        || (expectedNew != null && contentMatches(targetNow, expectedNew));
                if (!knownReplacement) {
                    recoveryFailure = new FileAccessError(
                            "Destination content remains at " + targetUri
                                    + "; previous destination backup remains at " + backupUri);
                } else {
                    PreservedContent preserved = preserveReplacementTarget(targetUri, targetName);
                    if (preserved == null) {
                        recoveryFailure = new FileAccessError(
                                "Could not preserve replacement destination " + targetUri
                                        + "; previous destination backup remains at " + backupUri);
                    } else if (restoreBackup(backupHandle, backupUri, backupName,
                            targetUri, targetName, expectedOriginal)) {
                        backupConfirmed = false;
                        if (!deletePreservedContent(preserved)) {
                            recoveryFailure = new FileAccessError(
                                    "Previous destination restored, but replacement content remains at "
                                            + preserved.uri);
                        }
                    } else {
                        recoveryFailure = new FileAccessError(
                                "Could not restore previous destination; backup remains at "
                                        + backupUri + "; replacement content preserved at "
                                        + preserved.uri);
                        restorePreservedIfTargetMissing(preserved, targetUri, targetName);
                    }
                }
            } else if (restoreBackup(backupHandle, backupUri, backupName,
                    targetUri, targetName, expectedOriginal)) {
                backupConfirmed = false;
            } else {
                recoveryFailure = new FileAccessError(
                        "Could not restore previous destination; backup remains at " + backupUri);
            }
        } else if (backupProbe == Presence.UNKNOWN) {
            recoveryFailure = new FileAccessError(
                    "Could not determine whether previous destination backup exists at "
                            + backupUri + "; current content preserved at " + targetUri
                            + "; source preserved at " + sourceUri);
        }
        return finishReplacementRollback(recoveryFailure, stagingUri, stagingName,
                newContentHandle, targetName, backupName);
    }

    private FileAccessError finishReplacementRollback(
            FileAccessError recoveryFailure, Uri stagingUri, String stagingName,
            DocumentFile newContentHandle, String targetName, String backupName) {
        if (recoveryFailure != null) {
            FileAccessError failure = recoveryFailure;
            String autoRenamedLocation = autoRenamedNewContentLocation(
                    newContentHandle, targetName, backupName, stagingName);
            if (autoRenamedLocation != null) {
                failure = appendFailure(failure,
                        "Auto-renamed replacement content retained at " + autoRenamedLocation);
            }
            Presence stagingProbe = presence(stagingUri, stagingName);
            if (stagingProbe == Presence.PRESENT) {
                return appendFailure(failure,
                        "Temporary staged copy retained at " + stagingUri);
            }
            if (stagingProbe == Presence.UNKNOWN) {
                return appendFailure(failure,
                        "Temporary staged copy state is unknown at " + stagingUri);
            }
            return failure;
        }
        FileAccessError cleanupFailure = cleanupStagingChecked(stagingUri, stagingName);
        if (cleanupFailure != null) {
            return cleanupFailure;
        }
        cleanupAutoRenamedNewContent(newContentHandle, targetName, backupName);
        return null;
    }

    private String autoRenamedNewContentLocation(DocumentFile newContentHandle,
                                                 String targetName, String backupName,
                                                 String stagingName) {
        if (newContentHandle == null) {
            return null;
        }
        String name;
        try {
            name = newContentHandle.getName();
        } catch (RuntimeException e) {
            return "unknown";
        }
        if (name == null || targetName.equals(name) || backupName.equals(name)
                || stagingName.equals(name)) {
            return null;
        }
        Uri uri;
        try {
            uri = newContentHandle.getUri();
        } catch (RuntimeException e) {
            uri = null;
        }
        String location = uri != null ? uri.toString() : name;
        try {
            if (!newContentHandle.exists()) {
                return null;
            }
        } catch (RuntimeException e) {
            return location + " (state unknown)";
        }
        return location;
    }

    @Override
    public void renameItem(Uri item, Uri target) {
        DocumentFile srcFile;
        DocumentFile existing;
        try {
            srcFile = treeWalk(item, false);
        } catch (RuntimeException e) {
            throw new FileAccessError("Could not inspect item before rename");
        }
        if (srcFile == null || !srcFile.exists()) {
            throw new ItemNotFoundException();
        }
        if (sameItemUri(item, target)) {
            return;
        }
        if (!sameParentUri(item, target)) {
            moveItem(item, target);
            return;
        }
        String targetName = displayName(target);
        if (targetName == null || targetName.isEmpty()) {
            throw new FileAccessError();
        }
        try {
            existing = treeWalk(target, false);
        } catch (RuntimeException e) {
            throw new FileAccessError("Could not inspect destination before rename");
        }
        if (existing != null && existing.exists()) {
            if (existing.getUri() != null && existing.getUri().equals(srcFile.getUri())) {
                return;
            }
            if (srcFile.isDirectory() || existing.isDirectory()) {
                throw new ItemExistsException();
            }
            renameItemReplacingDestination(srcFile, item, target, existing, targetName);
            return;
        }
        String sourceName = srcFile.getName();
        if (sourceName == null || sourceName.isEmpty()) {
            sourceName = displayName(item);
        }
        boolean sourceIsDirectory = srcFile.isDirectory();
        ContentVerification.Fingerprint expected = null;
        Set<String> sourceInventory = null;
        if (!sourceIsDirectory) {
            expected = fingerprintDocument(srcFile,
                    "Could not verify source content before rename");
        } else {
            sourceInventory = directoryInventory(srcFile);
        }
        if (!srcFile.renameTo(targetName)) {
            FileAccessError recovery = rollbackPlainRename(srcFile, item, sourceName, target);
            if (recovery != null) {
                recovery.addSuppressed(new FileAccessError("Rename returned false"));
                throw recovery;
            }
            throw new FileAccessError("Rename returned false");
        }
        DocumentFile renamed;
        try {
            renamed = treeWalk(target, false);
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackPlainRename(srcFile, item, sourceName, target);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw new FileAccessError("Could not verify renamed destination");
        }
        if (!isExpected(renamed, targetName)
                || renamed.isDirectory() != sourceIsDirectory) {
            FileAccessError recovery = rollbackPlainRename(srcFile, item, sourceName, target);
            if (recovery != null) {
                recovery.addSuppressed(new FileAccessError("Renamed destination verification failed"));
                throw recovery;
            }
            throw new FileAccessError();
        }
        try {
            if (!sourceIsDirectory) {
                verifyDocumentContent(renamed, expected,
                        "Renamed destination content verification failed");
            } else if (!sourceInventory.equals(directoryInventory(renamed))) {
                throw new FileAccessError("Renamed directory inventory verification failed");
            }
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackPlainRename(renamed, item, sourceName, target);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private FileAccessError rollbackPlainRename(DocumentFile newContentHandle, Uri sourceUri,
                                               String sourceName, Uri targetUri) {
        sourceUri = normalizeTreeUri(sourceUri);
        targetUri = normalizeTreeUri(targetUri);
        boolean sourceProbeFailed = false;
        try {
            if (isExpected(treeWalk(sourceUri, false), sourceName)) {
                return null;
            }
        } catch (RuntimeException e) {
            sourceProbeFailed = true;
        }
        boolean targetProbeFailed = false;
        DocumentFile candidate = null;
        try {
            candidate = treeWalk(targetUri, false);
        } catch (RuntimeException e) {
            targetProbeFailed = true;
        }
        if (!targetProbeFailed && !exists(candidate)) {
            try {
                if (exists(newContentHandle)) {
                    candidate = newContentHandle;
                }
            } catch (RuntimeException ignored) {
                // Report the state below without touching unverified content.
            }
        }
        if (!exists(candidate)) {
            return new FileAccessError(
                    "Could not restore renamed item; source state is "
                            + (sourceProbeFailed ? "unknown" : "missing") + " at " + sourceUri
                            + (targetProbeFailed
                            ? "; destination state is unknown at " + targetUri : ""));
        }
        try {
            candidate.renameTo(sourceName);
        } catch (RuntimeException ignored) {
            // Preserve the renamed content rather than deleting it.
        }
        boolean restored = false;
        try {
            restored = isExpected(treeWalk(sourceUri, false), sourceName);
        } catch (RuntimeException ignored) {
            restored = false;
        }
        if (restored) {
            return null;
        }
        String stranded = candidate.getUri() != null ? candidate.getUri().toString()
                : targetUri.toString();
        return new FileAccessError(
                "Could not restore renamed item to " + sourceName
                        + "; content remains at " + stranded);
    }

    private static FileAccessError appendFailure(FileAccessError existing, String message) {
        if (existing == null) {
            return new FileAccessError(message);
        }
        FileAccessError combined = new FileAccessError(existing.getMessage() + "; " + message);
        combined.addSuppressed(existing);
        return combined;
    }

    private static boolean exists(DocumentFile file) {
        if (file == null) {
            return false;
        }
        try {
            return file.exists();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void renameItemReplacingDestination(DocumentFile srcFile, Uri sourceUri, Uri targetUri,
                                                DocumentFile existingDestination, String targetName) {
        if (srcFile.isDirectory() || existingDestination.isDirectory()) {
            throw new ItemExistsException();
        }
        String sourceName = srcFile.getName();
        if (sourceName == null || sourceName.isEmpty()) {
            sourceName = displayName(sourceUri);
        }
        if (sourceName == null || sourceName.isEmpty()) {
            throw new FileAccessError();
        }
        ContentVerification.Fingerprint expected =
                fingerprintDocument(srcFile, "Could not verify source content before rename");
        ContentVerification.Fingerprint expectedOriginal = fingerprintDocument(
                existingDestination, "Could not verify existing destination before replacement");
        String backupName = uniqueSiblingName(targetUri, "backup");
        Uri backupUri = siblingUri(targetUri, backupName);
        boolean backupCreated = false;
        boolean sourceRenamed = false;
        DocumentFile renamedHandle = srcFile;
        try {
            if (!existingDestination.renameTo(backupName)) {
                throw new FileAccessError("Provider does not support safe replacement of existing destination");
            }
            backupCreated = true;
            DocumentFile backup = treeWalk(backupUri, false);
            if (!isExpected(backup, backupName)) {
                throw new FileAccessError("Could not verify backup of existing destination");
            }
            verifyDocumentContent(backup, expectedOriginal,
                    "Existing destination backup content verification failed");
            if (!srcFile.renameTo(targetName)) {
                boolean sourceStillOriginal = false;
                try {
                    sourceStillOriginal = isExpected(treeWalk(sourceUri, false), sourceName);
                } catch (RuntimeException ignored) {
                    sourceStillOriginal = false;
                }
                if (!sourceStillOriginal) {
                    sourceRenamed = true;
                }
                throw new FileAccessError("Rename returned false");
            }
            sourceRenamed = true;
            renamedHandle = srcFile;
            DocumentFile renamed = treeWalk(targetUri, false);
            if (!isExpected(renamed, targetName)) {
                throw new FileAccessError("Could not verify renamed destination");
            }
            verifyDocumentContent(renamed, expected, "Renamed destination content verification failed");
            FileAccessError backupCleanup = deleteReplacementBackup(backupUri, backupName);
            if (backupCleanup != null) {
                backupCreated = true;
                throw backupCleanup;
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackRenameReplacement(
                    sourceUri, sourceName, targetUri, targetName,
                    backupUri, backupName, existingDestination, renamedHandle,
                    backupCreated, sourceRenamed, expected, expectedOriginal);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private FileAccessError rollbackRenameReplacement(
            Uri sourceUri, String sourceName, Uri targetUri, String targetName,
            Uri backupUri, String backupName, DocumentFile backupHandle,
            DocumentFile newContentHandle, boolean backupCreated, boolean sourceRenamed,
            ContentVerification.Fingerprint expectedNew,
            ContentVerification.Fingerprint expectedOriginal) {
        sourceUri = normalizeTreeUri(sourceUri);
        targetUri = normalizeTreeUri(targetUri);
        backupUri = normalizeTreeUri(backupUri);
        Presence backupProbe = probeBackupForRollback(backupUri, backupName, backupCreated);
        boolean backupMissing = backupCreated && backupProbe == Presence.ABSENT;
        boolean backupConfirmed = backupProbe == Presence.PRESENT;
        FileAccessError recoveryFailure = null;
        boolean sourceProbeFailed = false;
        boolean sourceSafe = false;
        try {
            sourceSafe = isExpected(treeWalk(sourceUri, false), sourceName);
        } catch (RuntimeException e) {
            sourceProbeFailed = true;
        }
        DocumentFile strandedNewContent = null;
        if (sourceProbeFailed) {
            String backupLocation = backupMissing
                    ? "; previous destination backup is missing at " + backupUri
                    : backupConfirmed
                    ? "; previous destination backup remains at " + backupUri
                    : backupProbe == Presence.UNKNOWN
                    ? "; previous destination backup state is unknown at " + backupUri : "";
            recoveryFailure = new FileAccessError(
                    "Could not determine source state at " + sourceUri
                            + "; current content preserved at " + targetUri
                            + backupLocation);
        } else if (!sourceSafe && !sourceRenamed) {
            String backupLocation = backupMissing
                    ? "; previous destination backup is missing at " + backupUri
                    : backupConfirmed
                    ? "; previous destination backup remains at " + backupUri
                    : backupProbe == Presence.UNKNOWN
                    ? "; previous destination backup state is unknown at " + backupUri : "";
            recoveryFailure = new FileAccessError(
                    "Source content is unavailable at " + sourceUri
                            + backupLocation);
        } else if (!sourceSafe && sourceRenamed) {
            DocumentFile candidate = null;
            try {
                candidate = treeWalk(targetUri, false);
            } catch (RuntimeException ignored) {
                // Probe the handle below; never delete unverified content.
            }
            if (!exists(candidate)) {
                try {
                    if (exists(newContentHandle)) {
                        candidate = newContentHandle;
                    }
                } catch (RuntimeException ignored) {
                    candidate = null;
                }
            }
            if (exists(candidate)) {
                try {
                    candidate.renameTo(sourceName);
                } catch (RuntimeException ignored) {
                    // Re-probe below.
                }
                try {
                    DocumentFile restoredSource = treeWalk(sourceUri, false);
                    sourceSafe = isExpected(restoredSource, sourceName);
                    if (sourceSafe && !contentMatches(restoredSource, expectedNew)) {
                        // Content corruption must not hide the source restoration, but keep it at source.
                        recoveryFailure = new FileAccessError(
                                "Renamed source content is corrupted; preserved at " + sourceUri);
                    }
                } catch (RuntimeException ignored) {
                    sourceSafe = false;
                }
            }
            if (!sourceSafe) {
                DocumentFile remaining = exists(candidate) ? candidate : null;
                if (remaining == null) {
                    try {
                        DocumentFile targetNow = treeWalk(targetUri, false);
                        if (exists(targetNow)) {
                            remaining = targetNow;
                        }
                    } catch (RuntimeException ignored) {
                        // Report unknown location below.
                    }
                }
                strandedNewContent = remaining;
            }
        }

        if (!sourceSafe && recoveryFailure == null) {
            String location = strandedNewContent != null && strandedNewContent.getUri() != null
                    ? strandedNewContent.getUri().toString() : targetUri.toString();
            String backupLocation = backupMissing
                    ? "; previous destination backup is missing at " + backupUri
                    : backupConfirmed
                    ? "; previous destination backup remains at " + backupUri
                    : backupProbe == Presence.UNKNOWN
                    ? "; previous destination backup state is unknown at " + backupUri : "";
            recoveryFailure = new FileAccessError(
                    "Could not restore renamed source " + sourceUri
                            + "; new content remains at " + location
                            + backupLocation);
        } else if (sourceSafe && backupMissing) {
            recoveryFailure = appendFailure(recoveryFailure,
                    "Previous destination backup is missing at " + backupUri
                            + "; current content preserved at " + targetUri
                            + "; source preserved at " + sourceUri);
        } else if (sourceSafe && backupConfirmed) {
            DocumentFile targetNow = null;
            boolean targetProbeFailed = false;
            try {
                targetNow = treeWalk(targetUri, false);
            } catch (RuntimeException e) {
                targetProbeFailed = true;
            }
            if (targetProbeFailed) {
                recoveryFailure = appendFailure(recoveryFailure,
                        "Could not inspect destination " + targetUri
                                + "; previous destination backup remains at " + backupUri);
            } else if (exists(targetNow)) {
                recoveryFailure = appendFailure(recoveryFailure,
                        "Previous destination backup remains at " + backupUri
                                + " because replacement destination " + targetUri
                                + " is still present");
            } else if (restoreBackup(backupHandle, backupUri, backupName,
                    targetUri, targetName, expectedOriginal)) {
                backupConfirmed = false;
            } else {
                recoveryFailure = appendFailure(recoveryFailure,
                        "Could not restore previous destination; backup remains at " + backupUri);
            }
        } else if (sourceSafe && backupProbe == Presence.UNKNOWN) {
            recoveryFailure = appendFailure(recoveryFailure,
                    "Could not determine whether previous destination backup exists at "
                            + backupUri + "; current content preserved at " + targetUri
                            + "; source preserved at " + sourceUri);
        }
        return recoveryFailure;
    }

    private static boolean isTreeDocumentUri(Uri uri) {
        if (uri == null) {
            return false;
        }
        String encoded = uri.getEncodedPath();
        if (encoded == null) {
            return false;
        }
        if (encoded.startsWith("/document/")) {
            return encoded.length() > "/document/".length();
        }
        if (!encoded.startsWith("/tree/")) {
            return false;
        }
        int marker = encoded.indexOf("/document/", 6);
        if (marker < 0) {
            return false;
        }
        String treeId = encoded.substring(6, marker);
        String docId = encoded.substring(marker + "/document/".length());
        return !treeId.isEmpty() && !docId.isEmpty()
                && !treeId.contains("/") && !docId.contains("/");
    }

    private static Uri normalizeTreeUri(Uri uri) {
        if (uri == null) {
            return null;
        }
        String encoded = uri.getEncodedPath();
        if (encoded == null) {
            return uri;
        }
        String docId = null;
        if (encoded.startsWith("/document/")) {
            docId = Uri.decode(encoded.substring("/document/".length()));
        } else if (isTreeDocumentUri(uri)) {
            int marker = encoded.indexOf("/document/", 6);
            docId = Uri.decode(encoded.substring(marker + "/document/".length()));
        }
        if (docId == null || docId.indexOf(':') < 0) {
            return uri;
        }
        return new Uri.Builder()
                .scheme(uri.getScheme())
                .authority(uri.getAuthority())
                .path("/tree/" + docId)
                .build();
    }

    private static boolean isSafTreeUri(Uri uri) {
        if (uri == null) {
            return false;
        }
        String path = uri.getPath();
        return path != null && path.startsWith("/tree/") && path.indexOf(':') >= 0;
    }

    private enum Presence {
        PRESENT,
        ABSENT,
        UNKNOWN
    }

    private Presence presence(Uri uri, String expectedName) {
        try {
            DocumentFile file = treeWalk(uri, false);
            if (file == null || !file.exists()) {
                return Presence.ABSENT;
            }
            if (expectedName != null && !expectedName.equals(file.getName())) {
                return Presence.UNKNOWN;
            }
            return Presence.PRESENT;
        } catch (RuntimeException e) {
            return Presence.UNKNOWN;
        }
    }

    private Presence probeBackupForRollback(Uri backupUri, String backupName,
                                             boolean backupCreated) {
        Presence probe = presence(backupUri, backupName);
        if (probe == Presence.UNKNOWN && backupCreated) {
            // Re-probe once; never treat an inconclusive lookup as proof that a backup exists.
            probe = presence(backupUri, backupName);
        }
        return probe;
    }

    private String uniqueSiblingName(Uri siblingUri, String role) {
        for (int attempt = 0; attempt < 16; attempt++) {
            String candidate = ".safdav-" + role + "-" + UUID.randomUUID().toString().replace("-", "");
            Uri candidateUri = siblingUri(siblingUri, candidate);
            DocumentFile existing = treeWalk(candidateUri, false);
            if (existing == null || !existing.exists()) {
                return candidate;
            }
        }
        throw new FileAccessError();
    }

    private static Uri siblingUri(Uri uri, String name) {
        uri = normalizeTreeUri(uri);
        String parent = parentPath(uri.getPath());
        if (parent == null) {
            throw new FileAccessError();
        }
        return new Uri.Builder()
                .scheme(uri.getScheme())
                .authority(uri.getAuthority())
                .path(parent + name)
                .build();
    }

    private static boolean isExpected(DocumentFile file, String expectedName) {
        if (file == null || !file.exists()) {
            return false;
        }
        String actualName = file.getName();
        return expectedName != null && expectedName.equals(actualName);
    }

    private static void deleteQuietly(DocumentFile file) {
        if (file == null) {
            return;
        }
        try {
            file.delete();
        } catch (RuntimeException ignored) {
            // Best effort cleanup of an incomplete destination.
        }
    }

    private static String displayName(Uri uri) {
        if (uri == null) {
            return null;
        }
        return normalizeTreeUri(uri).getLastPathSegment();
    }

    private static Uri appendChildUri(Uri parent, String name) {
        return parent.buildUpon().appendEncodedPath(Uri.encode(name)).build();
    }

    private static boolean sameItemUri(Uri first, Uri second) {
        if (first == null || second == null) {
            return false;
        }
        first = normalizeTreeUri(first);
        second = normalizeTreeUri(second);
        return equal(first.getScheme(), second.getScheme())
                && equal(first.getAuthority(), second.getAuthority())
                && equal(trimTrailingSlash(first.getPath()), trimTrailingSlash(second.getPath()));
    }

    private static boolean sameParentUri(Uri first, Uri second) {
        if (first == null || second == null) {
            return false;
        }
        first = normalizeTreeUri(first);
        second = normalizeTreeUri(second);
        return equal(first.getScheme(), second.getScheme())
                && equal(first.getAuthority(), second.getAuthority())
                && equal(parentPath(first.getPath()), parentPath(second.getPath()));
    }

    private static String parentPath(String path) {
        if (path == null) {
            return null;
        }
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end--;
        }
        int slash = path.lastIndexOf('/', end - 1);
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    private static String trimTrailingSlash(String path) {
        if (path == null) {
            return null;
        }
        int end = path.length();
        while (end > 1 && path.charAt(end - 1) == '/') {
            end--;
        }
        return path.substring(0, end);
    }

    private static boolean equal(String first, String second) {
        return first == null ? second == null : first.equals(second);
    }

    private DocumentFile buildRoot(Uri uri) {
        String path = uri.getPath();
        if (path == null || path.indexOf(':') < 0) {
            return null;
        }
        Uri.Builder builder = new Uri.Builder();
        Uri root = builder.scheme(uri.getScheme())
                .authority(uri.getAuthority())
                .path(path.substring(0, path.indexOf(':') + 1))
                .build();
        return fromTreeUri(root);
    }

    DocumentFile treeWalk(Uri uri, boolean parentDirIfNotExist) {
        uri = normalizeTreeUri(uri);
        DocumentFile subFolder = buildRoot(uri);
        if (subFolder == null) {
            if (isTreeDocumentUri(uri) && !parentDirIfNotExist) {
                return findSingleDocument(uri);
            }
            return null;
        }
        String path = uri.getPath();
        String mediaPath = path.substring(path.indexOf(':') + 1);
        String[] directories = mediaPath.split("/");
        for (String directory : directories) {
            if (directory.isEmpty()) {
                continue;
            }
            DocumentFile file = subFolder.findFile(directory);
            if (file == null && parentDirIfNotExist) {
                return subFolder;
            }
            subFolder = file;
            if (subFolder == null) {
                return null;
            }
        }
        return subFolder;
    }

    private DocumentFile treeCreate(Uri uri) {
        DocumentFile subFolder = buildRoot(uri);
        if (subFolder == null) {
            return null;
        }
        String path = uri.getPath();
        String mediaPath = path.substring(path.indexOf(':') + 1);
        if ("".equals(mediaPath)) {
            throw new ItemExistsException();
        }
        String[] directories = mediaPath.split("/");
        for (String directory : directories) {
            if (directory.isEmpty()) {
                continue;
            }
            DocumentFile file = subFolder.findFile(directory);
            if (file == null) {
                file = subFolder.createDirectory(directory);
                if (file == null) {
                    throw new FileAccessError();
                }
            }
            subFolder = file;
        }
        return subFolder;
    }
}
