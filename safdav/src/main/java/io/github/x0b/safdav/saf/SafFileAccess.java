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
import java.util.List;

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
        List<SafFileItem> items = new ArrayList<>();
        for (DocumentFile file : tree.listFiles()) {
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
        } else {
            existingDestination = null;
        }

        SafFileItem createdDestination = null;
        try (InputStream srcStream = openSourceStream(srcFile)) {
            if (existingDestination != null) {
                long copied = writeDocument(existingDestination.getUri(), srcStream, -1L);
                verifyDestination(dstUri, sourceLength, copied);
            } else {
                createdDestination = createFile(dstUri, displayName(dstUri), srcFile.getType());
                long copied = writeDocument(createdDestination.getFile().getUri(), srcStream, -1L);
                verifyDestination(dstUri, sourceLength, copied);
            }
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
                return;
            }
            for (DocumentFile child : children) {
                String name = child.getName();
                if (name == null) {
                    continue;
                }
                copyItem(appendChildUri(srcUri, name), appendChildUri(dstUri, name));
            }
        } catch (RuntimeException e) {
            deleteQuietly(dstDir);
            throw e;
        }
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
        if (!sourceIsDirectory && sourceLength > 0) {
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
            if (!existing.delete()) {
                throw new FileAccessError();
            }
        }
        if (!srcFile.renameTo(targetName)) {
            throw new FileAccessError();
        }
        DocumentFile renamed = treeWalk(target, false);
        if (renamed == null || !renamed.exists()) {
            throw new FileAccessError();
        }
        String actualName = renamed.getName();
        if (actualName == null || !actualName.equals(targetName)) {
            throw new FileAccessError();
        }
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
