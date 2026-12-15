package io.github.x0b.safdav.saf;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import androidx.documentfile.provider.DocumentFile;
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
        writeDocument(documentUri, stream, len);
    }

    /**
     * Write a stream to a document and return the number of bytes written.
     *
     * For {@code len >= 0} exactly {@code len} bytes are expected and read; a premature end of
     * stream is an error and no more than {@code len} bytes are consumed. For {@code len < 0}
     * the stream is copied until EOF. A zero length write consumes no bytes from the stream.
     */
    private long writeDocument(Uri documentUri, InputStream stream, long len) {
        if (stream == null) {
            throw new FileAccessError();
        }
        try (OutputStream os = streams.openOutputStream(documentUri)) {
            if (os == null) {
                throw new FileAccessError();
            }
            long written;
            try {
                written = copyStream(stream, os, len);
                os.flush();
            } catch (IOException e) {
                throw new FileAccessError(e);
            }
            return written;
        } catch (FileNotFoundException e) {
            throw new ItemNotFoundException(e);
        } catch (IOException e) {
            throw new FileAccessError(e);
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
        long sourceLength = srcFile.length();
        DocumentFile existingDestination = treeWalk(dstUri, false);
        if (existingDestination != null && existingDestination.exists()) {
            if (existingDestination.isDirectory()) {
                throw new ItemExistsException();
            }
            copyFileReplacingDestination(srcFile, dstUri, existingDestination, sourceLength);
            return;
        }

        SafFileItem createdDestination = null;
        try (InputStream srcStream = openSourceStream(srcFile)) {
            createdDestination = createFile(dstUri, displayName(dstUri), srcFile.getType());
            long copied = writeDocument(createdDestination.getFile().getUri(), srcStream, -1L);
            verifyDestination(dstUri, sourceLength, copied);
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

    private void copyFileReplacingDestination(DocumentFile srcFile, Uri dstUri,
                                               DocumentFile existingDestination, long sourceLength) {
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
        long copied;
        try (InputStream srcStream = openSourceStream(srcFile)) {
            SafFileItem stagingItem = createFile(stagingUri, stagingName, srcFile.getType());
            copied = writeDocument(stagingItem.getFile().getUri(), srcStream, -1L);
            verifyDestination(stagingUri, sourceLength, copied);
        } catch (IOException e) {
            cleanupStaging(stagingUri);
            throw new FileAccessError(e);
        } catch (RuntimeException e) {
            cleanupStaging(stagingUri);
            throw e;
        }

        boolean backupCreated = false;
        boolean replacementCommitted = false;
        try {
            if (!existingDestination.renameTo(backupName)) {
                throw new FileAccessError("Could not stage existing destination for safe replacement");
            }
            backupCreated = true;
            DocumentFile backup = treeWalk(backupUri, false);
            if (!isExpected(backup, backupName)) {
                throw new FileAccessError("Could not verify existing destination backup");
            }

            DocumentFile staging = treeWalk(stagingUri, false);
            if (staging == null || !staging.exists() || !staging.renameTo(targetName)) {
                throw new FileAccessError("Could not move staged copy into place");
            }
            DocumentFile replaced = treeWalk(dstUri, false);
            if (!isExpected(replaced, targetName)) {
                throw new FileAccessError("Could not verify replaced destination");
            }
            replacementCommitted = true;
            verifyDestination(dstUri, sourceLength, copied);
            DocumentFile completedBackup = treeWalk(backupUri, false);
            if (completedBackup == null || !completedBackup.delete()) {
                throw new FileAccessError("Could not remove previous destination backup");
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            cleanupCopyReplacement(dstUri, targetName, stagingUri, stagingName,
                    backupUri, backupName, existingDestination, backupCreated, replacementCommitted);
            throw e;
        }
    }

    private void cleanupCopyReplacement(Uri dstUri, String targetName, Uri stagingUri, String stagingName,
                                        Uri backupUri, String backupName, DocumentFile backupHandle,
                                        boolean backupCreated, boolean replacementCommitted) {
        DocumentFile target = treeWalk(dstUri, false);
        if (backupCreated && replacementCommitted && target != null && target.exists()) {
            // Move the newly written copy back to a temporary name so the old destination can return.
            try {
                target.renameTo(stagingName);
            } catch (RuntimeException ignored) {
                // Keep the backup; it is the only valid copy of the previous destination.
            }
        }
        if (backupCreated || presence(backupUri, backupName) != Presence.ABSENT) {
            DocumentFile targetNow = treeWalk(dstUri, false);
            if (targetNow == null || !targetNow.exists()) {
                restoreBackup(backupHandle, backupUri, backupName, dstUri, targetName);
            }
        }
        cleanupStaging(stagingUri);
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

    private void verifyDestination(Uri dstUri, long sourceLength, long copied) {
        DocumentFile destination = treeWalk(dstUri, false);
        if (destination == null || !destination.exists()) {
            throw new FileAccessError();
        }
        if (sourceLength > 0 && copied != sourceLength) {
            throw new FileAccessError();
        }
        long destinationLength = destination.length();
        if (destinationLength != copied) {
            boolean destinationLengthUnknown = destinationLength == 0 && sourceLength <= 0;
            if (!destinationLengthUnknown) {
                throw new FileAccessError();
            }
        }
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
        long sourceLength = srcFile.length();
        copyItem(srcUri, dstUri);
        DocumentFile destination = treeWalk(dstUri, false);
        if (destination == null || !destination.exists()) {
            throw new FileAccessError();
        }
        if (sourceIsDirectory) {
            verifyDirectoryInventory(srcFile, dstUri);
        } else if (sourceLength > 0) {
            long destinationLength = destination.length();
            if (destinationLength != sourceLength) {
                throw new FileAccessError();
            }
        }
        DocumentFile sourceAfterCopy = treeWalk(srcUri, false);
        if (sourceAfterCopy == null || !sourceAfterCopy.exists()) {
            throw new ItemNotFoundException();
        }
        if (!sourceAfterCopy.delete()) {
            throw new FileAccessError();
        }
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
        if (!srcFile.renameTo(targetName)) {
            throw new FileAccessError();
        }
        DocumentFile renamed = treeWalk(target, false);
        if (!isExpected(renamed, targetName)) {
            throw new FileAccessError();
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
        String backupName = uniqueSiblingName(targetUri, "backup");
        Uri backupUri = siblingUri(targetUri, backupName);
        if (!existingDestination.renameTo(backupName)) {
            throw new FileAccessError("Provider does not support safe replacement of existing destination");
        }
        DocumentFile backup = treeWalk(backupUri, false);
        if (!isExpected(backup, backupName)) {
            restoreBackup(existingDestination, backupUri, backupName, targetUri, targetName);
            throw new FileAccessError("Could not verify backup of existing destination");
        }
        if (!srcFile.renameTo(targetName)) {
            if (!restoreBackup(existingDestination, backupUri, backupName, targetUri, targetName)) {
                throw new FileAccessError("Could not restore existing destination; backup remains as " + backupName);
            }
            throw new FileAccessError();
        }
        DocumentFile renamed = treeWalk(targetUri, false);
        if (!isExpected(renamed, targetName)) {
            rollbackRenameReplacement(srcFile, sourceUri, sourceName, targetUri, targetName, backupUri);
            throw new FileAccessError("Could not verify renamed destination");
        }
        DocumentFile completedBackup = treeWalk(backupUri, false);
        if (completedBackup == null || !completedBackup.delete()) {
            rollbackRenameReplacement(srcFile, sourceUri, sourceName, targetUri, targetName, backupUri);
            throw new FileAccessError("Could not remove previous destination backup");
        }
    }

    private void rollbackRenameReplacement(DocumentFile newContentHandle, Uri sourceUri, String sourceName,
                                           Uri targetUri, String targetName, Uri backupUri) {
        if (sourceName != null && !sourceName.isEmpty()) {
            DocumentFile target = treeWalk(targetUri, false);
            if (target == null || !target.exists()) {
                target = newContentHandle;
            }
            if (target != null && target.exists()) {
                boolean restoredSource = false;
                try {
                    if (target.renameTo(sourceName)) {
                        restoredSource = isExpected(treeWalk(sourceUri, false), sourceName);
                    }
                } catch (RuntimeException ignored) {
                    restoredSource = false;
                }
                if (!restoredSource) {
                    DocumentFile stillAtTarget = treeWalk(targetUri, false);
                    if ((stillAtTarget == null || !stillAtTarget.exists())
                            && newContentHandle != null && newContentHandle.exists()
                            && !isExpected(newContentHandle, sourceName)) {
                        stillAtTarget = newContentHandle;
                    }
                    if (stillAtTarget != null && stillAtTarget.exists()) {
                        try {
                            String temporaryName = uniqueSiblingName(targetUri, "rollback");
                            stillAtTarget.renameTo(temporaryName);
                        } catch (RuntimeException ignored) {
                            // Preserve both copies rather than deleting the new content.
                        }
                    }
                }
            }
        }
        DocumentFile backup = treeWalk(backupUri, false);
        if (backup != null && backup.exists()) {
            DocumentFile target = treeWalk(targetUri, false);
            if (target == null || !target.exists()) {
                try {
                    backup.renameTo(targetName);
                } catch (RuntimeException ignored) {
                    // Retain the backup; do not delete the only valid old destination copy.
                }
            }
        }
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
