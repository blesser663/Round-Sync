package io.github.x0b.safdav.saf;

import android.content.Context;
import android.net.Uri;

import io.github.x0b.safdav.file.ItemAccess;
import io.github.x0b.safdav.file.SafItem;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * Public test bridge exposing a real {@link SafFileAccess} backed by a disposable directory.
 */
public final class FixtureSafItemAccess implements ItemAccess<SafFileItem>, AutoCloseable {

    private final TestSafTree tree;
    private final SafFileAccess access;

    public FixtureSafItemAccess(Context context) throws IOException {
        tree = new TestSafTree(context);
        access = tree.newAccess();
    }

    public void putFixtureFile(String relativePath, String content) throws IOException {
        tree.writeFile(relativePath, content);
    }

    public String readFixtureFile(String relativePath) throws IOException {
        return tree.readFile(relativePath);
    }

    public boolean fixtureFileExists(String relativePath) {
        return tree.file(relativePath).exists();
    }

    public boolean hasTemporaryEntries(String relativeDirectory) {
        File[] children = tree.file(relativeDirectory).listFiles();
        if (children == null) {
            return false;
        }
        for (File child : children) {
            if (child.getName().startsWith(".safdav-")) {
                return true;
            }
        }
        return false;
    }

    public void failWritesAfter(final int byteLimit) {
        tree.outputOpener = (uri, file) -> partiallyWritingStream(file, byteLimit);
    }

    public void failRenameOnAttempt(int attempt) {
        tree.behavior.failRenameOnAttempt = attempt;
        tree.behavior.renameAttempts = 0;
    }

    public void discardWrites() {
        tree.outputOpener = (uri, file) -> new java.io.ByteArrayOutputStream();
    }

    public void truncatePersistedWrites(final int byteLimit) {
        tree.outputOpener = (uri, file) -> TestSafTree.truncatingStream(file, byteLimit);
    }

    public void truncateOnRenameToName(String name, int byteLimit) {
        tree.behavior.truncateOnRenameToName = name;
        tree.behavior.truncateOnRenameBytes = byteLimit;
    }

    public void setReportedLength(final long reportedLength) {
        tree.behavior.lengthResolver = file -> reportedLength;
    }

    public Uri permissionUriForRequestPath(String requestPath) {
        return Uri.parse("content://com.android.externalstorage.documents/tree/primary:"
                + requestPath);
    }

    private static OutputStream partiallyWritingStream(final File target, final int byteLimit)
            throws FileNotFoundException {
        final FileOutputStream delegate = new FileOutputStream(target);
        return new OutputStream() {
            private int written;

            @Override
            public void write(int b) throws IOException {
                if (written >= byteLimit) {
                    throw new IOException("deterministic write limit reached");
                }
                delegate.write(b);
                written++;
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                int allowed = Math.max(0, Math.min(length, byteLimit - written));
                if (allowed > 0) {
                    delegate.write(buffer, offset, allowed);
                    written += allowed;
                }
                if (written >= byteLimit) {
                    throw new IOException("deterministic write limit reached");
                }
            }

            @Override
            public void flush() throws IOException {
                delegate.flush();
            }

            @Override
            public void close() throws IOException {
                delegate.close();
            }
        };
    }

    @Override
    public List<? extends SafItem> list(Uri uri) {
        return access.list(uri);
    }

    @Override
    public InputStream readFile(SafFileItem documentUri) {
        return access.readFile(documentUri);
    }

    @Override
    public SafFileItem readMeta(Uri uri) {
        return access.readMeta(uri);
    }

    @Override
    public void writeFile(Uri documentUri, InputStream stream, long len) {
        SafFileItem item = access.readMeta(documentUri);
        access.writeFile(item.getUri(), stream, len);
    }

    @Override
    public SafItem createFile(Uri uri, String name, String mimeType, InputStream content, long len) {
        return access.createFile(uri, name, mimeType, content, len);
    }

    @Override
    public void createDirectory(Uri uri) {
        access.createDirectory(uri);
    }

    @Override
    public void deleteItem(Uri uri) {
        access.deleteItem(uri);
    }

    @Override
    public void copyItem(Uri srcUri, Uri dstUri) {
        access.copyItem(srcUri, dstUri);
    }

    @Override
    public void moveItem(Uri item, Uri target) {
        access.moveItem(item, target);
    }

    @Override
    public void renameItem(Uri item, Uri target) {
        access.renameItem(item, target);
    }

    @Override
    public void close() throws IOException {
        tree.cleanup();
    }
}
