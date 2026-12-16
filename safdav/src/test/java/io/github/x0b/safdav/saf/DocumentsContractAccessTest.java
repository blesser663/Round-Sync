package io.github.x0b.safdav.saf;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.CursorWrapper;
import android.database.MatrixCursor;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import io.github.x0b.safdav.file.ContentVerification;
import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemExistsException;
import io.github.x0b.safdav.file.ItemNotFoundException;
import io.github.x0b.safdav.file.SafItem;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class DocumentsContractAccessTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
    }

    private static Uri permissionUri(String relativePath) {
        return Uri.parse("content://com.android.externalstorage.documents/tree/primary:" + relativePath);
    }

    private static final class FakeOperations implements DocumentsContractAccess.DocumentsContractOperations {
        Uri createResult;
        boolean deleteResult = true;
        Uri moveResult;
        Uri renameResult;
        boolean deleteSucceedsWithoutRemoving;
        final Set<Uri> unknownLookupsAfterDelete = new HashSet<>();
        FileNotFoundException createException;
        FileNotFoundException deleteException;
        FileNotFoundException moveException;
        FileNotFoundException renameException;
        String createDisplayNameOverride;
        String moveDisplayNameOverride;
        String renameDisplayNameOverride;
        final Map<Uri, String> displayNames = new HashMap<>();
        final List<Uri> deleted = new ArrayList<>();
        final List<Uri> renamedTargets = new ArrayList<>();
        final List<String> calls = new ArrayList<>();
        final List<Uri[]> moves = new ArrayList<>();
        int failMoveOnCall = -1;
        int moveCalls;
        Uri lastCreateParent;
        String lastCreateMime;
        String lastCreateName;
        Uri lastMoveSource;
        Uri lastMoveSourceParent;
        Uri lastMoveTargetParent;
        String lastRenameName;
        DocumentsContractAccess.DocumentType documentTypeResult =
                DocumentsContractAccess.DocumentType.FILE;

        @Override
        public DocumentsContractAccess.DocumentType documentType(Uri documentUri) {
            return documentTypeResult;
        }

        @Override
        public Uri createDocument(Uri parentUri, String mimeType, String displayName)
                throws FileNotFoundException {
            calls.add("create");
            lastCreateParent = parentUri;
            lastCreateMime = mimeType;
            lastCreateName = displayName;
            if (createException != null) {
                throw createException;
            }
            if (createResult != null) {
                displayNames.put(createResult,
                        createDisplayNameOverride != null ? createDisplayNameOverride : displayName);
            }
            return createResult;
        }

        @Override
        public boolean deleteDocument(Uri documentUri) throws FileNotFoundException {
            calls.add("delete");
            deleted.add(documentUri);
            if (deleteException != null) {
                throw deleteException;
            }
            if (deleteResult && !deleteSucceedsWithoutRemoving) {
                displayNames.remove(documentUri);
            }
            return deleteResult;
        }

        @Override
        public Uri moveDocument(Uri sourceDocumentUri, Uri sourceParentDocumentUri,
                                Uri targetParentDocumentUri) throws FileNotFoundException {
            calls.add("move");
            moveCalls++;
            moves.add(new Uri[]{sourceDocumentUri, sourceParentDocumentUri, targetParentDocumentUri});
            lastMoveSource = sourceDocumentUri;
            lastMoveSourceParent = sourceParentDocumentUri;
            lastMoveTargetParent = targetParentDocumentUri;
            if (moveCalls == failMoveOnCall) {
                throw moveException != null ? moveException
                        : new FileNotFoundException("rollback move failed");
            }
            if (moveException != null) {
                throw moveException;
            }
            if (moveResult != null && moveDisplayNameOverride != null) {
                displayNames.put(moveResult, moveDisplayNameOverride);
            }
            return moveResult;
        }

        @Override
        public Uri renameDocument(Uri documentUri, String displayName) throws FileNotFoundException {
            calls.add("rename:" + displayName);
            renamedTargets.add(documentUri);
            lastRenameName = displayName;
            if (renameException != null) {
                throw renameException;
            }
            if (renameResult != null) {
                displayNames.put(renameResult,
                        renameDisplayNameOverride != null ? renameDisplayNameOverride : displayName);
            }
            return renameResult;
        }

        @Override
        public String queryDisplayName(Uri documentUri) {
            return displayNames.get(documentUri);
        }

        @Override
        public DocumentsContractAccess.DocumentLookup lookupDocument(Uri documentUri) {
            if (calls.contains("delete") && unknownLookupsAfterDelete.contains(documentUri)) {
                return DocumentsContractAccess.DocumentLookup.UNKNOWN;
            }
            String name = queryDisplayName(documentUri);
            return name == null ? DocumentsContractAccess.DocumentLookup.ABSENT
                    : DocumentsContractAccess.DocumentLookup.present(name);
        }
    }

    private static final class RecordingSafFileAccess extends SafFileAccess {
        boolean failWrite;
        boolean moveCalled;
        Uri movedFrom;
        Uri movedTo;
        Uri lastWrittenUri;
        byte[] lastWrittenContent;

        RecordingSafFileAccess(Context context) {
            super(context);
        }

        @Override
        public void writeFile(Uri documentUri, InputStream stream, long len) {
            lastWrittenUri = documentUri;
            if (failWrite) {
                throw new FileAccessError();
            }
            lastWrittenContent = readStreamBytes(stream);
        }

        @Override
        ContentVerification.Fingerprint writeDocumentContent(Uri documentUri, InputStream stream,
                                                             long len) {
            lastWrittenUri = documentUri;
            if (failWrite) {
                throw new FileAccessError();
            }
            lastWrittenContent = readStreamBytes(stream);
            return null;
        }

        private static byte[] readStreamBytes(InputStream stream) {
            if (stream == null) {
                return new byte[0];
            }
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[256];
                int read;
                while ((read = stream.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            } catch (IOException e) {
                throw new FileAccessError(e);
            }
        }

        @Override
        public void moveItem(Uri srcUri, Uri dstUri) {
            moveCalled = true;
            movedFrom = srcUri;
            movedTo = dstUri;
        }
    }

    private static final class TestAccess extends DocumentsContractAccess {
        final Set<String> existingPaths = new HashSet<>();
        boolean metaExistsIgnoresPath;

        TestAccess(Context context, SafFileAccess sfa,
                   DocumentsContractAccess.DocumentsContractOperations operations) {
            super(context, sfa, operations);
        }

        @Override
        public SafFastItem readMeta(Uri uri) {
            if (metaExistsIgnoresPath || existingPaths.contains(uri.getPath())) {
                return new SafFastItem(uri, "meta", "text/plain", 0L, 0L, false);
            }
            throw new ItemNotFoundException();
        }
    }

    @Test
    public void deleteItemPropagatesFalseReturn() {
        FakeOperations ops = new FakeOperations();
        ops.deleteResult = false;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class, () -> access.deleteItem(permissionUri("dir/file.txt")));
        assertEquals(1, ops.deleted.size());
    }

    @Test
    public void deleteItemPropagatesFileNotFound() {
        FakeOperations ops = new FakeOperations();
        ops.deleteException = new FileNotFoundException("gone");
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(ItemNotFoundException.class, () -> access.deleteItem(permissionUri("dir/file.txt")));
    }

    @Test
    public void renameItemPropagatesNullResult() {
        FakeOperations ops = new FakeOperations();
        ops.renameResult = null;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt")));
        assertEquals("new.txt", ops.lastRenameName);
    }

    @Test
    public void renameItemRejectsAutoRenamedDestination() {
        FakeOperations ops = new FakeOperations();
        ops.renameResult = Uri.parse("content://com.android.externalstorage.documents/document/renamed");
        ops.renameDisplayNameOverride = "new (1).txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dir/new.txt").getPath());

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt")));
    }

    @Test
    public void renameItemRequiresTargetPathToResolve() {
        FakeOperations ops = new FakeOperations();
        Uri renamed = Uri.parse("content://com.android.externalstorage.documents/document/renamed");
        ops.renameResult = renamed;
        ops.renameDisplayNameOverride = "new.txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt")));
    }

    @Test
    public void renameItemSuccessVerifiesTargetNameAndExistence() {
        FakeOperations ops = new FakeOperations();
        Uri renamed = Uri.parse("content://com.android.externalstorage.documents/document/renamed");
        ops.renameResult = renamed;
        ops.renameDisplayNameOverride = "new.txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dir/new.txt").getPath());

        access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt"));

        assertEquals("new.txt", ops.lastRenameName);
        assertEquals(1, ops.renamedTargets.size());
    }

    @Test
    public void moveSameDirectoryUsesRename() {
        FakeOperations ops = new FakeOperations();
        Uri renamed = Uri.parse("content://com.android.externalstorage.documents/document/renamed");
        ops.renameResult = renamed;
        ops.renameDisplayNameOverride = "new.txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dir/new.txt").getPath());

        access.moveItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt"));

        assertTrue(ops.calls.contains("rename:new.txt"));
        assertFalse(ops.calls.contains("move"));
        assertEquals("new.txt", ops.lastRenameName);
    }

    @Test
    public void moveCrossDirectorySameNameUsesMoveDocumentOnly() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "file.txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dst/file.txt").getPath());

        access.moveItem(permissionUri("src/file.txt"), permissionUri("dst/file.txt"));

        assertTrue(ops.calls.contains("move"));
        assertFalse(ops.calls.stream().anyMatch(call -> call.startsWith("rename")));
        assertEquals("file.txt", ops.displayNames.get(moved));
        assertFalse(ops.lastMoveSourceParent.equals(ops.lastMoveTargetParent));
    }

    @Test
    public void moveCrossDirectoryDifferentNameRenamesAfterMove() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        Uri renamed = Uri.parse("content://com.android.externalstorage.documents/document/renamed");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "old.txt";
        ops.renameResult = renamed;
        ops.renameDisplayNameOverride = "new.txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dst/new.txt").getPath());

        access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt"));

        assertEquals(2, ops.calls.size());
        assertEquals("move", ops.calls.get(0));
        assertEquals("rename:new.txt", ops.calls.get(1));
        assertEquals(moved, ops.renamedTargets.get(0));
    }

    @Test
    public void moveCrossDirectoryRenameFailurePropagates() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "old.txt";
        ops.renameResult = null;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dst/new.txt").getPath());

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt")));
        assertTrue(ops.calls.contains("move"));
        assertTrue(ops.calls.contains("rename:new.txt"));
    }

    @Test
    public void moveCrossDirectoryMoveFailurePropagates() {
        FakeOperations ops = new FakeOperations();
        ops.moveResult = null;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/file.txt"), permissionUri("dst/file.txt")));
        assertTrue(ops.calls.contains("move"));
    }

    @Test
    public void moveCrossDirectoryFileNotFoundPropagates() throws Exception {
        FakeOperations ops = new FakeOperations();
        ops.moveException = new FileNotFoundException("missing");
        ops.displayNames.put(hierarchicalDocumentStyleUri("src/file.txt"), "file.txt");
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(ItemNotFoundException.class,
                () -> access.moveItem(permissionUri("src/file.txt"), permissionUri("dst/file.txt")));
    }

    @Test
    public void moveCrossDirectoryVerifiesDestinationName() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "file (1).txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dst/file.txt").getPath());

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/file.txt"), permissionUri("dst/file.txt")));
    }

    @Test
    public void moveCrossDirectoryRequiresTargetPathToResolve() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "file.txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/file.txt"), permissionUri("dst/file.txt")));
    }

    @Test
    @Config(sdk = 23)
    public void moveApi23FallsBackToSafFileAccess() {
        FakeOperations ops = new FakeOperations();
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, ops);

        access.moveItem(permissionUri("src/file.txt"), permissionUri("dst/file.txt"));

        assertTrue(sfa.moveCalled);
        assertEquals(permissionUri("src/file.txt"), sfa.movedFrom);
        assertEquals(permissionUri("dst/file.txt"), sfa.movedTo);
        assertFalse(ops.calls.contains("move"));
    }

    @Test
    public void createFilePropagatesNullDocument() {
        FakeOperations ops = new FakeOperations();
        ops.createResult = null;
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, ops);

        assertThrows(FileAccessError.class, () -> access.createFile(
                permissionUri("dir/file.txt"), "file.txt", "text/plain",
                new ByteArrayInputStream(new byte[0]), 0L));
    }

    @Test
    public void createFileCleansUpOnWriteFailure() {
        FakeOperations ops = new FakeOperations();
        Uri created = Uri.parse("content://com.android.externalstorage.documents/document/created");
        ops.createResult = created;
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        sfa.failWrite = true;
        TestAccess access = new TestAccess(context, sfa, ops);

        assertThrows(FileAccessError.class, () -> access.createFile(
                permissionUri("dir/file.txt"), "file.txt", "text/plain",
                new ByteArrayInputStream(new byte[0]), 0L));
        assertTrue(ops.deleted.contains(created));
    }

    @Test
    public void createFileCleanupReportsRetainedDestinationWhenDeleteLies() {
        FakeOperations ops = new FakeOperations();
        Uri created = Uri.parse("content://com.android.externalstorage.documents/document/created");
        ops.createResult = created;
        ops.deleteSucceedsWithoutRemoving = true;
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        sfa.failWrite = true;
        TestAccess access = new TestAccess(context, sfa, ops);

        FileAccessError error = assertThrows(FileAccessError.class, () -> access.createFile(
                permissionUri("dir/file.txt"), "file.txt", "text/plain",
                new ByteArrayInputStream(new byte[0]), 0L));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Incomplete destination remains at " + created));
        assertTrue(ops.displayNames.containsKey(created));
        assertEquals(1, ops.deleted.size());
    }

    @Test
    public void createFileCleanupReportsUnknownDestinationWhenPostProbeUnknown() {
        FakeOperations ops = new FakeOperations();
        Uri created = Uri.parse("content://com.android.externalstorage.documents/document/created");
        ops.createResult = created;
        ops.unknownLookupsAfterDelete.add(created);
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        sfa.failWrite = true;
        TestAccess access = new TestAccess(context, sfa, ops);

        FileAccessError error = assertThrows(FileAccessError.class, () -> access.createFile(
                permissionUri("dir/file.txt"), "file.txt", "text/plain",
                new ByteArrayInputStream(new byte[0]), 0L));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Could not confirm cleanup of incomplete destination at " + created));
        assertEquals(1, ops.deleted.size());
    }

    @Test
    public void createDirectoryCleanupReportsRetainedDestinationWhenDeleteLies() {
        FakeOperations ops = new FakeOperations();
        Uri created = Uri.parse("content://com.android.externalstorage.documents/document/created");
        ops.createResult = created;
        ops.createDisplayNameOverride = "newdir (1)";
        ops.deleteSucceedsWithoutRemoving = true;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.createDirectory(permissionUri("dir/newdir")));

        assertTrue(error.getMessage(), error.getMessage().contains(
                "Incomplete destination remains at " + created));
        assertTrue(ops.displayNames.containsKey(created));
    }

    @Test
    public void createFileRejectsAutoRenamedDestination() {
        FakeOperations ops = new FakeOperations();
        Uri created = Uri.parse("content://com.android.externalstorage.documents/document/created");
        ops.createResult = created;
        ops.createDisplayNameOverride = "file (1).txt";
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, ops);

        assertThrows(ItemExistsException.class, () -> access.createFile(
                permissionUri("dir/file.txt"), "file.txt", "text/plain",
                new ByteArrayInputStream(new byte[0]), 0L));
        assertTrue(ops.deleted.contains(created));
    }

    @Test
    public void createFileSuccessReturnsResolvedMeta() {
        FakeOperations ops = new FakeOperations();
        Uri created = Uri.parse("content://com.android.externalstorage.documents/document/created");
        ops.createResult = created;
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, ops);
        access.existingPaths.add(permissionUri("dir/file.txt").getPath());

        SafItem item = access.createFile(
                permissionUri("dir/file.txt"), "file.txt", "text/plain",
                new ByteArrayInputStream(new byte[0]), 0L);

        assertEquals("meta", item.getName());
        assertEquals("file.txt", ops.lastCreateName);
        assertFalse(ops.calls.contains("delete"));
    }

    @Test
    public void createDirectoryPropagatesNullDocument() {
        FakeOperations ops = new FakeOperations();
        ops.createResult = null;
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, ops);

        assertThrows(FileAccessError.class,
                () -> access.createDirectory(permissionUri("dir/newdir")));
    }

    @Test
    public void createDirectoryRejectsAutoRenamedDestination() {
        FakeOperations ops = new FakeOperations();
        Uri created = Uri.parse("content://com.android.externalstorage.documents/document/created");
        ops.createResult = created;
        ops.createDisplayNameOverride = "newdir (1)";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(ItemExistsException.class,
                () -> access.createDirectory(permissionUri("dir/newdir")));
        assertTrue(ops.deleted.contains(created));
    }

    @Test
    public void createDirectoryExistingThrowsItemExists() {
        FakeOperations ops = new FakeOperations();
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);
        access.existingPaths.add(permissionUri("dir/existing").getPath());

        assertThrows(ItemExistsException.class,
                () -> access.createDirectory(permissionUri("dir/existing")));
        assertFalse(ops.calls.contains("create"));
    }

    @Test
    public void writeFileTranslatesNestedPermissionPathToProviderDocumentUri() {
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, new FakeOperations());
        Uri nestedPermission = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary:/dir/sub/file.txt");

        access.writeFile(nestedPermission, new ByteArrayInputStream(new byte[0]), 0L);

        Uri expected = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary%3A/document/primary%3A%2Fdir%2Fsub%2Ffile.txt");
        assertEquals(expected, sfa.lastWrittenUri);
    }

    @Test
    public void writeFileKeepsDocumentUriUnchanged() {
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, new FakeOperations());
        Uri documentUri = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary%3A/document/primary%3A%2Fdir%2Ffile.txt");

        access.writeFile(documentUri, new ByteArrayInputStream(new byte[0]), 0L);

        assertEquals(documentUri, sfa.lastWrittenUri);
    }

    @Test
    public void moveCrossDirectoryRenameFailureRollsBackToSourceParent() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "old.txt";
        ops.renameResult = null;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt")));

        assertEquals(2, ops.moves.size());
        Uri[] forward = ops.moves.get(0);
        Uri[] rollback = ops.moves.get(1);
        assertEquals(moved, rollback[0]);
        assertEquals(forward[2], rollback[1]);
        assertEquals(forward[1], rollback[2]);
        assertTrue(ops.deleted.isEmpty());
    }

    @Test
    public void moveCrossDirectoryRenameFailureRetainsMovedCopyWhenRollbackFails() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "old.txt";
        ops.renameResult = null;
        ops.failMoveOnCall = 2;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt")));

        assertEquals(2, ops.moves.size());
        assertTrue(ops.deleted.isEmpty());
    }

    @Test
    public void moveCrossDirectoryVerificationFailureRenamesBackThenRollsBack() {
        FakeOperations ops = new FakeOperations();
        Uri moved = Uri.parse("content://com.android.externalstorage.documents/document/moved");
        Uri renamed = Uri.parse("content://com.android.externalstorage.documents/document/renamed");
        ops.moveResult = moved;
        ops.moveDisplayNameOverride = "old.txt";
        ops.renameResult = renamed;
        ops.renameDisplayNameOverride = "wrong.txt";
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt")));

        assertEquals(2, ops.moves.size());
        assertTrue(ops.calls.contains("rename:old.txt"));
        Uri[] rollback = ops.moves.get(1);
        assertEquals(ops.moves.get(0)[2], rollback[1]);
        assertEquals(ops.moves.get(0)[1], rollback[2]);
        assertTrue(ops.deleted.isEmpty());
    }

    private static final class TreeOperations
            implements DocumentsContractAccess.DocumentsContractOperations {
        static final class Entry {
            final String parentId;
            final String name;
            String content;

            Entry(String parentId, String name, String content) {
                this.parentId = parentId;
                this.name = name;
                this.content = content;
            }
        }

        final Map<String, Entry> entries = new HashMap<>();
        boolean autoRenameOnce;
        int autoRenameOnCall = -1;
        boolean failDelete;
        int failDeleteOnCall = -1;
        int failRenameOnCall = -1;
        int failMoveOnCall = -1;
        int renameNullAfterSideEffectOnCall = -1;
        int renameThrowAfterSideEffectOnCall = -1;
        int moveNullAfterSideEffectOnCall = -1;
        int moveThrowAfterSideEffectOnCall = -1;
        int corruptOnRenameCall = -1;
        String corruptOnRenameContent;
        int corruptOnMoveCall = -1;
        String corruptOnMoveContent;
        String unknownLookupSubstring;
        int unknownLookupSkipMatches;
        int unknownLookupMatches;
        String unknownTypeSubstring;
        String unknownMetaTypeSubstring;
        String failMetaSubstring;
        String readFailureSubstring;
        String failOutputSubstring;
        int renameCopyOnCall = -1;
        int moveCalls;
        int renameCalls;
        int deleteCalls;

        TreeOperations() {
            addDirectory("primary:");
        }

        void addDirectory(String id) {
            entries.put(id, new Entry(parentIdOf(id), nameOf(id), null));
        }

        void addFile(String id, String content) {
            entries.put(id, new Entry(parentIdOf(id), nameOf(id), content));
        }

        boolean has(String id) {
            return entries.containsKey(id);
        }

        boolean hasFile(String id, String content) {
            Entry entry = entries.get(id);
            return entry != null && content.equals(entry.content);
        }

        boolean hasPermission(Uri uri) {
            return entryForPermission(uri) != null;
        }

        Entry entryForPermission(Uri uri) {
            String path = uri.getPath();
            String prefix = "/tree/";
            if (path == null || !path.startsWith(prefix)) {
                return null;
            }
            return entries.get(path.substring(prefix.length()));
        }

        boolean hasTemporaryEntries() {
            for (String id : entries.keySet()) {
                if (id.contains(".safdav-")) {
                    return true;
                }
            }
            return false;
        }

        Entry findEntryByNamePrefix(String prefix) {
            for (Entry entry : entries.values()) {
                if (entry.name.startsWith(prefix)) {
                    return entry;
                }
            }
            return null;
        }

        Set<String> idsWithNamePrefix(String prefix) {
            Set<String> matches = new HashSet<>();
            for (Map.Entry<String, Entry> item : entries.entrySet()) {
                if (item.getValue().name.startsWith(prefix)) {
                    matches.add(item.getKey());
                }
            }
            return matches;
        }

        Uri documentUriFor(String id) {
            return documentUri(id);
        }

        private void replaceSubtree(String oldId, String newParentId, String newName,
                                    String contentOverride) {
            List<String> movingIds = new ArrayList<>();
            for (String id : entries.keySet()) {
                if (id.equals(oldId) || id.startsWith(oldId + "/")) {
                    movingIds.add(id);
                }
            }
            Map<String, Entry> moved = new HashMap<>();
            for (String id : movingIds) {
                Entry entry = entries.remove(id);
                String suffix = id.substring(oldId.length());
                String newId = joinId(newParentId, newName) + suffix;
                String content = suffix.isEmpty() && contentOverride != null
                        ? contentOverride : entry.content;
                String newEntryName = suffix.isEmpty() ? newName : nameOf(newId);
                String newParent = suffix.isEmpty() ? newParentId : parentIdOf(newId);
                moved.put(newId, new Entry(newParent, newEntryName, content));
            }
            entries.putAll(moved);
        }

        private static String maybeCorrupt(String content, int call, int targetCall,
                                           String overrideContent) {
            return targetCall == call && overrideContent != null ? overrideContent : content;
        }

        private static String parentIdOf(String id) {
            int slash = id.lastIndexOf('/');
            if (slash >= 0) {
                return id.substring(0, slash);
            }
            return "primary:";
        }

        private static String nameOf(String id) {
            int slash = id.lastIndexOf('/');
            if (slash >= 0) {
                return id.substring(slash + 1);
            }
            int colon = id.indexOf(':');
            return colon >= 0 ? id.substring(colon + 1) : id;
        }

        private static String joinId(String parentId, String name) {
            return parentId.endsWith(":") ? parentId + name : parentId + "/" + name;
        }

        private static Uri documentUri(String id) {
            return Uri.parse("content://com.android.externalstorage.documents/tree/primary%3A/document/"
                    + Uri.encode(id));
        }

        private static String idOf(Uri uri) {
            String encoded = uri.getEncodedPath();
            String marker = "/document/";
            int index = encoded.indexOf(marker);
            if (index < 0) {
                throw new IllegalArgumentException("Not a document uri: " + uri);
            }
            return Uri.decode(encoded.substring(index + marker.length()));
        }

        @Override
        public Uri createDocument(Uri parentUri, String mimeType, String displayName) {
            String parentId = idOf(parentUri);
            String id = joinId(parentId, displayName);
            entries.put(id, new Entry(parentId, displayName, ""));
            return documentUri(id);
        }

        @Override
        public boolean deleteDocument(Uri documentUri) {
            deleteCalls++;
            if (failDelete || deleteCalls == failDeleteOnCall) {
                return false;
            }
            return entries.remove(idOf(documentUri)) != null;
        }

        @Override
        public Uri moveDocument(Uri sourceDocumentUri, Uri sourceParentDocumentUri,
                                Uri targetParentDocumentUri) {
            moveCalls++;
            if (moveCalls == failMoveOnCall) {
                return null;
            }
            String sourceId = idOf(sourceDocumentUri);
            Entry source = entries.get(sourceId);
            if (source == null) {
                return null;
            }
            String targetParentId = idOf(targetParentDocumentUri);
            String targetId = joinId(targetParentId, source.name);
            String content = maybeCorrupt(source.content, moveCalls, corruptOnMoveCall,
                    corruptOnMoveContent);
            if (source.content == null) {
                replaceSubtree(sourceId, targetParentId, source.name, null);
            } else {
                entries.remove(sourceId);
                entries.put(targetId, new Entry(targetParentId, source.name, content));
            }
            Uri result = documentUri(targetId);
            if (moveNullAfterSideEffectOnCall == moveCalls) {
                return null;
            }
            if (moveThrowAfterSideEffectOnCall == moveCalls) {
                throw new IllegalStateException("move failed after side effect");
            }
            return result;
        }

        @Override
        public Uri renameDocument(Uri documentUri, String displayName) {
            renameCalls++;
            if (renameCalls == failRenameOnCall) {
                return null;
            }
            String id = idOf(documentUri);
            Entry entry = entries.get(id);
            if (entry == null) {
                return null;
            }
            String actualName = displayName;
            boolean autoRename = false;
            if (autoRenameOnce) {
                autoRenameOnce = false;
                autoRename = true;
            }
            if (renameCalls == autoRenameOnCall) {
                autoRename = true;
            }
            if (autoRename) {
                actualName = displayName + " (1)";
            }
            String content = maybeCorrupt(entry.content, renameCalls, corruptOnRenameCall,
                    corruptOnRenameContent);
            String targetId = joinId(entry.parentId, actualName);
            if (renameCalls == renameCopyOnCall) {
                entries.put(targetId, new Entry(entry.parentId, actualName, content));
            } else if (entry.content == null) {
                replaceSubtree(id, entry.parentId, actualName, null);
            } else {
                entries.remove(id);
                entries.put(targetId, new Entry(entry.parentId, actualName, content));
            }
            Uri result = documentUri(targetId);
            if (renameNullAfterSideEffectOnCall == renameCalls) {
                return null;
            }
            if (renameThrowAfterSideEffectOnCall == renameCalls) {
                throw new IllegalStateException("rename failed after side effect");
            }
            return result;
        }

        @Override
        public String queryDisplayName(Uri documentUri) {
            Entry entry = entries.get(idOf(documentUri));
            return entry != null ? entry.name : null;
        }

        @Override
        public DocumentsContractAccess.DocumentLookup lookupDocument(Uri documentUri) {
            String id = idOf(documentUri);
            if (unknownLookupSubstring != null && id.contains(unknownLookupSubstring)) {
                unknownLookupMatches++;
                if (unknownLookupMatches > unknownLookupSkipMatches) {
                    return DocumentsContractAccess.DocumentLookup.UNKNOWN;
                }
            }
            Entry entry = entries.get(id);
            return entry == null ? DocumentsContractAccess.DocumentLookup.ABSENT
                    : DocumentsContractAccess.DocumentLookup.present(entry.name);
        }

        @Override
        public InputStream openDocument(Uri documentUri) throws FileNotFoundException {
            String id = idOf(documentUri);
            if (readFailureSubstring != null && id.contains(readFailureSubstring)) {
                return new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("document read failed");
                    }
                };
            }
            Entry entry = entries.get(id);
            if (entry == null || entry.content == null) {
                throw new FileNotFoundException("No document content for " + documentUri);
            }
            return new ByteArrayInputStream(entry.content.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public OutputStream openDocumentOutputStream(Uri documentUri)
                throws FileNotFoundException {
            final String id = idOf(documentUri);
            if (failOutputSubstring != null && id.contains(failOutputSubstring)) {
                throw new FileNotFoundException("Output unavailable for " + documentUri);
            }
            final Entry entry = entries.get(id);
            if (entry == null || entry.content == null) {
                throw new FileNotFoundException("No document content for " + documentUri);
            }
            return new ByteArrayOutputStream() {
                @Override
                public void close() throws IOException {
                    super.close();
                    entry.content = new String(toByteArray(), StandardCharsets.UTF_8);
                }
            };
        }

        @Override
        public DocumentsContractAccess.DocumentType documentType(Uri documentUri) {
            String id = idOf(documentUri);
            if (unknownTypeSubstring != null && id.contains(unknownTypeSubstring)) {
                return DocumentsContractAccess.DocumentType.UNKNOWN;
            }
            Entry entry = entries.get(id);
            if (entry == null) {
                return DocumentsContractAccess.DocumentType.UNKNOWN;
            }
            return entry.content == null ? DocumentsContractAccess.DocumentType.DIRECTORY
                    : DocumentsContractAccess.DocumentType.FILE;
        }
    }

    @Test
    public void moveCrossDirectoryRenameFailureRestoresSourceInTree() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "payload");
        ops.failRenameOnCall = 1;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "payload"));
        assertFalse(ops.has("primary:dst/new.txt"));
        assertFalse(ops.has("primary:dst/old.txt"));
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void moveCrossDirectoryAutoRenameRollsBackToSourceInTree() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "payload");
        ops.autoRenameOnce = true;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "payload"));
        assertFalse(ops.has("primary:dst/new.txt"));
        assertFalse(ops.has("primary:dst/new.txt (1)"));
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void moveCrossDirectoryRollbackFailureRetainsMovedCopyInTree() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "payload");
        ops.failRenameOnCall = 1;
        ops.failMoveOnCall = 2;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt")));

        assertFalse(ops.has("primary:src/old.txt"));
        assertTrue(ops.hasFile("primary:dst/old.txt", "payload"));
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void renameItemAutoRenameRollsBackToOriginalNameInTree() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "data");
        ops.autoRenameOnce = true;
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context), ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "data"));
        assertFalse(ops.has("primary:dir/new.txt"));
        assertFalse(ops.has("primary:dir/new.txt (1)"));
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void writeFileTranslatesFolderNamedDocumentInPermissionPath() {
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, new FakeOperations());

        Uri permission = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary:/document/file.txt");
        access.writeFile(permission, new ByteArrayInputStream(new byte[0]), 0L);

        Uri expected = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary%3A/document/primary%3A%2Fdocument%2Ffile.txt");
        assertEquals(expected, sfa.lastWrittenUri);
    }

    @Test
    public void writeFileTranslatesNestedFolderNamedDocumentInPermissionPath() {
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, new FakeOperations());

        Uri permission = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary:/dir/document/file.txt");
        access.writeFile(permission, new ByteArrayInputStream(new byte[0]), 0L);

        Uri expected = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary%3A/document/primary%3A%2Fdir%2Fdocument%2Ffile.txt");
        assertEquals(expected, sfa.lastWrittenUri);
    }

    @Test
    public void writeFileKeepsDocumentUriNamingDocumentFolderUnchanged() {
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, new FakeOperations());
        Uri documentUri = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary%3A/document/primary%3A%2Fdocument%2Ffile.txt");

        access.writeFile(documentUri, new ByteArrayInputStream(new byte[0]), 0L);

        assertEquals(documentUri, sfa.lastWrittenUri);
    }

    private abstract static class QueryOnlyProvider extends ContentProvider {
        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection,
                          String[] selectionArgs) {
            return 0;
        }

        @Override
        public int delete(Uri uri, String selection, String[] selectionArgs) {
            return 0;
        }

        @Override
        public String getType(Uri uri) {
            return null;
        }
    }

    private static ContentProvider queryProvider(final Cursor cursor) {
        return new QueryOnlyProvider() {
            @Override
            public Cursor query(Uri uri, String[] projection, String selection,
                                String[] selectionArgs, String sortOrder) {
                return cursor;
            }
        };
    }

    private static ContentProvider failingQueryProvider() {
        return new QueryOnlyProvider() {
            @Override
            public Cursor query(Uri uri, String[] projection, String selection,
                                String[] selectionArgs, String sortOrder) {
                throw new IllegalStateException("provider query failed");
            }
        };
    }

    private static Uri treeDocumentUri(String authority) {
        return Uri.parse("content://" + authority + "/tree/root/document/root");
    }

    private static ContentProvider mimeQueryProvider(final String mimeType) {
        return new QueryOnlyProvider() {
            @Override
            public Cursor query(Uri uri, String[] projection, String selection,
                                String[] selectionArgs, String sortOrder) {
                MatrixCursor cursor = new MatrixCursor(new String[]{
                        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                });
                cursor.addRow(new Object[]{mimeType});
                return cursor;
            }
        };
    }

    private static MatrixCursor childrenCursor() {
        MatrixCursor cursor = new MatrixCursor(new String[]{
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                android.provider.DocumentsContract.Document.COLUMN_SIZE
        });
        cursor.addRow(new Object[]{"root/child.txt", "child.txt", "text/plain", 0L, 4L});
        return cursor;
    }

    @Test
    public void listReturnsItemsFromProviderQuery() {
        String authority = "io.github.x0b.test.list";
        ShadowContentResolver.registerProviderInternal(authority,
                queryProvider(childrenCursor()));
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context),
                new FakeOperations());

        List<SafFastItem> items = access.list(treeDocumentUri(authority));

        assertEquals(1, items.size());
        assertEquals("child.txt", items.get(0).getName());
        assertEquals("text/plain", items.get(0).getContentType());
        assertEquals(4L, items.get(0).getLength());
    }

    @Test
    public void listPropagatesProviderQueryFailure() {
        String authority = "io.github.x0b.test.list.failure";
        ShadowContentResolver.registerProviderInternal(authority, failingQueryProvider());
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context),
                new FakeOperations());

        assertThrows(FileAccessError.class, () -> access.list(treeDocumentUri(authority)));
    }

    @Test
    public void listPropagatesCursorFailureAndClosesCursor() {
        String authority = "io.github.x0b.test.list.cursor";
        final MatrixCursor delegate = childrenCursor();
        Cursor failingCursor = new CursorWrapper(delegate) {
            @Override
            public boolean moveToNext() {
                throw new IllegalStateException("cursor failure");
            }
        };
        ShadowContentResolver.registerProviderInternal(authority,
                queryProvider(failingCursor));
        TestAccess access = new TestAccess(context, new RecordingSafFileAccess(context),
                new FakeOperations());

        assertThrows(FileAccessError.class, () -> access.list(treeDocumentUri(authority)));
        assertTrue(delegate.isClosed());
    }

    private static final class TreeBackedAccess extends DocumentsContractAccess {
        private final TreeOperations ops;

        TreeBackedAccess(Context context, TreeOperations ops) {
            super(context, new RecordingSafFileAccess(context), ops);
            this.ops = ops;
        }

        @Override
        public SafFastItem readMeta(Uri uri) {
            if (ops.failMetaSubstring != null
                    && uri.toString().contains(ops.failMetaSubstring)) {
                throw new FileAccessError("transient metadata failure");
            }
            TreeOperations.Entry entry = ops.entryForPermission(uri);
            if (entry == null) {
                throw new ItemNotFoundException();
            }
            boolean directory = entry.content == null;
            if (!directory && ops.unknownMetaTypeSubstring != null
                    && uri.toString().contains(ops.unknownMetaTypeSubstring)) {
                return new SafFastItem(uri, entry.name, "application/octet-stream",
                        0L, entry.content.length(), false, null, false);
            }
            String type = directory ? "inode/directory" : "text/plain";
            long size = directory ? 0L : entry.content.length();
            return new SafFastItem(uri, entry.name, type, 0L, size, directory);
        }
    }

    private static void assertNoTemporaryEntries(TreeOperations ops) {
        assertFalse(ops.hasTemporaryEntries());
    }

    @Test
    public void renameItemReplacingExistingDestinationStagesBackupAndCleansUp() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt"));

        assertFalse(ops.has("primary:dir/old.txt"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "new-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(1, ops.deleteCalls);
    }

    @Test
    public void renameItemReplacingExistingDestinationDeleteFailureRestoresBoth() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.failDeleteOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(1, ops.deleteCalls);
    }

    @Test
    public void renameItemReplacingExistingDestinationVerificationFailureRestoresBoth() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.autoRenameOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void renameItemReplacingExistingDestinationStagingFailurePreservesBoth() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.failRenameOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void moveCrossDirectoryReplacingDestinationStagesBackupAndCleansUp() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        access.moveItem(permissionUri("src/old.txt"), permissionUri("dst/new.txt"));

        assertFalse(ops.has("primary:src/old.txt"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "new-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(1, ops.deleteCalls);
    }

    @Test
    public void moveCrossDirectoryReplacingDestinationDeleteFailureRestoresBoth() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.failDeleteOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(1, ops.deleteCalls);
    }

    @Test
    public void moveCrossDirectoryReplacingDestinationVerificationFailureRestoresBoth() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.autoRenameOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void moveCrossDirectoryReplacingDestinationMoveFailureRestoresDestination() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.failMoveOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void renameItemTreatsUnknownDestinationLookupAsInconclusive() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "data");
        ops.unknownLookupSubstring = "primary:dir/new.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains("Could not determine whether destination exists"));
        assertEquals(0, ops.renameCalls);
        assertTrue(ops.hasFile("primary:dir/old.txt", "data"));
        assertFalse(ops.has("primary:dir/new.txt"));
    }

    @Test
    public void defaultQueryDisplayNameNullIsTreatedAsUnknown() {
        final boolean[] renamed = {false};
        DocumentsContractAccess.DocumentsContractOperations operations =
                new DocumentsContractAccess.DocumentsContractOperations() {
                    @Override
                    public Uri createDocument(Uri parentUri, String mimeType,
                                              String displayName) {
                        return null;
                    }

                    @Override
                    public boolean deleteDocument(Uri documentUri) {
                        return false;
                    }

                    @Override
                    public Uri moveDocument(Uri sourceDocumentUri, Uri sourceParentDocumentUri,
                                            Uri targetParentDocumentUri) {
                        return null;
                    }

                    @Override
                    public Uri renameDocument(Uri documentUri, String displayName) {
                        renamed[0] = true;
                        return null;
                    }

                    @Override
                    public String queryDisplayName(Uri documentUri) {
                        return null;
                    }
                };
        TestAccess access = new TestAccess(context,
                new RecordingSafFileAccess(context), operations);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains("Could not determine whether destination exists"));
        assertFalse(renamed[0]);
    }

    @Test
    public void renameDirectorySameParentUpdatesSubtree() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/a.txt", "a");
        ops.addDirectory("primary:dir/sub");
        ops.addFile("primary:dir/sub/b.txt", "b");
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        access.renameItem(permissionUri("dir"), permissionUri("renamed"));

        assertFalse(ops.has("primary:dir"));
        assertFalse(ops.has("primary:dir/a.txt"));
        assertTrue(ops.hasFile("primary:renamed/a.txt", "a"));
        assertTrue(ops.hasFile("primary:renamed/sub/b.txt", "b"));
        assertEquals(DocumentsContractAccess.DocumentType.DIRECTORY,
                ops.documentType(ops.documentUriFor("primary:renamed")));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void moveCrossDirectoryMovesDirectorySubtree() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addDirectory("primary:src/dir");
        ops.addFile("primary:src/dir/a.txt", "a");
        ops.addDirectory("primary:src/dir/sub");
        ops.addFile("primary:src/dir/sub/b.txt", "b");
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        access.moveItem(permissionUri("src/dir"), permissionUri("dst/dir"));

        assertFalse(ops.has("primary:src/dir"));
        assertEquals(DocumentsContractAccess.DocumentType.DIRECTORY,
                ops.documentType(ops.documentUriFor("primary:dst/dir")));
        assertTrue(ops.hasFile("primary:dst/dir/a.txt", "a"));
        assertTrue(ops.hasFile("primary:dst/dir/sub/b.txt", "b"));
        assertNoTemporaryEntries(ops);
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    @Config(sdk = 23)
    public void moveCrossDirectoryDirectoryApi23FallsBackToSafFileAccess() throws Exception {
        TestSafTree tree = new TestSafTree(context);
        try {
            assertTrue(tree.file("src/dir").mkdirs());
            assertTrue(tree.file("dst").mkdirs());
            tree.writeFile("src/dir/a.txt", "a");
            tree.writeFile("src/dir/sub/b.txt", "b");
            DocumentsContractAccess access = new DocumentsContractAccess(context,
                    tree.newAccess(), new FakeOperations());

            access.moveItem(permissionUri("src/dir"), permissionUri("dst/dir"));

            assertFalse(tree.file("src/dir").exists());
            assertTrue(tree.file("dst/dir").isDirectory());
            assertEquals("a", tree.readFile("dst/dir/a.txt"));
            assertEquals("b", tree.readFile("dst/dir/sub/b.txt"));
        } finally {
            tree.cleanup();
        }
    }

    @Test
    @Config(sdk = 23)
    public void moveCrossDirectoryDirectoryApi23RejectsExistingDestination() throws Exception {
        TestSafTree tree = new TestSafTree(context);
        try {
            assertTrue(tree.file("src/dir").mkdirs());
            tree.writeFile("src/dir/a.txt", "a");
            assertTrue(tree.file("dst/dir").mkdirs());
            tree.writeFile("dst/dir/keep.txt", "keep");
            DocumentsContractAccess access = new DocumentsContractAccess(context,
                    tree.newAccess(), new FakeOperations());

            assertThrows(ItemExistsException.class,
                    () -> access.moveItem(permissionUri("src/dir"),
                            permissionUri("dst/dir")));

            assertEquals("a", tree.readFile("src/dir/a.txt"));
            assertEquals("keep", tree.readFile("dst/dir/keep.txt"));
        } finally {
            tree.cleanup();
        }
    }

    @Test
    public void moveCrossDirectoryCorruptedPersistedContentRestoresSourceAndDestination() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.corruptOnMoveCall = 1;
        ops.corruptOnMoveContent = "truncated";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(error.getMessage().contains("Moved destination content verification failed"));
        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
        assertEquals(0, ops.deleteCalls);
    }

    @Test
    public void moveCrossDirectorySilentDiscardRestoresSourceAndDestination() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.corruptOnMoveCall = 1;
        ops.corruptOnMoveContent = "";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void renameReplacingDestinationCorruptedContentRestoresBoth() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.corruptOnRenameCall = 2;
        ops.corruptOnRenameContent = "silently-discarded";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains("Renamed destination content verification failed"));
        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void renameNewDestinationSilentDiscardRestoresSourceFromBackup() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "payload");
        ops.corruptOnRenameCall = 1;
        ops.corruptOnRenameContent = "";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "payload"));
        assertFalse(ops.has("primary:dir/new.txt"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void moveNewDestinationTruncationRestoresSourceFromBackup() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/file.txt", "payload");
        ops.corruptOnMoveCall = 1;
        ops.corruptOnMoveContent = "pay";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/file.txt"),
                        permissionUri("dst/file.txt")));

        assertTrue(ops.hasFile("primary:src/file.txt", "payload"));
        assertFalse(ops.has("primary:dst/file.txt"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void renameForwardThrowAfterSideEffectRestoresSource() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "payload");
        ops.renameThrowAfterSideEffectOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "payload"));
        assertFalse(ops.has("primary:dir/new.txt"));
        assertNoTemporaryEntries(ops);
        assertTrue(error.getMessage().contains("Renamed destination")
                || error.getMessage().contains("Rename returned no document"));
    }

    @Test
    public void moveForwardThrowAfterSideEffectRestoresSourceAndDestination() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.moveThrowAfterSideEffectOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void moveForwardRenameThrowAfterSideEffectRestoresSourceAndDestination() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.renameThrowAfterSideEffectOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void renameVerificationFailureWhenRollbackRenameFailsReportsStrandedLocation() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "payload");
        ops.corruptOnRenameCall = 1;
        ops.corruptOnRenameContent = "";
        ops.failRenameOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertFalse(ops.has("primary:dir/old.txt"));
        assertTrue(ops.hasFile("primary:dir/new.txt", ""));
        assertEquals(0, ops.deleteCalls);
        assertTrue(error.getMessage().contains("Could not restore renamed source"));
        assertTrue(error.getMessage().contains("new.txt"));
        assertTrue(error.getMessage().contains("state unknown")
                || error.getMessage().contains("absent"));
    }

    @Test
    public void moveRollbackNullOperationStillReportsFailureAndRestoresContent() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/file.txt", "payload");
        ops.corruptOnMoveCall = 1;
        ops.corruptOnMoveContent = "broken";
        ops.moveNullAfterSideEffectOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/file.txt"),
                        permissionUri("dst/file.txt")));

        assertTrue(ops.hasFile("primary:src/file.txt", "payload"));
        assertFalse(ops.has("primary:dst/file.txt"));
        assertNoTemporaryEntries(ops);
        assertTrue(error.getMessage().contains("Rollback move returned no document"));
        assertTrue(error.getMessage().contains("content location is"));
    }

    @Test
    public void moveRollbackRenameFailureReportsStrandedContentLocation() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.corruptOnMoveCall = 1;
        ops.corruptOnMoveContent = "broken";
        ops.failRenameOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertFalse(ops.has("primary:src/old.txt"));
        assertTrue(ops.has("primary:src/new.txt"));
        assertFalse(ops.has("primary:dst/new.txt"));
        assertEquals(0, ops.deleteCalls);
        assertTrue(error.getMessage().contains("Rollback move did not restore")
                || error.getMessage().contains("Source was not restored"));
        assertTrue(error.getMessage().contains("new.txt"));
    }

    @Test
    public void moveReplacingDestinationDeleteFailureAndRestoreRenameFailureRetainsBackup() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.failDeleteOnCall = 1;
        ops.failRenameOnCall = 4;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertFalse(ops.has("primary:dst/new.txt"));
        TreeOperations.Entry backup = ops.findEntryByNamePrefix(".safdav-backup-");
        assertTrue(backup != null && "old-content".equals(backup.content));
        assertEquals(1, ops.deleteCalls);
        assertTrue(error.getMessage().contains(".safdav-backup-"));
        assertTrue(error.getMessage().contains("Could not restore previous destination"));
    }

    @Test
    public void backupPresenceUnknownDuringRollbackPreservesContentAndReportsBackup() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.corruptOnRenameCall = 2;
        ops.corruptOnRenameContent = "truncated";
        ops.unknownLookupSubstring = ".safdav-backup-";
        ops.unknownLookupSkipMatches = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        TreeOperations.Entry backup = ops.findEntryByNamePrefix(".safdav-backup-");
        assertTrue(backup != null && "old-content".equals(backup.content));
        assertEquals(0, ops.deleteCalls);
        assertTrue(error.getMessage().contains(
                "Could not determine whether previous destination backup exists"));
        assertTrue(error.getMessage().contains("current destination preserved"));
    }

    @Test
    public void stagingBackupRenameThrowAfterSideEffectRestoresDestination() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.renameThrowAfterSideEffectOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void stagingBackupRenameNullAfterSideEffectRestoresDestination() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.renameNullAfterSideEffectOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void renameRollbackFailureRetainsSourceContentBackup() throws Exception {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "source-data");
        ops.addFile("primary:dir/new.txt", "dest-data");
        ops.corruptOnRenameCall = 2;
        ops.corruptOnRenameContent = "broken";
        ops.failRenameOnCall = 3;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);
        java.util.List<java.io.File> before = sourceBackupFiles();

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        java.io.File backup = newSourceBackupFile(before);
        try {
            assertEquals("source-data", readUtf8(backup));
            assertTrue(error.getMessage().contains("Could not restore renamed source"));
            assertTrue(error.getMessage().contains(
                    "Source content backup retained at " + backup));
            assertFalse(ops.has("primary:dir/old.txt"));
            assertTrue(ops.hasFile("primary:dir/new.txt", "broken"));
            assertNotNull(ops.findEntryByNamePrefix(".safdav-backup-"));
        } finally {
            assertTrue(backup.delete() || !backup.exists());
        }
    }

    @Test
    public void renameContentRestoreFailureRetainsSourceContentBackup() throws Exception {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "source-data");
        ops.addFile("primary:dir/new.txt", "dest-data");
        ops.corruptOnRenameCall = 2;
        ops.corruptOnRenameContent = "broken";
        ops.failOutputSubstring = "primary:dir/old.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);
        java.util.List<java.io.File> before = sourceBackupFiles();

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        java.io.File backup = newSourceBackupFile(before);
        try {
            assertEquals("source-data", readUtf8(backup));
            assertTrue(error.getMessage().contains(
                    "Restored renamed source content verification failed"));
            assertTrue(error.getMessage().contains(
                    "Source content backup retained at " + backup));
            assertTrue(ops.hasFile("primary:dir/old.txt", "broken"));
            assertTrue(ops.hasFile("primary:dir/new.txt", "dest-data"));
            assertNoTemporaryEntries(ops);
        } finally {
            assertTrue(backup.delete() || !backup.exists());
        }
    }

    @Test
    public void moveContentRestoreFailureRetainsSourceContentBackup() throws Exception {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/a.txt", "source-data");
        ops.corruptOnMoveCall = 1;
        ops.corruptOnMoveContent = "broken";
        ops.failOutputSubstring = "primary:src/a.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);
        java.util.List<java.io.File> before = sourceBackupFiles();

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/a.txt"),
                        permissionUri("dst/a.txt")));

        java.io.File backup = newSourceBackupFile(before);
        try {
            assertEquals("source-data", readUtf8(backup));
            assertTrue(error.getMessage().contains(
                    "Restored source content verification failed"));
            assertTrue(error.getMessage().contains(
                    "Source content backup retained at " + backup));
            assertTrue(ops.hasFile("primary:src/a.txt", "broken"));
            assertFalse(ops.has("primary:dst/a.txt"));
        } finally {
            assertTrue(backup.delete() || !backup.exists());
        }
    }

    @Test
    public void successfulRenameCleansSourceContentBackup() throws Exception {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "data");
        TreeBackedAccess access = new TreeBackedAccess(context, ops);
        java.util.List<java.io.File> before = sourceBackupFiles();

        access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt"));

        assertTrue(ops.hasFile("primary:dir/new.txt", "data"));
        java.util.List<java.io.File> after = sourceBackupFiles();
        after.removeAll(before);
        assertTrue(after.isEmpty());
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void stagingBackupCopyOnFailedRenameReportsDestinationAndBackupLocations() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.renameCopyOnCall = 1;
        ops.renameThrowAfterSideEffectOnCall = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        String message = error.getMessage();
        assertTrue(message, message.contains("Could not stage existing destination for rename"));
        assertTrue(message, message.contains("destination is"));
        assertTrue(message, message.contains("backup candidate is"));
        assertTrue(message, message.contains("backup copy remains at"));
        TreeOperations.Entry backup = ops.findEntryByNamePrefix(".safdav-backup-");
        assertNotNull(backup);
        assertTrue(message, message.contains(backup.name));
        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertEquals(1, ops.idsWithNamePrefix(".safdav-backup-").size());
    }

    @Test
    public void stagingBackupRestorePartialCopyReportsAdditionalCopies() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.renameThrowAfterSideEffectOnCall = 1;
        ops.renameCopyOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        String message = error.getMessage();
        assertTrue(message, message.contains(
                "additional destination copies remain or could not be ruled out"));
        assertTrue(message, message.contains("destination is"));
        assertTrue(message, message.contains("previous destination candidate is"));
        TreeOperations.Entry backup = ops.findEntryByNamePrefix(".safdav-backup-");
        assertNotNull(backup);
        assertTrue(message, message.contains(backup.name));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertEquals(1, ops.idsWithNamePrefix(".safdav-backup-").size());
    }

    @Test
    public void stagingBackupRestoreProbeUnknownReportsAdditionalCopyUnknown() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.renameNullAfterSideEffectOnCall = 1;
        ops.unknownLookupSubstring = "primary:dir/.safdav-backup-";
        ops.unknownLookupSkipMatches = 1;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        String message = error.getMessage();
        assertTrue(message, message.contains(
                "additional destination copies remain or could not be ruled out"));
        assertTrue(message, message.contains("previous destination candidate is"));
        assertTrue(message, message.contains("state unknown"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void sourceTypeUnknownFailsRenameWithoutMutation() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "data");
        ops.unknownTypeSubstring = "old.txt";
        ops.failMetaSubstring = "old.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains("Could not determine source type for rename"));
        assertEquals(0, ops.renameCalls);
        assertTrue(ops.hasFile("primary:dir/old.txt", "data"));
        assertFalse(ops.has("primary:dir/new.txt"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void sourceDirectoryTypeUnknownFailsRenameWithoutTreatingAsFile() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addDirectory("primary:dir/sub");
        ops.addFile("primary:dir/sub/a.txt", "a");
        ops.unknownTypeSubstring = "primary:dir/sub";
        ops.failMetaSubstring = "sub";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/sub"),
                        permissionUri("dir/renamed")));

        assertTrue(error.getMessage().contains("Could not determine source type for rename"));
        assertEquals(0, ops.renameCalls);
        assertTrue(ops.has("primary:dir/sub"));
        assertTrue(ops.hasFile("primary:dir/sub/a.txt", "a"));
        assertFalse(ops.has("primary:dir/renamed"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void destinationTypeUnknownFailsRenameWithoutMutation() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "new-content");
        ops.addFile("primary:dir/new.txt", "old-content");
        ops.unknownTypeSubstring = "new.txt";
        ops.failMetaSubstring = "new.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains(
                "Could not determine destination type for rename"));
        assertEquals(0, ops.renameCalls);
        assertTrue(ops.hasFile("primary:dir/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void renameResolvesTypeThroughReadMetaWhenDocumentQueryUnknown() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "data");
        ops.unknownTypeSubstring = "old.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        access.renameItem(permissionUri("dir/old.txt"), permissionUri("dir/new.txt"));

        assertEquals(1, ops.renameCalls);
        assertFalse(ops.has("primary:dir/old.txt"));
        assertTrue(ops.hasFile("primary:dir/new.txt", "data"));
    }

    private java.util.List<java.io.File> sourceBackupFiles() {
        java.io.File cache = context.getCacheDir();
        java.io.File[] files = cache == null ? null
                : cache.listFiles((directory, name) ->
                name.startsWith("safdav-source-") && name.endsWith(".bak"));
        java.util.List<java.io.File> result = new java.util.ArrayList<>();
        if (files != null) {
            java.util.Collections.addAll(result, files);
        }
        return result;
    }

    private java.io.File newSourceBackupFile(java.util.List<java.io.File> before) {
        java.util.List<java.io.File> after = sourceBackupFiles();
        after.removeAll(before);
        assertEquals(1, after.size());
        return after.get(0);
    }

    private static String readUtf8(java.io.File file) throws Exception {
        return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                StandardCharsets.UTF_8);
    }

    @Test
    public void moveSourceTypeUnknownFailsWithoutMutation() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "payload");
        ops.unknownTypeSubstring = "old.txt";
        ops.failMetaSubstring = "old.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(error.getMessage().contains("Could not determine source type for move"));
        assertEquals(0, ops.moveCalls);
        assertEquals(0, ops.renameCalls);
        assertTrue(ops.hasFile("primary:src/old.txt", "payload"));
        assertFalse(ops.has("primary:dst/new.txt"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void moveDestinationTypeUnknownFailsWithoutMutation() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.addFile("primary:dst/new.txt", "old-content");
        ops.unknownTypeSubstring = "new.txt";
        ops.failMetaSubstring = "new.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(error.getMessage().contains(
                "Could not determine destination type for move"));
        assertEquals(0, ops.moveCalls);
        assertEquals(0, ops.renameCalls);
        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertTrue(ops.hasFile("primary:dst/new.txt", "old-content"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void moveRollbackFailureRetainsSourceContentBackup() throws Exception {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "source-data");
        ops.failRenameOnCall = 1;
        ops.failMoveOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);
        java.util.List<java.io.File> before = sourceBackupFiles();

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        java.io.File backup = newSourceBackupFile(before);
        try {
            assertEquals("source-data", readUtf8(backup));
            assertTrue(error.getMessage().contains(
                    "Source content backup retained at " + backup));
            assertFalse(ops.has("primary:src/old.txt"));
            assertTrue(ops.hasFile("primary:dst/old.txt", "source-data"));
        } finally {
            assertTrue(backup.delete() || !backup.exists());
        }
    }

    @Test
    public void documentTypeClassifiesEmptyMimeAsUnknown() {
        String emptyAuthority = "io.github.x0b.test.type.empty";
        ShadowContentResolver.registerProviderInternal(emptyAuthority,
                mimeQueryProvider(""));
        DocumentsContractAccess.DocumentsContractOperations operations =
                new DocumentsContractAccess.AndroidDocumentsContractOperations(
                        context.getContentResolver());

        assertEquals(DocumentsContractAccess.DocumentType.UNKNOWN,
                operations.documentType(treeDocumentUri(emptyAuthority)));
    }

    @Test
    public void documentTypeClassifiesNullMimeAsUnknown() {
        String nullAuthority = "io.github.x0b.test.type.nullmime";
        ShadowContentResolver.registerProviderInternal(nullAuthority,
                mimeQueryProvider(null));
        DocumentsContractAccess.DocumentsContractOperations operations =
                new DocumentsContractAccess.AndroidDocumentsContractOperations(
                        context.getContentResolver());

        assertEquals(DocumentsContractAccess.DocumentType.UNKNOWN,
                operations.documentType(treeDocumentUri(nullAuthority)));
    }

    @Test
    public void readMetaWithNullMimeTypeMarksTypeUnknown() {
        final MatrixCursor cursor = new MatrixCursor(new String[]{
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                android.provider.DocumentsContract.Document.COLUMN_SIZE
        });
        cursor.addRow(new Object[]{"primary:dir/child.txt", "child.txt", null, 0L, 0L});
        ShadowContentResolver.registerProviderInternal(
                ProviderPaths.ANDROID_PROVIDER_AUTHORITY, queryProvider(cursor));
        RawAccess access = new RawAccess(context, new FakeOperations());

        SafFastItem item = access.readMeta(permissionUri("dir/child.txt"));

        assertEquals("child.txt", item.getName());
        assertFalse(item.isCollection());
        assertFalse(item.isTypeKnown());
    }

    @Test
    public void readMetaWithEmptyMimeTypeFallsBackToOctetStreamAndMarksTypeUnknown() {
        final MatrixCursor cursor = new MatrixCursor(new String[]{
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                android.provider.DocumentsContract.Document.COLUMN_SIZE
        });
        cursor.addRow(new Object[]{"primary:dir/child.txt", "child.txt", "", 0L, 0L});
        ShadowContentResolver.registerProviderInternal(
                ProviderPaths.ANDROID_PROVIDER_AUTHORITY, queryProvider(cursor));
        RawAccess access = new RawAccess(context, new FakeOperations());

        SafFastItem item = access.readMeta(permissionUri("dir/child.txt"));

        assertEquals("application/octet-stream", item.getContentType());
        assertFalse(item.isCollection());
        assertFalse(item.isTypeKnown());
    }

    @Test
    public void safFastItemEmptyContentTypeFallsBackToOctetStream() {
        SafFastItem empty = new SafFastItem(permissionUri("dir/a.txt"), "a.txt",
                "", 0L, 0L, false);
        SafFastItem nullType = new SafFastItem(permissionUri("dir/b.txt"), "b.txt",
                null, 0L, 0L, false);

        assertEquals("application/octet-stream", empty.getContentType());
        assertEquals("application/octet-stream", nullType.getContentType());
    }

    @Test
    public void nullMimeWrapperRenameFailsClosed() {
        final MatrixCursor cursor = new MatrixCursor(new String[]{
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                android.provider.DocumentsContract.Document.COLUMN_SIZE
        });
        cursor.addRow(new Object[]{"primary:dir/old.txt", "old.txt", null, 0L, 4L});
        ShadowContentResolver.registerProviderInternal(
                ProviderPaths.ANDROID_PROVIDER_AUTHORITY, queryProvider(cursor));
        FakeOperations ops = new FakeOperations();
        ops.documentTypeResult = DocumentsContractAccess.DocumentType.UNKNOWN;
        RawAccess access = new RawAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains("Could not determine source type for rename"));
        assertTrue(ops.calls.isEmpty());
    }

    @Test
    public void nullMimeWrapperMoveFailsClosed() {
        final MatrixCursor cursor = new MatrixCursor(new String[]{
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                android.provider.DocumentsContract.Document.COLUMN_SIZE
        });
        cursor.addRow(new Object[]{"primary:src/old.txt", "old.txt", null, 0L, 4L});
        ShadowContentResolver.registerProviderInternal(
                ProviderPaths.ANDROID_PROVIDER_AUTHORITY, queryProvider(cursor));
        FakeOperations ops = new FakeOperations();
        ops.documentTypeResult = DocumentsContractAccess.DocumentType.UNKNOWN;
        RawAccess access = new RawAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(error.getMessage().contains("Could not determine source type for move"));
        assertTrue(ops.calls.isEmpty());
    }

    @Test
    public void renameDocumentReadFailurePreservesIoExceptionCause() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "payload");
        ops.readFailureSubstring = "old.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains("Could not verify source content before rename"));
        assertTrue(error.getCause() instanceof IOException);
        assertEquals("document read failed", error.getCause().getMessage());
        assertTrue(ops.hasFile("primary:dir/old.txt", "payload"));
        assertFalse(ops.has("primary:dir/new.txt"));
    }

    private static final class RawAccess extends DocumentsContractAccess {
        RawAccess(Context context, DocumentsContractAccess.DocumentsContractOperations operations) {
            super(context, new RecordingSafFileAccess(context), operations);
        }
    }

    @Test
    public void nullMimeReadMetaFallbackFailsRenameClosed() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:dir");
        ops.addFile("primary:dir/old.txt", "data");
        ops.unknownTypeSubstring = "old.txt";
        ops.unknownMetaTypeSubstring = "old.txt";
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.renameItem(permissionUri("dir/old.txt"),
                        permissionUri("dir/new.txt")));

        assertTrue(error.getMessage().contains("Could not determine source type for rename"));
        assertEquals(0, ops.renameCalls);
        assertTrue(ops.hasFile("primary:dir/old.txt", "data"));
        assertFalse(ops.has("primary:dir/new.txt"));
        assertNoTemporaryEntries(ops);
    }

    @Test
    public void documentTypeClassifiesFileDirectoryAndUnknown() {
        String fileAuthority = "io.github.x0b.test.type.file";
        String directoryAuthority = "io.github.x0b.test.type.dir";
        String unknownAuthority = "io.github.x0b.test.type.unknown";
        ShadowContentResolver.registerProviderInternal(fileAuthority,
                mimeQueryProvider("text/plain"));
        ShadowContentResolver.registerProviderInternal(directoryAuthority,
                mimeQueryProvider(
                        android.provider.DocumentsContract.Document.MIME_TYPE_DIR));
        ShadowContentResolver.registerProviderInternal(unknownAuthority,
                mimeQueryProvider(null));
        DocumentsContractAccess.DocumentsContractOperations operations =
                new DocumentsContractAccess.AndroidDocumentsContractOperations(
                        context.getContentResolver());

        assertEquals(DocumentsContractAccess.DocumentType.FILE,
                operations.documentType(
                        treeDocumentUri(fileAuthority)));
        assertEquals(DocumentsContractAccess.DocumentType.DIRECTORY,
                operations.documentType(
                        treeDocumentUri(directoryAuthority)));
        assertEquals(DocumentsContractAccess.DocumentType.UNKNOWN,
                operations.documentType(
                        treeDocumentUri(unknownAuthority)));
    }

    @Test
    public void documentTypeReturnsUnknownOnQueryFailureAndNullUri() {
        String failureAuthority = "io.github.x0b.test.type.failure";
        ShadowContentResolver.registerProviderInternal(failureAuthority,
                failingQueryProvider());
        DocumentsContractAccess.DocumentsContractOperations operations =
                new DocumentsContractAccess.AndroidDocumentsContractOperations(
                        context.getContentResolver());

        assertEquals(DocumentsContractAccess.DocumentType.UNKNOWN,
                operations.documentType(treeDocumentUri(failureAuthority)));
        assertEquals(DocumentsContractAccess.DocumentType.UNKNOWN,
                operations.documentType(null));
    }

    private static Uri documentStyleUri(String relativePath) {
        return Uri.parse("content://com.android.externalstorage.documents/document/primary:"
                + relativePath);
    }

    private static Uri hierarchicalDocumentStyleUri(String relativePath) throws Exception {
        String docId = java.net.URLEncoder.encode("primary:" + relativePath, "UTF-8")
                .replace("%2F", "%2F");
        return Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary%3A/document/"
                        + docId);
    }

    private static InputStream contentStream(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertNoTemporaryFiles(TestSafTree tree, String relativeDir) {
        File[] children = tree.file(relativeDir).listFiles();
        assertTrue(children != null);
        for (File child : children) {
            assertFalse("Unexpected temporary file " + child.getName(),
                    child.getName().startsWith(".safdav-"));
        }
    }

    @Test
    public void writeFileDocumentUriStagesReplacementAndRestoresOnCorruption() throws Exception {
        TestSafTree tree = new TestSafTree(context);
        try {
            tree.writeFile("dir/file.txt", "original");
            tree.behavior.truncateOnRenameToName = "file.txt";
            tree.behavior.truncateOnRenameBytes = 3;
            DocumentsContractAccess access = new DocumentsContractAccess(context,
                    tree.newAccess(), new FakeOperations());

            assertThrows(FileAccessError.class,
                    () -> access.writeFile(documentStyleUri("/dir/file.txt"),
                            contentStream("replacement"), 11L));

            assertEquals("original", tree.readFile("dir/file.txt"));
            assertNoTemporaryFiles(tree, "dir");
        } finally {
            tree.cleanup();
        }
    }

    @Test
    public void writeFileHierarchicalDocumentUriRejectsSilentDiscard() throws Exception {
        TestSafTree tree = new TestSafTree(context);
        try {
            tree.writeFile("dir/file.txt", "original");
            tree.outputOpener = (uri, file) -> new ByteArrayOutputStream();
            DocumentsContractAccess access = new DocumentsContractAccess(context,
                    tree.newAccess(), new FakeOperations());

            assertThrows(FileAccessError.class,
                    () -> access.writeFile(hierarchicalDocumentStyleUri("/dir/file.txt"),
                            contentStream("replacement"), 11L));

            assertEquals("original", tree.readFile("dir/file.txt"));
            assertNoTemporaryFiles(tree, "dir");
        } finally {
            tree.cleanup();
        }
    }

    @Test
    public void writeFileDocumentUriReplacesWithZeroByteContent() throws Exception {
        TestSafTree tree = new TestSafTree(context);
        try {
            tree.writeFile("dir/file.txt", "original");
            DocumentsContractAccess access = new DocumentsContractAccess(context,
                    tree.newAccess(), new FakeOperations());

            access.writeFile(documentStyleUri("/dir/file.txt"),
                    contentStream(""), 0L);

            assertTrue(tree.file("dir/file.txt").isFile());
            assertEquals(0L, tree.file("dir/file.txt").length());
            assertNoTemporaryFiles(tree, "dir");
        } finally {
            tree.cleanup();
        }
    }

    @Test
    public void writeFileDocumentUriIgnoresIncorrectLengthMetadata() throws Exception {
        TestSafTree tree = new TestSafTree(context);
        try {
            tree.writeFile("dir/file.txt", "original");
            tree.behavior.lengthResolver = file -> 9999L;
            DocumentsContractAccess access = new DocumentsContractAccess(context,
                    tree.newAccess(), new FakeOperations());

            access.writeFile(documentStyleUri("/dir/file.txt"),
                    contentStream("new-body"), 8L);

            assertEquals("new-body", tree.readFile("dir/file.txt"));
            assertNoTemporaryFiles(tree, "dir");
        } finally {
            tree.cleanup();
        }
    }

    @Test
    public void writeFileTreeUriStillStagesReplacementAndVerifiesContent() throws Exception {
        TestSafTree tree = new TestSafTree(context);
        try {
            tree.writeFile("dir/file.txt", "original");
            tree.outputOpener = (uri, file) -> new ByteArrayOutputStream();
            DocumentsContractAccess access = new DocumentsContractAccess(context,
                    tree.newAccess(), new FakeOperations());

            assertThrows(FileAccessError.class,
                    () -> access.writeFile(tree.permissionUri("dir/file.txt"),
                            contentStream("replacement"), 11L));

            assertEquals("original", tree.readFile("dir/file.txt"));
            assertNoTemporaryFiles(tree, "dir");
        } finally {
            tree.cleanup();
        }
    }

    @Test
    public void moveRollbackRenameNullAfterSideEffectFindsContentAndRestoresSource() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.corruptOnRenameCall = 1;
        ops.corruptOnRenameContent = "unexpected";
        ops.renameNullAfterSideEffectOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertFalse(ops.has("primary:dst/old.txt"));
        assertFalse(ops.has("primary:dst/new.txt"));
        assertNoTemporaryEntries(ops);
        assertTrue(error.getMessage().contains("rename rollback returned no document"));
        assertTrue(error.getMessage().contains("old.txt"));
    }

    @Test
    public void moveCrossDirectoryRollbackRenameThrowAfterSideEffectRestoresSource() {
        TreeOperations ops = new TreeOperations();
        ops.addDirectory("primary:src");
        ops.addDirectory("primary:dst");
        ops.addFile("primary:src/old.txt", "new-content");
        ops.corruptOnRenameCall = 1;
        ops.corruptOnRenameContent = "unexpected";
        ops.renameThrowAfterSideEffectOnCall = 2;
        TreeBackedAccess access = new TreeBackedAccess(context, ops);

        FileAccessError error = assertThrows(FileAccessError.class,
                () -> access.moveItem(permissionUri("src/old.txt"),
                        permissionUri("dst/new.txt")));

        assertTrue(ops.hasFile("primary:src/old.txt", "new-content"));
        assertFalse(ops.has("primary:dst/old.txt"));
        assertFalse(ops.has("primary:dst/new.txt"));
        assertNoTemporaryEntries(ops);
        assertTrue(error.getMessage().contains("rename rollback returned no document"));
    }

    @Test
    public void writeFileForwardsStreamContentToSafFileAccess() throws Exception {
        RecordingSafFileAccess sfa = new RecordingSafFileAccess(context);
        TestAccess access = new TestAccess(context, sfa, new FakeOperations());
        Uri documentUri = Uri.parse(
                "content://com.android.externalstorage.documents/tree/primary%3A/document/primary%3A%2Fdir%2Ffile.txt");

        access.writeFile(documentUri, contentStream("payload"), 7L);

        assertEquals(documentUri, sfa.lastWrittenUri);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8), sfa.lastWrittenContent);
    }
}
