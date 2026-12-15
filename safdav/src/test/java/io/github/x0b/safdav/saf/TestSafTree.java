package io.github.x0b.safdav.saf;

import android.content.Context;
import android.net.Uri;

import androidx.documentfile.provider.DocumentFile;
import androidx.documentfile.provider.FakeDocumentFile;

import java.io.File;
import java.io.FileFilter;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Disposable temporary-directory backed fixture for SAF access tests.
 */
final class TestSafTree {

    interface OutputOpener {
        OutputStream open(Uri uri, File file) throws FileNotFoundException;
    }

    static final class TrackingInputStream extends FilterInputStream {
        boolean closed;
        long bytesRead;

        TrackingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                bytesRead++;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = super.read(buffer, offset, length);
            if (count > 0) {
                bytesRead += count;
            }
            return count;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    final File root;
    final FakeDocumentFile.Behavior behavior = new FakeDocumentFile.Behavior();
    final Context context;
    final List<TrackingInputStream> openedInputs = new ArrayList<>();
    OutputOpener outputOpener;
    int outputOpenCount;

    TestSafTree(Context context) throws IOException {
        this.context = context;
        this.root = Files.createTempDirectory("safdav-fixture-").toFile();
    }

    Uri permissionUri(String relativePath) {
        return Uri.parse("content://com.android.externalstorage.documents/tree/primary:" + relativePath);
    }

    File file(String relativePath) {
        return new File(root, relativePath);
    }

    void writeFile(String relativePath, String content) throws IOException {
        File target = file(relativePath);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Could not create " + parent);
        }
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    static OutputStream truncatingStream(final File target, final int byteLimit)
            throws FileNotFoundException {
        final FileOutputStream delegate = new FileOutputStream(target);
        return new OutputStream() {
            private int written;

            @Override
            public void write(int b) throws IOException {
                if (written < byteLimit) {
                    delegate.write(b);
                    written++;
                }
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                int allowed = Math.max(0, Math.min(length, byteLimit - written));
                if (allowed > 0) {
                    delegate.write(buffer, offset, allowed);
                    written += allowed;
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

    String readFile(String relativePath) throws IOException {
        return new String(Files.readAllBytes(file(relativePath).toPath()), StandardCharsets.UTF_8);
    }

    SafFileAccess newAccess() {
        SafFileAccess.FileStreamProvider streams = new SafFileAccess.FileStreamProvider() {
            @Override
            public InputStream openInputStream(Uri uri) throws FileNotFoundException {
                File target = fileFromUri(uri);
                TrackingInputStream stream = new TrackingInputStream(new FileInputStream(target));
                openedInputs.add(stream);
                return stream;
            }

            @Override
            public OutputStream openOutputStream(Uri uri) throws FileNotFoundException {
                outputOpenCount++;
                File target = fileFromUri(uri);
                File parent = target.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new FileNotFoundException("Parent missing: " + parent);
                }
                if (outputOpener != null) {
                    return outputOpener.open(uri, target);
                }
                return new FileOutputStream(target);
            }
        };
        SafFileAccess.DocumentTreeProvider trees = new SafFileAccess.DocumentTreeProvider() {
            @Override
            public DocumentFile fromTreeUri(Context ctx, Uri uri) {
                return new FakeDocumentFile(root, behavior);
            }

            @Override
            public DocumentFile fromSingleUri(Context ctx, Uri uri) {
                if (uri == null) {
                    return null;
                }
                if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
                    return new FakeDocumentFile(new File(uri.getPath()), behavior);
                }
                return new FakeDocumentFile(fileFromUri(uri), behavior);
            }
        };
        return new SafFileAccess(context, streams, trees);
    }

    File fileFromUri(Uri uri) {
        if ("file".equals(uri.getScheme())) {
            return new File(uri.getPath());
        }
        String path = uri.getPath();
        String id = null;
        if (path != null) {
            int documentMarker = path.indexOf("/document/");
            if (documentMarker >= 0) {
                id = Uri.decode(path.substring(documentMarker + "/document/".length()));
            } else if (path.startsWith("/tree/")) {
                id = Uri.decode(path.substring("/tree/".length()));
            } else if (path.startsWith("/document/")) {
                id = Uri.decode(path.substring("/document/".length()));
            }
        }
        if (id != null) {
            int colon = id.indexOf(':');
            if (colon >= 0) {
                id = id.substring(colon + 1);
            }
            while (id.startsWith("/")) {
                id = id.substring(1);
            }
            return new File(root, id);
        }
        return new File(root, uri.getLastPathSegment());
    }

    TrackingInputStream lastInput() {
        return openedInputs.isEmpty() ? null : openedInputs.get(openedInputs.size() - 1);
    }

    void cleanup() throws IOException {
        delete(root);
    }

    private static void delete(File file) throws IOException {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    delete(child);
                }
            }
        }
        if (file.exists() && !file.delete()) {
            throw new IOException("Could not delete " + file);
        }
    }
}
