package io.github.x0b.safdav.saf;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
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
            lastMoveSource = sourceDocumentUri;
            lastMoveSourceParent = sourceParentDocumentUri;
            lastMoveTargetParent = targetParentDocumentUri;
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

        RecordingSafFileAccess(Context context) {
            super(context);
        }

        @Override
        public void writeFile(Uri documentUri, InputStream stream, long len) {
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
}
