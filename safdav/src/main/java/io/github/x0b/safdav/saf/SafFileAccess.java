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
        DocumentFile existing = existingFileForReplacement(documentUri);
        if (existing != null) {
            writeFileReplacingExisting(documentUri, existing, stream, len);
        } else {
            writeDocument(documentUri, stream, len);
        }
    }

    private DocumentFile existingFileForReplacement(Uri documentUri) {
        if (documentUri == null || documentUri.getPath() == null) {
            return null;
        }
        try {
            DocumentFile existing = treeWalk(documentUri, false);
            if (existing != null && existing.exists() && existing.isFile()) {
                return existing;
            }
        } catch (RuntimeException ignored) {
            // Document URIs that cannot be walked through a tree are written directly.
        }
        return null;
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

            newContentHandle = treeWalk(stagingUri, false);
            if (!isExpected(newContentHandle, stagingName)
                    || !newContentHandle.renameTo(targetName)) {
                throw new FileAccessError("Could not move staged write into place");
            }
            targetRenamed = true;
            DocumentFile replaced = treeWalk(dstUri, false);
            if (!isExpected(replaced, targetName)) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            verifyDocumentContent(replaced, expected,
                    "Replaced destination content verification failed");

            DocumentFile completedBackup = treeWalk(backupUri, false);
            if (completedBackup == null || !completedBackup.delete()) {
                boolean backupStillPresent = completedBackup != null && completedBackup.exists();
                backupCreated = backupStillPresent;
                if (backupStillPresent) {
                    throw new FileAccessError("Could not remove previous destination backup");
                }
                throw new FileAccessError("Previous destination backup disappeared during cleanup");
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackCopyReplacement(dstUri, targetName,
                    stagingUri, stagingName, backupUri, backupName,
                    existingDestination, newContentHandle,
                    backupCreated, targetRenamed);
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

            newContentHandle = treeWalk(stagingUri, false);
            if (!isExpected(newContentHandle, stagingName) || !newContentHandle.renameTo(targetName)) {
                throw new FileAccessError("Could not move staged copy into place");
            }
            targetRenamed = true;
            DocumentFile replaced = treeWalk(dstUri, false);
            if (!isExpected(replaced, targetName)) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            verifyDocumentContent(replaced, expected,
                    "Replaced destination content verification failed");

            DocumentFile completedBackup = treeWalk(backupUri, false);
            if (completedBackup == null || !completedBackup.delete()) {
                boolean backupStillPresent = completedBackup != null && completedBackup.exists();
                backupCreated = backupStillPresent;
                if (backupStillPresent) {
                    throw new FileAccessError("Could not remove previous destination backup");
                }
                throw new FileAccessError("Previous destination backup disappeared during cleanup");
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackCopyReplacement(dstUri, targetName,
                    stagingUri, stagingName, backupUri, backupName,
                    existingDestination, newContentHandle,
                    backupCreated, targetRenamed);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private FileAccessError rollbackCopyReplacement(
            Uri dstUri, String targetName, Uri stagingUri, String stagingName,
            Uri backupUri, String backupName, DocumentFile backupHandle,
            DocumentFile newContentHandle, boolean backupCreated, boolean targetRenamed) {
        boolean backupPresent = backupCreated
                || presence(backupUri, backupName) != Presence.ABSENT;
        FileAccessError recoveryFailure = null;
        if (backupPresent) {
            DocumentFile target = treeWalk(dstUri, false);
            if ((targetRenamed || target != null) && target != null && target.exists()) {
                boolean vacated = false;
                try {
                    if (target.renameTo(stagingName)
                            && isExpected(treeWalk(stagingUri, false), stagingName)) {
                        vacated = true;
                    }
                } catch (RuntimeException ignored) {
                    vacated = false;
                }
                if (!vacated) {
                    try {
                        vacated = target.delete();
                    } catch (RuntimeException ignored) {
                        vacated = false;
                    }
                }
                if (!vacated) {
                    recoveryFailure = new FileAccessError(
                            "Previous destination remains at backup " + backupName
                                    + " because the replacement destination could not be removed");
                }
            }
            if (recoveryFailure == null) {
                DocumentFile targetNow = treeWalk(dstUri, false);
                if (targetNow == null || !targetNow.exists()) {
                    if (restoreBackup(backupHandle, backupUri, backupName, dstUri, targetName)) {
                        backupPresent = false;
                    } else {
                        recoveryFailure = new FileAccessError(
                                "Could not restore previous destination; backup remains as "
                                        + backupName);
                    }
                } else {
                    recoveryFailure = new FileAccessError(
                            "Previous destination remains at backup " + backupName
                                    + " because the replacement destination could not be removed");
                }
            }
        }
        cleanupStaging(stagingUri);
        cleanupAutoRenamedNewContent(newContentHandle, targetName, backupName);
        return recoveryFailure;
    }

    private void cleanupAutoRenamedNewContent(DocumentFile newContentHandle,
                                              String targetName, String backupName) {
        if (newContentHandle == null || !newContentHandle.exists()) {
            return;
        }
        String name = newContentHandle.getName();
        if (name == null || targetName.equals(name) || backupName.equals(name)) {
            return;
        }
        try {
            newContentHandle.delete();
        } catch (RuntimeException ignored) {
            // Preserve unresolvable auto-renamed content rather than touching the restored target.
        }
    }

    private boolean restoreBackup(DocumentFile backupHandle, Uri backupUri, String backupName,
                                  Uri dstUri, String targetName) {
        DocumentFile backup = treeWalk(backupUri, false);
        DocumentFile candidate = isExpected(backup, backupName) ? backup : backupHandle;
        if (candidate == null && backup != null && backup.exists()) {
            candidate = backup;
        }
        if (candidate == null) {
            return false;
        }
        try {
            if (!candidate.renameTo(targetName)) {
                return false;
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        return isExpected(treeWalk(dstUri, false), targetName);
    }

    private void cleanupStaging(Uri stagingUri) {
        DocumentFile staging = treeWalk(stagingUri, false);
        if (staging != null && staging.exists()) {
            deleteQuietly(staging);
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

            newContentHandle = treeWalk(stagingUri, false);
            if (!isExpected(newContentHandle, stagingName) || !newContentHandle.renameTo(targetName)) {
                throw new FileAccessError("Could not move staged copy into place");
            }
            targetRenamed = true;
            DocumentFile replaced = treeWalk(dstUri, false);
            if (!isExpected(replaced, targetName)) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            verifyDocumentContent(replaced, expected,
                    "Replaced destination content verification failed");

            deleteSourceAfterMove(srcUri);

            DocumentFile completedBackup = treeWalk(backupUri, false);
            if (completedBackup == null || !completedBackup.delete()) {
                boolean backupStillPresent = completedBackup != null && completedBackup.exists();
                backupCreated = backupStillPresent;
                if (backupStillPresent) {
                    throw new FileAccessError("Could not remove previous destination backup");
                }
                backupCreated = false;
            } else {
                backupCreated = false;
            }
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackMoveFileReplacement(
                    srcUri, sourceName, dstUri, targetName,
                    stagingUri, stagingName, backupUri, backupName,
                    existingDestination, newContentHandle,
                    backupCreated, targetRenamed);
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
            boolean backupCreated, boolean targetRenamed) {
        boolean backupPresent = backupCreated
                || presence(backupUri, backupName) != Presence.ABSENT;
        FileAccessError recoveryFailure = null;
        if (backupPresent) {
            DocumentFile sourceNow = treeWalk(sourceUri, false);
            boolean sourcePresent = sourceNow != null && sourceNow.exists();
            if (sourcePresent) {
                if (!vacateReplacementDestination(targetUri, stagingUri, stagingName)) {
                    recoveryFailure = new FileAccessError(
                            "Previous destination remains at backup " + backupName
                                    + " because the moved destination could not be removed");
                }
            } else {
                DocumentFile candidate = treeWalk(targetUri, false);
                if (candidate == null || !candidate.exists()) {
                    recoveryFailure = new FileAccessError(
                            "Moved source content unavailable while restoring previous destination; backup remains as "
                                    + backupName);
                } else if (!restoreMovedSourceFromDestination(candidate, sourceUri, sourceName,
                        targetUri, stagingUri, stagingName)) {
                    recoveryFailure = new FileAccessError(
                            "Could not restore moved source; backup remains as " + backupName);
                }
            }
            if (recoveryFailure == null) {
                DocumentFile targetNow = treeWalk(targetUri, false);
                if (targetNow == null || !targetNow.exists()) {
                    if (restoreBackup(backupHandle, backupUri, backupName, targetUri, targetName)) {
                        backupPresent = false;
                    } else {
                        recoveryFailure = new FileAccessError(
                                "Could not restore previous destination; backup remains as "
                                        + backupName);
                    }
                } else {
                    recoveryFailure = new FileAccessError(
                            "Previous destination remains at backup " + backupName
                                    + " because the moved destination could not be removed");
                }
            }
        }
        cleanupStaging(stagingUri);
        cleanupAutoRenamedNewContent(newContentHandle, targetName, backupName);
        return recoveryFailure;
    }

    private boolean vacateReplacementDestination(Uri targetUri, Uri stagingUri,
                                                 String stagingName) {
        DocumentFile target = treeWalk(targetUri, false);
        if (target == null || !target.exists()) {
            return true;
        }
        try {
            if (target.renameTo(stagingName)
                    && isExpected(treeWalk(stagingUri, false), stagingName)) {
                return true;
            }
        } catch (RuntimeException ignored) {
            // Fall through to deletion.
        }
        try {
            return target.delete();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean restoreMovedSourceFromDestination(
            DocumentFile destination, Uri sourceUri, String sourceName,
            Uri targetUri, Uri stagingUri, String stagingName) {
        try {
            copyItem(targetUri, sourceUri);
        } catch (RuntimeException e) {
            return false;
        }
        DocumentFile restoredSource = treeWalk(sourceUri, false);
        if (!isExpected(restoredSource, sourceName)) {
            return false;
        }
        DocumentFile targetNow = treeWalk(targetUri, false);
        if (targetNow != null && targetNow.exists()) {
            boolean vacated = false;
            try {
                if (targetNow.renameTo(stagingName)
                        && isExpected(treeWalk(stagingUri, false), stagingName)) {
                    vacated = true;
                }
            } catch (RuntimeException ignored) {
                vacated = false;
            }
            if (!vacated) {
                try {
                    vacated = targetNow.delete();
                } catch (RuntimeException ignored) {
                    vacated = false;
                }
            }
            if (!vacated) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void renameItem(Uri item, Uri target) {
        DocumentFile srcFile = treeWalk(item, false);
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
        DocumentFile existing = treeWalk(target, false);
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
        ContentVerification.Fingerprint expected =
                fingerprintDocument(srcFile, "Could not verify source content before rename");
        if (!srcFile.renameTo(targetName)) {
            throw new FileAccessError();
        }
        DocumentFile renamed = treeWalk(target, false);
        if (!isExpected(renamed, targetName)) {
            rollbackPlainRename(srcFile, item, sourceName, target);
            throw new FileAccessError();
        }
        try {
            verifyDocumentContent(renamed, expected, "Renamed destination content verification failed");
        } catch (RuntimeException e) {
            rollbackPlainRename(renamed, item, sourceName, target);
            throw e;
        }
    }

    private void rollbackPlainRename(DocumentFile newContentHandle, Uri sourceUri,
                                     String sourceName, Uri targetUri) {
        DocumentFile candidate = treeWalk(targetUri, false);
        if (candidate == null || !candidate.exists()) {
            if (newContentHandle != null && newContentHandle.exists()) {
                candidate = newContentHandle;
            }
        }
        if (candidate == null || !candidate.exists()) {
            return;
        }
        if (candidate.getName() != null && candidate.getName().equals(sourceName)
                && isExpected(treeWalk(sourceUri, false), sourceName)) {
            return;
        }
        try {
            candidate.renameTo(sourceName);
        } catch (RuntimeException ignored) {
            // Preserve the renamed content rather than deleting it.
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
            if (!srcFile.renameTo(targetName)) {
                throw new FileAccessError();
            }
            sourceRenamed = true;
            renamedHandle = srcFile;
            DocumentFile renamed = treeWalk(targetUri, false);
            if (!isExpected(renamed, targetName)) {
                throw new FileAccessError("Could not verify renamed destination");
            }
            verifyDocumentContent(renamed, expected, "Renamed destination content verification failed");
            DocumentFile completedBackup = treeWalk(backupUri, false);
            if (completedBackup == null || !completedBackup.delete()) {
                boolean backupStillPresent = completedBackup != null && completedBackup.exists();
                backupCreated = backupStillPresent;
                if (backupStillPresent) {
                    throw new FileAccessError("Could not remove previous destination backup");
                }
                throw new FileAccessError("Previous destination backup disappeared during cleanup");
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackRenameReplacement(
                    sourceUri, sourceName, targetUri, targetName,
                    backupUri, backupName, existingDestination, renamedHandle,
                    backupCreated, sourceRenamed);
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
            DocumentFile newContentHandle, boolean backupCreated, boolean sourceRenamed) {
        boolean newContentRestoredToSource = false;
        DocumentFile sourceNow = treeWalk(sourceUri, false);
        if (isExpected(sourceNow, sourceName)) {
            newContentRestoredToSource = true;
        } else if (sourceRenamed) {
            DocumentFile candidate = treeWalk(targetUri, false);
            if (candidate == null || !candidate.exists()) {
                if (newContentHandle != null && newContentHandle.exists()) {
                    candidate = newContentHandle;
                }
            }
            if (candidate != null && candidate.exists()) {
                try {
                    if (candidate.renameTo(sourceName)
                            && isExpected(treeWalk(sourceUri, false), sourceName)) {
                        newContentRestoredToSource = true;
                    }
                } catch (RuntimeException ignored) {
                    newContentRestoredToSource = false;
                }
                if (!newContentRestoredToSource) {
                    DocumentFile stillAtTarget = treeWalk(targetUri, false);
                    if (stillAtTarget == null || !stillAtTarget.exists()) {
                        if (candidate.exists() && !sourceName.equals(candidate.getName())) {
                            stillAtTarget = candidate;
                        }
                    }
                    if (stillAtTarget != null && stillAtTarget.exists()) {
                        try {
                            String temporaryName = uniqueSiblingName(targetUri, "rollback");
                            stillAtTarget.renameTo(temporaryName);
                        } catch (RuntimeException ignored) {
                            // Preserve both copies rather than deleting the renamed content.
                        }
                    }
                }
            }
        }
        boolean backupPresent = backupCreated
                || presence(backupUri, backupName) != Presence.ABSENT;
        FileAccessError recoveryFailure = null;
        if (backupPresent) {
            DocumentFile targetNow = treeWalk(targetUri, false);
            if (targetNow == null || !targetNow.exists()) {
                if (restoreBackup(backupHandle, backupUri, backupName, targetUri, targetName)) {
                    backupPresent = false;
                } else {
                    recoveryFailure = new FileAccessError(
                            "Could not restore previous destination; backup remains as "
                                    + backupName);
                }
            } else {
                recoveryFailure = new FileAccessError(
                        "Previous destination remains at backup " + backupName
                                + " because the replacement destination could not be moved");
            }
        }
        if (!newContentRestoredToSource && sourceRenamed && recoveryFailure == null) {
            recoveryFailure = new FileAccessError(
                    "Could not restore renamed source; new content remains at a recovery name");
        }
        return recoveryFailure;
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
        return uri.getLastPathSegment();
    }

    private static Uri appendChildUri(Uri parent, String name) {
        return parent.buildUpon().appendEncodedPath(Uri.encode(name)).build();
    }

    private static boolean sameItemUri(Uri first, Uri second) {
        if (first == null || second == null) {
            return false;
        }
        return equal(first.getScheme(), second.getScheme())
                && equal(first.getAuthority(), second.getAuthority())
                && equal(trimTrailingSlash(first.getPath()), trimTrailingSlash(second.getPath()));
    }

    private static boolean sameParentUri(Uri first, Uri second) {
        if (first == null || second == null) {
            return false;
        }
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
        Uri.Builder builder = new Uri.Builder();
        String path = uri.getPath();
        Uri root = builder.scheme(uri.getScheme())
                .authority(uri.getAuthority())
                .path(path.substring(0, path.indexOf(':') + 1))
                .build();
        return fromTreeUri(root);
    }

    DocumentFile treeWalk(Uri uri, boolean parentDirIfNotExist) {
        DocumentFile subFolder = buildRoot(uri);
        if (subFolder == null) {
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
