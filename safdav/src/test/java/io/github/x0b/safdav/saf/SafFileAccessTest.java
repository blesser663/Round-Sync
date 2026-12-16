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

import io.github.x0b.safdav.file.ContentVerification;
import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemExistsException;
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

    private static Uri nestedPermissionUri(String relativePath) {
        return Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary:/" + relativePath);
    }

    private void assertNoTemporaryFiles(String relativeDir) {
        java.io.File[] children = tree.file(relativeDir).listFiles();
        assertNotNull(children);
        for (java.io.File child : children) {
            assertFalse("Unexpected temporary file " + child.getName(),
                    child.getName().startsWith(".safdav-"));
        }
    }

    private java.io.File[] temporaryFiles(String relativeDir, String prefix) {
        java.io.File[] children = tree.file(relativeDir).listFiles();
        assertNotNull(children);
        java.util.List<java.io.File> matches = new java.util.ArrayList<>();
        for (java.io.File child : children) {
            if (child.getName().startsWith(prefix)) {
                matches.add(child);
            }
        }
        return matches.toArray(new java.io.File[0]);
    }

    private java.io.File singleTemporaryFile(String relativeDir, String prefix) {
        java.io.File[] matches = temporaryFiles(relativeDir, prefix);
        assertEquals(1, matches.length);
        return matches[0];
    }

    private static OutputStream partiallyWritingFailure(final File target) throws FileNotFoundException {
        return new OutputStream() {
            private final java.io.FileOutputStream delegate = new java.io.FileOutputStream(target);
            private int written;

            @Override
            public void write(int b) throws IOException {
                delegate.write(b);
                written++;
                if (written >= 3) {
                    throw new IOException("partial write failed");
                }
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                int allowed = Math.max(0, Math.min(length, 3 - written));
                if (allowed > 0) {
                    delegate.write(buffer, offset, allowed);
                    written += allowed;
                }
                if (written >= 3) {
                    throw new IOException("partial write failed");
                }
            }

            @Override
            public void close() throws IOException {
                delegate.close();
            }
        };
    }

    @Test
    public void writeFileWritesExactLengthWithoutOverReading() throws Exception {
        InputStream source = bytes("abcdef");

        access.writeFile(Uri.parse("content://fixture/out"), source, 3L);

        assertEquals("abc", tree.readFile("out"));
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
    public void writeFileZeroLengthDoesNotReadOrWrite() throws Exception {
        tree.writeFile("empty", "existing");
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

        assertEquals(0L, tree.file("empty").length());
    }

    @Test
    public void writeFileUnknownLengthCopiesUntilEof() throws Exception {
        access.writeFile(Uri.parse("content://fixture/unknown"), bytes("all-bytes"), -1L);

        assertEquals("all-bytes", tree.readFile("unknown"));
    }

    @Test
    public void writeFileHandlesShortReads() throws Exception {
        InputStream source = new FilterInputStream(bytes("short-read")) {
            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                return super.read(buffer, offset, Math.min(1, length));
            }
        };

        access.writeFile(Uri.parse("content://fixture/short"), source, 10L);

        assertEquals("short-read", tree.readFile("short"));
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
        TestSafTree.TrackingInputStream source =
                new TestSafTree.TrackingInputStream(bytes("payload"));

        access.writeFile(Uri.parse("content://fixture/out"), source, -1L);

        assertFalse(source.closed);
        assertEquals("payload", tree.readFile("out"));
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

    @Test
    public void renameItemReplacesExistingDestinationAndCleansUpBackup() throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("src/b.txt", "old-content");

        access.renameItem(tree.permissionUri("src/a.txt"), tree.permissionUri("src/b.txt"));

        assertEquals("new-content", tree.readFile("src/b.txt"));
        assertFalse(tree.file("src/a.txt").exists());
        assertNoTemporaryFiles("src");
    }

    @Test
    public void renameItemKeepsDestinationWhenBackupRenameFails() throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.failRenameOnAttempt = 1;

        assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertEquals("old-content", tree.readFile("src/b.txt"));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("src");
    }

    @Test
    public void renameItemRestoresDestinationWhenSourceRenameFailsAfterBackup() throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.failRenameOnAttempt = 2;

        assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertEquals("old-content", tree.readFile("src/b.txt"));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("src");
    }

    @Test
    public void renameItemRollsBackWhenBackupCleanupFails() throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.failDelete = true;

        assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertEquals("old-content", tree.readFile("src/b.txt"));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("src");
    }

    @Test
    public void copyItemReplacingExistingDestinationPreservesOldContentOnPartialWriteFailure() throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.outputOpener = (uri, file) -> partiallyWritingFailure(file);

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
        assertTrue(tree.lastInput().closed);
    }

    @Test
    public void copyItemReplacesExistingDestinationAndCleansUpBackup() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");

        access.copyItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertEquals("replacement", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyItemKeepsOldDestinationWhenStagingBackupFails() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failRenameOnAttempt = 1;

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyItemRestoresOldDestinationWhenStagedRenameFails() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failRenameOnAttempt = 2;

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyItemReplacesExistingDestinationWithZeroByteFile() throws Exception {
        tree.writeFile("src/empty.txt", "");
        tree.writeFile("dst/empty.txt", "old-content");

        access.copyItem(tree.permissionUri("src/empty.txt"), tree.permissionUri("dst/empty.txt"));

        assertTrue(tree.file("dst/empty.txt").isFile());
        assertEquals(0L, tree.file("dst/empty.txt").length());
        assertTrue(tree.file("src/empty.txt").exists());
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void moveDirectoryFailsWithoutDeletingSourceWhenListingFails() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/a.txt", "a");
        tree.writeFile("srcdir/b.txt", "b");
        tree.behavior.failListFilesForDirectory = "srcdir";
        createDirectory("dstparent");

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dstparent/dst")));

        assertEquals("a", tree.readFile("srcdir/a.txt"));
        assertEquals("b", tree.readFile("srcdir/b.txt"));
        assertFalse(tree.file("dstparent/dst").exists());
    }

    @Test
    public void moveDirectoryFailsWithoutDeletingSourceWhenListingIsPartial() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/visible.txt", "visible");
        tree.writeFile("srcdir/secret.txt", "secret");
        tree.behavior.omitChildOnceFromDirectory = "srcdir";
        tree.behavior.omitChildNameOnce = "secret.txt";
        createDirectory("dstparent");

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dstparent/dst")));

        assertEquals("visible", tree.readFile("srcdir/visible.txt"));
        assertEquals("secret", tree.readFile("srcdir/secret.txt"));
        assertFalse(tree.file("dstparent/dst").exists());
    }


    @Test
    public void copyItemRestoresOldDestinationWhenBackupCleanupFails() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failDeleteOnAttempt = 1;

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyItemWithNestedSlashAfterColonPathReplacesExistingDestination()
            throws Exception {
        tree.writeFile("dir/sub/a.txt", "replacement");
        tree.writeFile("dir/sub/dst.txt", "old-content");

        access.copyItem(nestedPermissionUri("dir/sub/a.txt"),
                nestedPermissionUri("dir/sub/dst.txt"));

        assertEquals("replacement", tree.readFile("dir/sub/dst.txt"));
        assertEquals("replacement", tree.readFile("dir/sub/a.txt"));
        assertNoTemporaryFiles("dir/sub");
    }

    @Test
    public void renameItemWithNestedSlashAfterColonPathReplacesExistingDestination()
            throws Exception {
        tree.writeFile("dir/sub/a.txt", "replacement");
        tree.writeFile("dir/sub/dst.txt", "old-content");

        access.renameItem(nestedPermissionUri("dir/sub/a.txt"),
                nestedPermissionUri("dir/sub/dst.txt"));

        assertEquals("replacement", tree.readFile("dir/sub/dst.txt"));
        assertFalse(tree.file("dir/sub/a.txt").exists());
        assertNoTemporaryFiles("dir/sub");
    }

    @Test
    public void renameItemAutoRenameAfterBackupRestoresSourceAndDestination() throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.autoRenameOnAttempt = 2;

        assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("src/b.txt"));
        assertFalse(tree.file("src/b.txt (1)").exists());
        assertNoTemporaryFiles("src");
    }

    @Test
    public void listReturnsFileAccessErrorWhenDirectoryListingIsUnavailable() {
        tree.behavior.failListFilesForDirectory = tree.root.getName();

        assertThrows(FileAccessError.class, () -> access.list(tree.permissionUri("dir")));
    }

    @Test
    public void renameItemRejectsReplacingExistingDirectoryAndPreservesChildren() throws Exception {
        tree.writeFile("src.txt", "new-content");
        createDirectory("dst");
        tree.writeFile("dst/a.txt", "old-a");
        tree.writeFile("dst/nested/b.txt", "old-b");

        assertThrows(ItemExistsException.class,
                () -> access.renameItem(tree.permissionUri("src.txt"),
                        tree.permissionUri("dst")));

        assertEquals("new-content", tree.readFile("src.txt"));
        assertEquals("old-a", tree.readFile("dst/a.txt"));
        assertEquals("old-b", tree.readFile("dst/nested/b.txt"));
        assertTrue(tree.file("dst").isDirectory());
        assertNoTemporaryFiles(".");
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void renameItemRejectsReplacingDirectoryWithExistingFile() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/child.txt", "source-child");
        tree.writeFile("target.txt", "old-target");

        assertThrows(ItemExistsException.class,
                () -> access.renameItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("target.txt")));

        assertEquals("source-child", tree.readFile("srcdir/child.txt"));
        assertEquals("old-target", tree.readFile("target.txt"));
        assertTrue(tree.file("srcdir").isDirectory());
        assertNoTemporaryFiles(".");
    }

    @Test
    public void renameItemRejectsReplacingDirectoryWithDirectory() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/source.txt", "source-child");
        createDirectory("dst");
        tree.writeFile("dst/target.txt", "target-child");

        assertThrows(ItemExistsException.class,
                () -> access.renameItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dst")));

        assertEquals("source-child", tree.readFile("srcdir/source.txt"));
        assertEquals("target-child", tree.readFile("dst/target.txt"));
        assertTrue(tree.file("srcdir").isDirectory());
        assertTrue(tree.file("dst").isDirectory());
        assertNoTemporaryFiles(".");
    }

    @Test
    public void moveItemCrossDirectoryRejectsFileOntoExistingDirectory() throws Exception {
        tree.writeFile("src.txt", "new-content");
        createDirectory("dstparent/dst");
        tree.writeFile("dstparent/dst/child.txt", "keep-child");

        assertThrows(ItemExistsException.class,
                () -> access.moveItem(tree.permissionUri("src.txt"),
                        tree.permissionUri("dstparent/dst")));

        assertEquals("new-content", tree.readFile("src.txt"));
        assertEquals("keep-child", tree.readFile("dstparent/dst/child.txt"));
        assertNoTemporaryFiles(".");
        assertNoTemporaryFiles("dstparent/dst");
    }

    @Test
    public void moveItemCrossDirectoryRejectsDirectoryOntoExistingFile() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/child.txt", "source-child");
        createDirectory("dstparent");
        tree.writeFile("dstparent/target.txt", "old-target");

        assertThrows(ItemExistsException.class,
                () -> access.moveItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dstparent/target.txt")));

        assertEquals("source-child", tree.readFile("srcdir/child.txt"));
        assertEquals("old-target", tree.readFile("dstparent/target.txt"));
        assertNoTemporaryFiles(".");
        assertNoTemporaryFiles("dstparent");
    }

    @Test
    public void writeFileRejectsSilentlyDiscardedContentAndPreservesExistingFile() throws Exception {
        tree.writeFile("existing.txt", "original");
        tree.outputOpener = (uri, file) -> new ByteArrayOutputStream();

        assertThrows(FileAccessError.class,
                () -> access.writeFile(Uri.parse("content://fixture/existing.txt"),
                        bytes("replacement"), 11L));

        assertEquals("original", tree.readFile("existing.txt"));
    }

    @Test
    public void createFileRemovesSilentlyDiscardedDestination() throws Exception {
        tree.outputOpener = (uri, file) -> new ByteArrayOutputStream();

        assertThrows(FileAccessError.class, () -> access.createFile(
                tree.permissionUri("discard.txt"), "discard.txt", "text/plain",
                bytes("payload"), 7L));

        assertFalse(tree.file("discard.txt").exists());
    }

    @Test
    public void copyItemReplacingExistingDestinationRejectsSilentDiscardAndPreservesOriginal()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.outputOpener = (uri, file) -> new ByteArrayOutputStream();

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyItemReplacingExistingDestinationRejectsTruncatedPersistedContent()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.outputOpener = (uri, file) -> TestSafTree.truncatingStream(file, 4);

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyItemRestoresOriginalWhenFinalDestinationVerificationFails()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.truncateOnRenameToName = "a.txt";
        tree.behavior.truncateOnRenameBytes = 3;

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyItemReplacingExistingDestinationIgnoresIncorrectLengthMetadata()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.lengthResolver = file -> 9999L;

        access.copyItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertEquals("replacement", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void renameItemReplacingExistingDestinationIgnoresUnavailableLengthMetadata()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.lengthResolver = file -> -1L;

        access.renameItem(tree.permissionUri("src/a.txt"), tree.permissionUri("src/b.txt"));

        assertEquals("replacement", tree.readFile("src/b.txt"));
        assertFalse(tree.file("src/a.txt").exists());
        assertNoTemporaryFiles("src");
    }

    @Test
    public void renameItemReplacingExistingDestinationWithZeroByteContentPersistsEmptyFile()
            throws Exception {
        tree.writeFile("src/a.txt", "");
        tree.writeFile("src/b.txt", "old-content");

        access.renameItem(tree.permissionUri("src/a.txt"), tree.permissionUri("src/b.txt"));

        assertTrue(tree.file("src/b.txt").isFile());
        assertEquals(0L, tree.file("src/b.txt").length());
        assertFalse(tree.file("src/a.txt").exists());
        assertNoTemporaryFiles("src");
    }

    @Test
    public void moveItemCrossDirectoryReplacesExistingDestinationAndCleansUpBackup()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");

        access.moveItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertEquals("new-content", tree.readFile("dst/a.txt"));
        assertFalse(tree.file("src/a.txt").exists());
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void moveItemCrossDirectoryReplacingDestinationPreservesOldWhenSourceDeleteFails()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failDeleteOnAttempt = 1;

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertNoTemporaryFiles("src");
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void moveItemCrossDirectoryReplacingDestinationRestoresBothOnFinalVerificationFailure()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.truncateOnRenameToName = "a.txt";
        tree.behavior.truncateOnRenameBytes = 3;

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertNoTemporaryFiles("src");
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void moveItemCrossDirectoryReplacingDestinationRestoresBothOnBackupCleanupFailure()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failDeleteOnAttempt = 2;

        assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertNoTemporaryFiles("src");
        assertNoTemporaryFiles("dst");
    }

    private static Uri documentUri(String relativePath) {
        return Uri.parse("content://com.android.externalstorage.documents/document/primary:"
                + relativePath);
    }

    private static Uri hierarchicalDocumentUri(String relativePath) {
        String docId = java.net.URLEncoder.encode("primary:" + relativePath)
                .replace("%2F", "%2F");
        return Uri.parse("content://com.android.externalstorage.documents/tree/primary%3A/document/"
                + docId);
    }

    @Test
    public void writeFileDocumentUriStagesReplacementAndRestoresOriginalOnCorruption()
            throws Exception {
        tree.writeFile("dir/file.txt", "original");
        tree.behavior.truncateOnRenameToName = "file.txt";
        tree.behavior.truncateOnRenameBytes = 3;

        assertThrows(FileAccessError.class,
                () -> access.writeFile(documentUri("/dir/file.txt"),
                        bytes("replacement"), 11L));

        assertEquals("original", tree.readFile("dir/file.txt"));
        assertNoTemporaryFiles("dir");
    }

    @Test
    public void writeFileHierarchicalDocumentUriStagesReplacementAndRejectsSilentDiscard()
            throws Exception {
        tree.writeFile("dir/file.txt", "original");
        tree.outputOpener = (uri, file) -> new ByteArrayOutputStream();

        assertThrows(FileAccessError.class,
                () -> access.writeFile(hierarchicalDocumentUri("/dir/file.txt"),
                        bytes("replacement"), 11L));

        assertEquals("original", tree.readFile("dir/file.txt"));
        assertNoTemporaryFiles("dir");
    }

    @Test
    public void writeFileDocumentUriReplacesWithZeroByteContent() throws Exception {
        tree.writeFile("dir/file.txt", "original");

        access.writeFile(documentUri("/dir/file.txt"), bytes(""), 0L);

        assertTrue(tree.file("dir/file.txt").isFile());
        assertEquals(0L, tree.file("dir/file.txt").length());
        assertNoTemporaryFiles("dir");
    }

    @Test
    public void writeFileDocumentUriIgnoresIncorrectLengthMetadata() throws Exception {
        tree.writeFile("dir/file.txt", "original");
        tree.behavior.lengthResolver = file -> 9999L;

        access.writeFile(documentUri("/dir/file.txt"), bytes("new-body"), 8L);

        assertEquals("new-body", tree.readFile("dir/file.txt"));
        assertNoTemporaryFiles("dir");
    }

    @Test
    public void writeFileRejectsDocumentWithoutTreeParentWhenExisting() throws Exception {
        tree.writeFile("bare.txt", "original");
        Uri bareDocument = Uri.parse(
                "content://thirdparty.documents/document/bare.txt");

        assertThrows(FileAccessError.class,
                () -> access.writeFile(bareDocument, bytes("replacement"), 11L));

        assertEquals("original", tree.readFile("bare.txt"));
        assertNoTemporaryFiles(".");
    }

    @Test
    public void renameDirectorySameParentMovesInventoryAndCleansUp() throws Exception {
        createDirectory("src/dir");
        tree.writeFile("src/dir/a.txt", "a");
        tree.writeFile("src/dir/nested/b.txt", "b");

        access.renameItem(tree.permissionUri("src/dir"),
                tree.permissionUri("src/renamed"));

        assertFalse(tree.file("src/dir").exists());
        assertTrue(tree.file("src/renamed").isDirectory());
        assertEquals("a", tree.readFile("src/renamed/a.txt"));
        assertEquals("b", tree.readFile("src/renamed/nested/b.txt"));
        assertNoTemporaryFiles("src");
    }

    @Test
    public void moveDirectoryCrossParentCopiesVerifiesThenDeletesSource() throws Exception {
        createDirectory("src/dir");
        tree.writeFile("src/dir/a.txt", "a");
        tree.writeFile("src/dir/nested/b.txt", "b");
        createDirectory("dst");

        access.moveItem(tree.permissionUri("src/dir"), tree.permissionUri("dst/dir"));

        assertFalse(tree.file("src/dir").exists());
        assertTrue(tree.file("dst/dir").isDirectory());
        assertEquals("a", tree.readFile("dst/dir/a.txt"));
        assertEquals("b", tree.readFile("dst/dir/nested/b.txt"));
        assertNoTemporaryFiles("src");
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void copyReplacementWithTransientBackupProbeFailurePreservesOriginal()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failRenameOnAttempt = 1;
        boolean[] failed = {false};
        File dst = tree.file("dst");
        tree.behavior.listFilesHook = (directory, attempt) -> {
            if (!failed[0] && tree.behavior.renameAttempts >= 1
                    && directory.equals(dst)) {
                failed[0] = true;
                return true;
            }
            return false;
        };

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        java.io.File staging = singleTemporaryFile("dst", ".safdav-copy-");
        assertEquals("replacement", new String(java.nio.file.Files.readAllBytes(staging.toPath()),
                StandardCharsets.UTF_8));
        assertEquals(0, temporaryFiles("dst", ".safdav-backup-").length);
        assertTrue(error.getMessage().contains("Could not determine whether previous destination backup exists"));
        assertTrue(error.getMessage().contains("current content preserved at"));
        assertTrue(error.getMessage().contains(".safdav-backup-"));
        assertTrue(error.getMessage().contains("Temporary staged copy retained at"));
        assertTrue(error.getMessage().contains(staging.getName()));
    }

    @Test
    public void writeFileBackupDeleteReportsSuccessWithoutRemovingRestoresOriginal()
            throws Exception {
        tree.writeFile("dir/file.txt", "original");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.writeFile(documentUri("/dir/file.txt"),
                        bytes("replacement"), 11L));

        assertTrue(error.getMessage().contains("Previous destination backup remains at"));
        assertEquals("original", tree.readFile("dir/file.txt"));
        assertNoTemporaryFiles("dir");
    }

    @Test
    public void copyItemBackupDeleteReportsSuccessWithoutRemovingRestoresOriginal()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Previous destination backup remains at"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void moveItemBackupDeleteReportsSuccessWithoutRemovingRestoresBoth()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Previous destination backup remains at"));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertNoTemporaryFiles("src");
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void renameItemBackupDeleteReportsSuccessWithoutRemovingRestoresBoth()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertTrue(error.getMessage().contains("Previous destination backup remains at"));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("src/b.txt"));
        assertNoTemporaryFiles("src");
    }

    @Test
    public void replacementBackupDeleteProbeUnknownRetainsBackupAndCurrentContent()
            throws Exception {
        tree.writeFile("dir/file.txt", "original");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";
        tree.behavior.existsHook = (file, deleteAttempts) ->
                file.getName().startsWith(".safdav-backup-") && deleteAttempts >= 1;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.writeFile(documentUri("/dir/file.txt"),
                        bytes("replacement"), 11L));

        assertTrue(error.getMessage().contains(
                "Could not determine whether previous destination backup exists at"));
        assertTrue(error.getMessage().contains("current content preserved at"));
        boolean sawDeleteProbeDiagnostic = false;
        for (Throwable suppressed : error.getSuppressed()) {
            if (suppressed.getMessage() != null && suppressed.getMessage().contains(
                    "Could not determine whether previous destination backup was removed at")) {
                sawDeleteProbeDiagnostic = true;
            }
        }
        assertTrue(error.getMessage(), sawDeleteProbeDiagnostic);
        assertEquals("replacement", tree.readFile("dir/file.txt"));
        File backup = singleTemporaryFile("dir", ".safdav-backup-");
        assertEquals("original", new String(java.nio.file.Files.readAllBytes(backup.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void stagingProbeUnknownAfterFailedRollbackReportsRetainedStaging()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failRenameOnAttempt = 2;
        tree.behavior.existsHook = (file, deleteAttempts) ->
                (file.getName().startsWith(".safdav-copy-")
                        || file.getName().startsWith(".safdav-backup-"))
                        && tree.behavior.renameAttempts >= 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains(
                "Could not determine whether previous destination backup exists at"));
        assertTrue(error.getMessage().contains("Temporary staged copy state is unknown at"));
        File staging = singleTemporaryFile("dst", ".safdav-copy-");
        assertEquals("replacement", new String(java.nio.file.Files.readAllBytes(staging.toPath()),
                StandardCharsets.UTF_8));
        File backup = singleTemporaryFile("dst", ".safdav-backup-");
        assertEquals("old-content", new String(java.nio.file.Files.readAllBytes(backup.toPath()),
                StandardCharsets.UTF_8));
        assertFalse(tree.file("dst/a.txt").exists());
    }

    @Test
    public void autoRenamedNewContentCleanedAfterSuccessfulRollback() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.autoRenameOnAttempt = 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Could not verify replaced destination"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertFalse(tree.file("dst/a.txt (1)").exists());
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void autoRenamedNewContentRetainedAndReportedAfterFailedRollback()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.autoRenameOnAttempt = 2;
        tree.behavior.failRenameOnAttempt = 3;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Could not restore previous destination"));
        assertTrue(error.getMessage().contains(
                "Auto-renamed replacement content retained at"));
        assertFalse(tree.file("dst/a.txt").exists());
        assertEquals("replacement", tree.readFile("dst/a.txt (1)"));
        File backup = singleTemporaryFile("dst", ".safdav-backup-");
        assertEquals("old-content", new String(java.nio.file.Files.readAllBytes(backup.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void stagingCleanupPostProbeDetectsDeleteReportedSuccess() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failRenameOnAttempt = 1;
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-copy-";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Temporary file remains at"));
        File staging = singleTemporaryFile("dst", ".safdav-copy-");
        assertEquals("replacement", new String(java.nio.file.Files.readAllBytes(staging.toPath()),
                StandardCharsets.UTF_8));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals(0, temporaryFiles("dst", ".safdav-backup-").length);
    }

    @Test
    public void renameRollbackFailureLeavesStoredAndReportedContent() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.truncateOnRenameToName = "b.txt";
        tree.behavior.truncateOnRenameBytes = 3;
        tree.behavior.failRenameOnAttempt = 3;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertTrue(error.getMessage().contains("Could not restore renamed source"));
        assertTrue(error.getMessage().contains("new content remains at"));
        assertTrue(error.getMessage().contains("previous destination backup remains at"));
        assertFalse(tree.file("src/a.txt").exists());
        assertEquals("rep", tree.readFile("src/b.txt"));
        File backup = singleTemporaryFile("src", ".safdav-backup-");
        assertEquals("old-content", new String(java.nio.file.Files.readAllBytes(backup.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void plainRenameFalseAfterMoveReconcilesSource() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        tree.behavior.renameFalseAfterMovingOnAttempt = 1;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertTrue(error.getMessage().contains("Rename returned false"));
        assertEquals("payload", tree.readFile("src/a.txt"));
        assertFalse(tree.file("src/b.txt").exists());
        assertNoTemporaryFiles("src");
    }

    @Test
    public void plainRenameFalseAfterMoveAndFailedReconciliationReportsContent()
            throws Exception {
        tree.writeFile("src/a.txt", "payload");
        tree.behavior.renameFalseAfterMovingOnAttempt = 1;
        tree.behavior.failRenameOnAttempt = 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertTrue(error.getMessage().contains(
                "Could not restore renamed item to a.txt"));
        assertTrue(error.getMessage().contains("content remains at"));
        assertFalse(tree.file("src/a.txt").exists());
        assertEquals("payload", tree.readFile("src/b.txt"));
    }

    @Test
    public void replacingRenameFalseAfterMoveReconcilesSourceAndDestination()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.renameFalseAfterMovingOnAttempt = 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertTrue(error.getMessage().contains("Rename returned false"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("src/b.txt"));
        assertNoTemporaryFiles("src");
    }

    @Test
    public void moveReplacementSourceUnsafeRestoresBackupAndPreservesReplacement()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";
        File source = tree.file("src/a.txt");
        tree.outputOpener = (uri, file) -> {
            if (file.getAbsolutePath().equals(source.getAbsolutePath())) {
                throw new FileNotFoundException("source restore output unavailable");
            }
            return new java.io.FileOutputStream(file);
        };

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Could not restore moved source"));
        assertTrue(error.getMessage().contains("previous destination restored at"));
        assertTrue(error.getMessage().contains("replacement content preserved at"));
        assertFalse(tree.file("src/a.txt").exists());
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        File preserved = singleTemporaryFile("dst", ".safdav-rollback-");
        assertEquals("new-content", new String(java.nio.file.Files.readAllBytes(preserved.toPath()),
                StandardCharsets.UTF_8));
        assertEquals(0, temporaryFiles("dst", ".safdav-backup-").length);
    }

    @Test
    public void moveReplacementSourceUnsafeAndTargetProbeUnknownReportsBackup()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";
        File destination = tree.file("dst/a.txt");
        tree.behavior.existsHook = (file, deleteAttempts) ->
                file.getAbsolutePath().equals(destination.getAbsolutePath())
                        && deleteAttempts >= 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Could not restore moved source"));
        assertTrue(error.getMessage().contains("could not inspect destination"));
        assertTrue(error.getMessage().contains("previous destination backup remains at"));
        assertFalse(tree.file("src/a.txt").exists());
        assertEquals("new-content", tree.readFile("dst/a.txt"));
        File backup = singleTemporaryFile("dst", ".safdav-backup-");
        assertEquals("old-content", new String(java.nio.file.Files.readAllBytes(backup.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void contentVerificationPreservesFailureMessageOnReadError() throws Exception {
        ContentVerification.Fingerprint fingerprint =
                ContentVerification.fingerprint(bytes("payload"));
        InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read failed");
            }
        };

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> ContentVerification.verify(failing, fingerprint,
                        "Custom content verification failed"));

        assertEquals("Custom content verification failed", error.getMessage());
        assertTrue(error.getCause() instanceof IOException);
    }

    @Test
    public void replacementWithTransientBackupProbeFailureRestoresOriginalAndCleansUp()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.truncateOnRenameToName = "a.txt";
        tree.behavior.truncateOnRenameBytes = 3;
        boolean[] failed = {false};
        File dst = tree.file("dst");
        tree.behavior.listFilesHook = (directory, attempt) -> {
            if (!failed[0] && tree.behavior.renameAttempts >= 2
                    && directory.equals(dst)) {
                failed[0] = true;
                return true;
            }
            return false;
        };

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("src/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    @Config(sdk = 23)
    public void api23UnknownSourceTypeFailsMoveClosed() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.typeResolver = file -> null;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Could not determine source type for move at"));
        assertEquals("payload", tree.readFile("src/a.txt"));
        assertFalse(tree.file("dst/a.txt").exists());
    }

    @Test
    @Config(sdk = 23)
    public void api23UnknownDestinationTypeFailsMoveClosed() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        tree.writeFile("dst/a.txt", "old-content");
        File destination = tree.file("dst/a.txt");
        tree.behavior.typeResolver = file -> file.getAbsolutePath()
                .equals(destination.getAbsolutePath()) ? null : "text/plain";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Could not determine destination type for move at"));
        assertEquals("payload", tree.readFile("src/a.txt"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    @Config(sdk = 23)
    public void api23TypeProbeFailureFailsReplacementClosed() throws Exception {
        tree.writeFile("dst/a.txt", "old-content");
        File destination = tree.file("dst/a.txt");
        tree.behavior.typeResolver = file -> {
            if (file.getAbsolutePath().equals(destination.getAbsolutePath())) {
                throw new IllegalStateException("type probe failed");
            }
            return "text/plain";
        };

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.writeFile(tree.permissionUri("dst/a.txt"),
                        bytes("replacement"), 11L));

        assertTrue(error.getMessage().contains("Could not determine existing document type"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertNoTemporaryFiles("dst");
    }

    @Test
    public void autoRenamedNewContentAndStagingCleanupFailuresAreBothReported()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.autoRenameOnAttempt = 2;
        tree.behavior.leaveSourceCopyOnRenameAttempt = 2;
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = "";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains("Temporary file remains at"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "Auto-renamed replacement content retained at"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("replacement", tree.readFile("dst/a.txt (1)"));
        File staging = singleTemporaryFile("dst", ".safdav-copy-");
        assertEquals("replacement", new String(java.nio.file.Files.readAllBytes(staging.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void writeFilePreRollbackStagingCleanupFailureIsReported() throws Exception {
        tree.writeFile("dst/a.txt", "old-content");
        tree.outputOpener = (uri, file) -> partiallyWritingFailure(file);
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-copy-";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.writeFile(tree.permissionUri("dst/a.txt"),
                        bytes("replacement"), 11L));

        assertTrue(error.getMessage(), error.getMessage().contains("partial write failed"));
        assertTrue(error.getMessage(), error.getMessage().contains("Temporary file remains at"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        File staging = singleTemporaryFile("dst", ".safdav-copy-");
        assertEquals("rep", new String(java.nio.file.Files.readAllBytes(staging.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void stageCopyPreRollbackCleanupFailureIsReported() throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.outputOpener = (uri, file) -> partiallyWritingFailure(file);
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-copy-";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains("partial write failed"));
        assertTrue(error.getMessage(), error.getMessage().contains("Temporary file remains at"));
        assertEquals("old-content", tree.readFile("dst/a.txt"));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        File staging = singleTemporaryFile("dst", ".safdav-copy-");
        assertEquals("new", new String(java.nio.file.Files.readAllBytes(staging.toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void createFileCleanupReportsRetainedDestinationWhenDeleteLies() throws Exception {
        tree.outputOpener = (uri, file) -> new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed");
            }
        };
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = "partial.txt";

        FileAccessError error = assertThrows(FileAccessError.class, () -> access.createFile(
                tree.permissionUri("partial.txt"), "partial.txt", "text/plain",
                bytes("payload"), -1L));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Incomplete destination remains at"));
        assertTrue(tree.file("partial.txt").exists());
    }

    @Test
    public void createFileCleanupReportsUnknownDestinationWhenPostProbeFails() throws Exception {
        tree.outputOpener = (uri, file) -> new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed");
            }
        };
        tree.behavior.existsHook = (file, deleteAttempts) ->
                deleteAttempts >= 1 && file.getName().equals("partial.txt");

        FileAccessError error = assertThrows(FileAccessError.class, () -> access.createFile(
                tree.permissionUri("partial.txt"), "partial.txt", "text/plain",
                bytes("payload"), -1L));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Could not confirm cleanup of incomplete destination at"));
        assertTrue(error.getMessage(), error.getMessage().contains("write failed"));
    }

    @Test
    public void copyItemCleanupReportsRetainedDestinationWhenDeleteLies() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.outputOpener = (uri, file) -> new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed");
            }
        };
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = "a.txt";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Incomplete destination remains at"));
        assertEquals("payload", tree.readFile("src/a.txt"));
        assertTrue(tree.file("dst/a.txt").exists());
    }

    @Test
    public void copyDirectoryCleanupReportsRetainedDestinationWhenDeleteLies() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/a.txt", "a");
        createDirectory("dstparent");
        tree.behavior.failListFilesForDirectory = "srcdir";
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = "dst";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dstparent/dst")));

        assertTrue(error.getMessage(), error.getMessage().contains("Could not list source directory"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "Incomplete destination remains at"));
        assertTrue(tree.file("dstparent/dst").isDirectory());
        assertEquals("a", tree.readFile("srcdir/a.txt"));
    }

    @Test
    public void moveCrossDirectoryDeleteFalseAfterRemovingSourceCompletesMove() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.deleteFalseAfterRemovingOnAttempt = 1;

        access.moveItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertEquals("payload", tree.readFile("dst/a.txt"));
        assertFalse(tree.file("src/a.txt").exists());
    }

    @Test
    public void moveCrossDirectoryDeleteThrowsAfterRemovingSourceCompletesMove() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.deleteThrowsAfterRemovingOnAttempt = 1;

        access.moveItem(tree.permissionUri("src/a.txt"), tree.permissionUri("dst/a.txt"));

        assertEquals("payload", tree.readFile("dst/a.txt"));
        assertFalse(tree.file("src/a.txt").exists());
    }

    @Test
    public void moveCrossDirectoryRetainedSourceAfterDeleteReportsBothLocations() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.failDeleteOnAttempt = 1;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Moved source remains at " + tree.permissionUri("src/a.txt")));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "destination preserved at " + tree.permissionUri("dst/a.txt")));
        assertEquals("payload", tree.readFile("src/a.txt"));
        assertEquals("payload", tree.readFile("dst/a.txt"));
    }

    @Test
    public void moveCrossDirectoryRetainedSourceReportsUnknownDestinationState() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.failDeleteOnAttempt = 1;
        tree.behavior.existsHook = (file, deleteAttempts) ->
                deleteAttempts >= 1 && file.getParentFile() != null
                        && "dst".equals(file.getParentFile().getName());

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Moved source remains at " + tree.permissionUri("src/a.txt")));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "destination state is unknown at " + tree.permissionUri("dst/a.txt")));
        assertEquals("payload", tree.readFile("src/a.txt"));
        assertEquals("payload", tree.readFile("dst/a.txt"));
    }

    @Test
    public void moveCrossDirectorySourceRemainingAfterDeleteReportedSuccessReportsBoth()
            throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = "a.txt";

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Moved source remains at " + tree.permissionUri("src/a.txt")));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "destination preserved at " + tree.permissionUri("dst/a.txt")));
        assertEquals("payload", tree.readFile("src/a.txt"));
        assertEquals("payload", tree.readFile("dst/a.txt"));
    }

    @Test
    public void replacementRestorePreservedReportsActualRestoredLocation() throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failDeleteOnAttempt = 1;
        tree.behavior.failRenameOnAttempt = 4;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage().contains("Could not restore previous destination"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "replacement content preserved at " + tree.permissionUri("dst/a.txt")));
        assertFalse(error.getMessage().contains(".safdav-rollback-"));
        assertEquals("replacement", tree.readFile("dst/a.txt"));
        File backup = singleTemporaryFile("dst", ".safdav-backup-");
        assertEquals("old-content", new String(java.nio.file.Files.readAllBytes(backup.toPath()),
                StandardCharsets.UTF_8));
        assertEquals(0, temporaryFiles("dst", ".safdav-copy-").length);
        assertEquals(0, temporaryFiles("dst", ".safdav-rollback-").length);
    }

    @Test
    public void createFileWhenCreateReturnsNullPreservesConcurrentDestination() throws Exception {
        createDirectory("dst");
        tree.behavior.beforeCreateFile = (directory, displayName) -> {
            try {
                tree.writeFile("dst/b.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.createFileReturnsNullOnAttempt = 1;

        assertThrows(FileAccessError.class, () -> access.createFile(
                tree.permissionUri("dst/b.txt"), "b.txt", "text/plain"));

        assertEquals("other-writer", tree.readFile("dst/b.txt"));
        assertFalse(tree.file("dst/b.txt (1)").exists());
    }

    @Test
    public void createFileWhenCreateThrowsPreservesConcurrentDestination() throws Exception {
        createDirectory("dst");
        tree.behavior.beforeCreateFile = (directory, displayName) -> {
            try {
                tree.writeFile("dst/b.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.createFileThrowsOnAttempt = 1;

        assertThrows(FileAccessError.class, () -> access.createFile(
                tree.permissionUri("dst/b.txt"), "b.txt", "text/plain"));

        assertEquals("other-writer", tree.readFile("dst/b.txt"));
        assertFalse(tree.file("dst/b.txt (1)").exists());
    }

    @Test
    public void createFileAutoRenameCleansOnlyOwnedRenamedHandle() throws Exception {
        createDirectory("dst");
        tree.behavior.beforeCreateFile = (directory, displayName) -> {
            try {
                tree.writeFile("dst/b.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.autoRenameCreateFileOnAttempt = 1;

        assertThrows(ItemExistsException.class, () -> access.createFile(
                tree.permissionUri("dst/b.txt"), "b.txt", "text/plain"));

        assertEquals("other-writer", tree.readFile("dst/b.txt"));
        assertFalse(tree.file("dst/b.txt (1)").exists());
    }

    @Test
    public void copyFileWhenCreateReturnsNullPreservesConcurrentDestination() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.beforeCreateFile = (directory, displayName) -> {
            try {
                tree.writeFile("dst/b.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.createFileReturnsNullOnAttempt = 1;

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/b.txt")));

        assertEquals("payload", tree.readFile("src/a.txt"));
        assertEquals("other-writer", tree.readFile("dst/b.txt"));
        assertFalse(tree.file("dst/b.txt (1)").exists());
    }

    @Test
    public void copyFileAutoRenameCleansOnlyOwnedRenamedHandle() throws Exception {
        tree.writeFile("src/a.txt", "payload");
        createDirectory("dst");
        tree.behavior.beforeCreateFile = (directory, displayName) -> {
            try {
                tree.writeFile("dst/b.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.autoRenameCreateFileOnAttempt = 1;

        assertThrows(ItemExistsException.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/b.txt")));

        assertEquals("payload", tree.readFile("src/a.txt"));
        assertEquals("other-writer", tree.readFile("dst/b.txt"));
        assertFalse(tree.file("dst/b.txt (1)").exists());
    }

    @Test
    public void copyDirectoryWhenCreateReturnsNullPreservesConcurrentDirectory() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/a.txt", "a");
        createDirectory("dstparent");
        tree.behavior.beforeCreateDirectory = (directory, displayName) -> {
            try {
                tree.writeFile("dstparent/dst/other.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.createDirectoryReturnsNullOnAttempt = 1;

        assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dstparent/dst")));

        assertEquals("other-writer", tree.readFile("dstparent/dst/other.txt"));
        assertFalse(tree.file("dstparent/dst (1)").exists());
    }

    @Test
    public void copyDirectoryAutoRenameCleansOnlyOwnedRenamedDirectory() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/a.txt", "a");
        createDirectory("dstparent");
        tree.behavior.beforeCreateDirectory = (directory, displayName) -> {
            try {
                tree.writeFile("dstparent/dst/other.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.autoRenameCreateDirectoryOnAttempt = 1;

        assertThrows(ItemExistsException.class,
                () -> access.copyItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dstparent/dst")));

        assertEquals("other-writer", tree.readFile("dstparent/dst/other.txt"));
        assertFalse(tree.file("dstparent/dst (1)").exists());
    }

    @Test
    public void copyDirectoryCleanupPreservesUnexpectedConcurrentEntry() throws Exception {
        createDirectory("srcdir");
        tree.writeFile("srcdir/a.txt", "a");
        createDirectory("dstparent");
        tree.outputOpener = (uri, file) -> {
            try {
                tree.writeFile("dstparent/dst/extra.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            return new OutputStream() {
                @Override
                public void write(int b) throws IOException {
                    throw new IOException("write failed");
                }
            };
        };

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("srcdir"),
                        tree.permissionUri("dstparent/dst")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Incomplete destination remains at"));
        assertEquals("other-writer", tree.readFile("dstparent/dst/extra.txt"));
        assertFalse(tree.file("dstparent/dst/a.txt").exists());
    }

    @Test
    public void copyReplacementRestoreVerificationFailureReportsFreshBackupState()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";
        tree.behavior.truncateOnRenameToName = "a.txt";
        tree.behavior.truncateOnRenameBytes = 3;
        tree.behavior.truncateOnRenameMatchAttempt = 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Could not restore previous destination"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "previous destination backup is missing at"));
        assertFalse(error.getMessage(), error.getMessage().contains(
                "previous destination backup remains at"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "destination content remains at " + tree.permissionUri("dst/a.txt")));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "replacement content preserved at"));
        assertEquals("old", tree.readFile("dst/a.txt"));
        assertEquals(0, temporaryFiles("dst", ".safdav-backup-").length);
        File preserved = singleTemporaryFile("dst", ".safdav-rollback-");
        assertEquals("replacement", new String(java.nio.file.Files.readAllBytes(
                preserved.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void moveReplacementRestoreVerificationFailureReportsFreshBackupState()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.failDeleteOnAttempt = 1;
        tree.behavior.truncateOnRenameToName = "a.txt";
        tree.behavior.truncateOnRenameBytes = 3;
        tree.behavior.truncateOnRenameMatchAttempt = 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Could not restore previous destination"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "previous destination backup is missing at"));
        assertFalse(error.getMessage(), error.getMessage().contains(
                "previous destination backup remains at"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "destination content remains at " + tree.permissionUri("dst/a.txt")));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old", tree.readFile("dst/a.txt"));
        File preserved = singleTemporaryFile("dst", ".safdav-rollback-");
        assertEquals("new-content", new String(java.nio.file.Files.readAllBytes(
                preserved.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void renameReplacementRestoreVerificationFailureReportsFreshBackupState()
            throws Exception {
        tree.writeFile("src/a.txt", "new-content");
        tree.writeFile("src/b.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";
        tree.behavior.truncateOnRenameToName = "b.txt";
        tree.behavior.truncateOnRenameBytes = 3;
        tree.behavior.truncateOnRenameMatchAttempt = 2;

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("src/b.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Could not restore previous destination"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "previous destination backup is missing at"));
        assertFalse(error.getMessage(), error.getMessage().contains(
                "previous destination backup remains at"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "destination content remains at " + tree.permissionUri("src/b.txt")));
        assertEquals("new-content", tree.readFile("src/a.txt"));
        assertEquals("old", tree.readFile("src/b.txt"));
    }

    @Test
    public void restorePreservedReportsMissingWhenNeitherPreservedNorTargetRemains()
            throws Exception {
        tree.writeFile("src/a.txt", "replacement");
        tree.writeFile("dst/a.txt", "old-content");
        tree.behavior.deleteReportsSuccessWithoutRemovingPrefix = ".safdav-backup-";
        tree.behavior.afterRename = (newFile, attempt) -> {
            if (attempt != 4) {
                return;
            }
            try {
                java.nio.file.Files.deleteIfExists(newFile.toPath());
                File[] siblings = newFile.getParentFile().listFiles();
                if (siblings != null) {
                    for (File sibling : siblings) {
                        if (sibling.getName().startsWith(".safdav-rollback-")) {
                            java.nio.file.Files.deleteIfExists(sibling.toPath());
                        }
                    }
                }
            } catch (IOException ignored) {
                // Test fixture best effort removal.
            }
        };

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.copyItem(tree.permissionUri("src/a.txt"),
                        tree.permissionUri("dst/a.txt")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Could not restore previous destination"));
        assertTrue(error.getMessage(), error.getMessage().contains(
                "replacement content is missing at"));
        assertFalse(error.getMessage(), error.getMessage().contains(
                "replacement content preserved at"));
        assertFalse(tree.file("dst/a.txt").exists());
        assertEquals("replacement", tree.readFile("src/a.txt"));
    }

    @Test
    public void createFileExistingDestinationPreservesContent() throws Exception {
        createDirectory("dst");
        tree.writeFile("dst/b.txt", "other-writer");

        assertThrows(ItemExistsException.class, () -> access.createFile(
                tree.permissionUri("dst/b.txt"), "b.txt", "text/plain"));

        assertEquals("other-writer", tree.readFile("dst/b.txt"));
        assertFalse(tree.file("dst/b.txt (1)").exists());
        assertFalse(tree.file("dst/b.txt (1)").isDirectory());
    }

    @Test
    public void createDirectoryWhenCreateThrowsPreservesConcurrentDirectory() throws Exception {
        createDirectory("dstparent");
        tree.behavior.beforeCreateDirectory = (directory, displayName) -> {
            try {
                tree.writeFile("dstparent/dst/other.txt", "other-writer");
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        tree.behavior.createDirectoryThrowsOnAttempt = 1;

        assertThrows(FileAccessError.class, () -> access.createDirectory(
                tree.permissionUri("dstparent/dst")));

        assertEquals("other-writer", tree.readFile("dstparent/dst/other.txt"));
        assertFalse(tree.file("dstparent/dst (1)").exists());
    }
}
