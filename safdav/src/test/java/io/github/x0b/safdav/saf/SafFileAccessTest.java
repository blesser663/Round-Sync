package io.github.x0b.safdav.saf;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import androidx.documentfile.provider.FakeDocumentFile;
import androidx.test.core.app.ApplicationProvider;

import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemNotFoundException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class SafFileAccessTest {

    private TestSafTree tree;
    private SafFileAccess access;
    private Context context;

    @Before
    public void setUp() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        tree = new TestSafTree(context);
        access = tree.newAccess();
    }

    @After
    public void tearDown() throws Exception {
        tree.cleanup();
    }

    private static InputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(ByteArrayOutputStream out) {
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private void createDirectory(String relativePath) {
        assertTrue(tree.file(relativePath).mkdirs());
    }

    @Test
    public void writeFileWritesExactLengthWithoutOverReading() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tree.outputOpener = (uri, file) -> out;
        InputStream source = bytes("abcdef");

        access.writeFile(Uri.parse("content://fixture/out"), source, 3L);

        assertEquals("abc", text(out));
        assertEquals('d', source.read());
    }

    @Test
    public void writeFileRejectsPrematureEndOfStream() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tree.outputOpener = (uri, file) -> out;

        assertThrows(FileAccessError.class,
                () -> access.writeFile(Uri.parse("content://fixture/out"), bytes("abc"), 5L));
        assertEquals("abc", text(out));
    }

    @Test
    public void writeFileZeroLengthDoesNotReadOrWrite() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tree.outputOpener = (uri, file) -> out;
        InputStream source = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("zero-length write must not read the source");
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                throw new AssertionError("zero-length write must not read the source");
            }
        };

        access.writeFile(Uri.parse("content://fixture/empty"), source, 0L);

        assertEquals(0, out.size());
    }

    @Test
    public void writeFileUnknownLengthCopiesUntilEof() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tree.outputOpener = (uri, file) -> out;

        access.writeFile(Uri.parse("content://fixture/unknown"), bytes("all-bytes"), -1L);

        assertEquals("all-bytes", text(out));
    }

    @Test
    public void writeFileHandlesShortReads() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tree.outputOpener = (uri, file) -> out;
        InputStream source = new FilterInputStream(bytes("short-read")) {
            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                return super.read(buffer, offset, Math.min(1, length));
            }
        };

        access.writeFile(Uri.parse("content://fixture/short"), source, 10L);

        assertEquals("short-read", text(out));
    }

    @Test
    public void writeFilePropagatesWriteFailureAndClosesDestination() {
        final boolean[] closed = {false};
        OutputStream failing = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed");
            }

            @Override
            public void close() {
                closed[0] = true;
            }
        };
        tree.outputOpener = (uri, file) -> failing;

        assertThrows(FileAccessError.class,
                () -> access.writeFile(Uri.parse("content://fixture/out"), bytes("payload"), -1L));
        assertTrue(closed[0]);
    }

    @Test
    public void writeFilePropagatesFlushFailureAndClosesDestination() {
        final boolean[] closed = {false};
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        OutputStream failingFlush = new OutputStream() {
            @Override
            public void write(int b) {
                sink.write(b);
            }

            @Override
            public void write(byte[] buffer, int offset, int length) {
                sink.write(buffer, offset, length);
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("flush failed");
            }

            @Override
            public void close() {
                closed[0] = true;
            }
        };
        tree.outputOpener = (uri, file) -> failingFlush;

        assertThrows(FileAccessError.class,
                () -> access.writeFile(Uri.parse("content://fixture/out"), bytes("payload"), 7L));
        assertTrue(closed[0]);
    }

    @Test
    public void writeFilePropagatesCloseFailure() {
        OutputStream failingClose = new OutputStream() {
            @Override
            public void write(int b) {
                // accept content
            }

            @Override
            public void close() throws IOException {
                throw new IOException("close failed");
            }
        };
        tree.outputOpener = (uri, file) -> failingClose;

        assertThrows(FileAccessError.class,
                () -> access.writeFile(Uri.parse("content://fixture/out"), bytes("payload"), 7L));
    }

    @Test
    public void writeFileDoesNotCloseCallerOwnedSource() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tree.outputOpener = (uri, file) -> out;
        TestSafTree.TrackingInputStream source =
                new TestSafTree.TrackingInputStream(bytes("payload"));

        access.writeFile(Uri.parse("content://fixture/out"), source, -1L);

        assertFalse(source.closed);
        assertEquals("payload", text(out));
    }

    @Test
    public void createFileRemovesPartialDestinationWhenWriteFails() throws Exception {
        tree.outputOpener = (uri, file) -> new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed");
            }
        };

        assertThrows(FileAccessError.class, () -> access.createFile(
                tree.permissionUri("partial.txt"), "partial.txt", "text/plain",
                bytes("payload"), -1L));
        assertFalse(tree.file("partial.txt").exists());
    }

    @Test
    public void readFileReturnsUsableStream() throws Exception {
        tree.writeFile("read.txt", "hello");
        SafFileItem item = new SafFileItem(new FakeDocumentFile(tree.file("read.txt"), tree.behavior));

        try (InputStream stream = access.readFile(item)) {
            assertNotNull(stream);
            byte[] data = new byte[5];
            int offset = 0;
            while (offset < data.length) {
                int read = stream.read(data, offset, data.length - offset);
                assertTrue(read > 0);
                offset += read;
            }
            assertEquals("hello", new String(data, StandardCharsets.UTF_8));
        }
    }

    @Test
    public void readFileMissingThrowsItemNotFound() {
        SafFileItem item = new SafFileItem(
                new FakeDocumentFile(tree.file("missing.txt"), tree.behavior));

        assertThrows(ItemNotFoundException.class, () -> access.readFile(item));
    }

    @Test
    public void copyItemCopiesContentClosesSourceAndKeepsSource() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");

        access.copyItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertEquals("payload", tree.readFile("dst/a.txt"));
        assertEquals("payload", tree.readFile("src/a.txt"));
        TestSafTree.TrackingInputStream source = tree.lastInput();
        assertNotNull(source);
        assertTrue(source.closed);
    }

    @Test
    public void copyItemRemovesPartialDestinationOnWriteFailure() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.outputOpener = (uri, file) -> new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed");
            }
        };

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("payload", tree.readFile("src/a.txt"));
        assertFalse(tree.file("dst/a.txt").exists());
        assertTrue(tree.lastInput().closed);
    }

    @Test
    public void copyItemCopiesZeroByteFile() throws Exception {
        tree.writeFile("src/empty.txt", "");
        createDirectory("dst");

        access.copyItem(tree.permissionUri("src/empty.txt"), tree.permissionUri("dst/empty.txt"));

        assertTrue(tree.file("dst/empty.txt").isFile());
        assertEquals(0L, tree.file("dst/empty.txt").length());
        assertTrue(tree.file("src/empty.txt").exists());
    }

    @Test
    public void copyItemHandlesUnknownSourceLength() throws Exception {
        tree.writeFile("src/unknown.txt", "full-content");
        createDirectory("dst");
        tree.behavior.lengthResolver = file -> file.getName().equals("unknown.txt") ? 0L : null;

        access.copyItem(tree.permissionUri("src/unknown.txt"), tree.permissionUri("dst/unknown.txt"));

        assertEquals("full-content", tree.readFile("dst/unknown.txt"));
        assertTrue(tree.file("src/unknown.txt").exists());
    }

    @Test
    public void copyItemMissingSourceThrowsItemNotFound() {
        assertThrows(ItemNotFoundException.class,
                () -> access.copyItem(tree.permissionUri("src/missing.txt"),
                        tree.permissionUri("dst/missing.txt")));
    }

    @Test
    public void moveCrossDirectoryCopiesVerifiesThenDeletesSource() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");

        access.moveItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertEquals("payload", tree.readFile("dst/a.txt"));
        assertFalse(tree.file("src/a.txt").exists());
    }

    @Test
    public void moveCrossDirectoryRetainsSourceWhenCopyWriteFails() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.outputOpener = (uri, file) -> new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed");
            }
        };

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("payload", tree.readFile("src/a.txt"));
        assertFalse(tree.file("dst/a.txt").exists());
    }

    @Test
    public void moveCrossDirectoryRetainsSourceWhenDestinationDataIsNotPersisted() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.outputOpener = (uri, file) -> new ByteArrayOutputStream();

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("payload", tree.readFile("src/a.txt"));
        assertFalse(tree.file("dst/a.txt").exists());
    }

    @Test
    public void moveCrossDirectoryPropagatesSourceDeleteFailure() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.failDelete = true;

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("payload", tree.readFile("src/a.txt"));
        assertEquals("payload", tree.readFile("dst/a.txt"));
    }

    @Test
    public void moveSameDirectoryRenamesWithoutCopying() throws Exception {
        tree.writeFile("src/a.txt", "payload");

        access.moveItem(tree.permissionUri("src/a.txt"), tree.permissionUri("src/b.txt"));

        assertEquals(0, tree.outputOpenCount);
        assertEquals("payload", tree.readFile("src/b.txt"));
        assertFalse(tree.file("src/a.txt").exists());
    }

    @Test
    public void moveSameDirectoryPropagatesRenameFailure() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        tree.behavior.failRename = true;

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertEquals("payload", tree.readFile("src/a.txt"));
        assertFalse(tree.file("src/b.txt").exists());
    }

    @Test
    public void moveSamePathIsNoOp() throws Exception {
        tree.writeFile("src/a.txt", "payload");

        access.moveItem(tree.permissionUri("src/a.txt"), tree.permissionUri("src/a.txt"));

        assertEquals(0, tree.outputOpenCount);
        assertEquals("payload", tree.readFile("src/a.txt"));
    }

    @Test
    public void renameItemSameDirectoryRenamesAndPropagatesFailure() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        access.renameItem(tree.permissionUri("src/a.txt"), tree.permissionUri("src/b.txt"));
        assertEquals("payload", tree.readFile("src/b.txt"));
        assertFalse(tree.file("src/a.txt").exists());

        tree.writeFile("src/c.txt", "second");
        tree.behavior.failRename = true;
        assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/c.txt"),
                        tree.permissionUri("src/d.txt")));
        assertEquals("second", tree.readFile("src/c.txt"));
        assertFalse(tree.file("src/d.txt").exists());
    }

    @Test
    public void renameItemCrossDirectoryUsesMoveSemantics() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");

        access.renameItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/b.txt"));

        assertEquals("payload", tree.readFile("dst/b.txt"));
        assertFalse(tree.file("src/a.txt").exists());
    }

    @Test
    public void deleteItemPropagatesFailure() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        tree.behavior.failDelete = true;

        assertThrows(FileAccessError.class,
                () -> access.deleteItem(tree.permissionUri("src/a.txt")));
        assertEquals("payload", tree.readFile("src/a.txt"));
    }

    @Test
    public void copyItemRejectsCopyOntoItself() throws Exception {
        tree.writeFile("src/a.txt", "payload");

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/a.txt")));
        assertEquals("payload", tree.readFile("src/a.txt"));
    }

    @Test
    public void copyItemOpensOutputOnlyForActualDestination() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        final File[] opened = {null};
        tree.outputOpener = (uri, file) -> {
            opened[0] = file;
            try {
                return new java.io.FileOutputStream(file);
            } catch (FileNotFoundException e) {
                throw new RuntimeException(e);
            }
        };

        access.copyItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertNotNull(opened[0]);
        assertEquals(tree.file("dst/a.txt").getCanonicalPath(), opened[0].getCanonicalPath());
    }
}
