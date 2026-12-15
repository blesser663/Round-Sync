package io.github.x0b.safdav.saf;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    }

    private static final class RecordingSafFileAccess extends SafFileAccess {
        boolean failWrite;
        boolean moveCalled;
        Uri movedFrom;
        Uri movedTo;
        Uri lastWrittenUri;

        RecordingSafFileAccess(Context context) {
            super(context);
        }

        @Override
        public void writeFile(Uri documentUri, InputStream stream, long len) {
            lastWrittenUri = documentUri;
            if (failWrite) {
                throw new FileAccessError();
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
    public void moveCrossDirectoryFileNotFoundPropagates() {
        FakeOperations ops = new FakeOperations();
        ops.moveException = new FileNotFoundException("missing");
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
            final String content;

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
            Entry source = entries.remove(sourceId);
            if (source == null) {
                return null;
            }
            String targetParentId = idOf(targetParentDocumentUri);
            String targetId = joinId(targetParentId, source.name);
            entries.put(targetId, new Entry(targetParentId, source.name, source.content));
            return documentUri(targetId);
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
            entries.remove(id);
            String targetId = joinId(entry.parentId, actualName);
            entries.put(targetId, new Entry(entry.parentId, actualName, entry.content));
            return documentUri(targetId);
        }

        @Override
        public String queryDisplayName(Uri documentUri) {
            Entry entry = entries.get(idOf(documentUri));
            return entry != null ? entry.name : null;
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
            TreeOperations.Entry entry = ops.entryForPermission(uri);
            if (entry == null) {
                throw new ItemNotFoundException();
            }
            boolean directory = entry.content == null;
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
}
