package io.github.x0b.safdav.saf;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;

import io.github.x0b.safdav.file.ItemAccess;
import io.github.x0b.safdav.file.SafItem;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Public test bridge exposing production {@link DocumentsContractAccess} logic backed by a
 * disposable filesystem tree with real document content read-back.
 */
public final class FixtureDcaItemAccess implements ItemAccess<SafItem>, AutoCloseable {

    private final TestSafTree tree;
    private final SafFileAccess sfa;
    private final FileOperations operations;
    private final FileBackedDca access;

    public FixtureDcaItemAccess(Context context) throws IOException {
        tree = new TestSafTree(context);
        sfa = tree.newAccess();
        operations = new FileOperations(tree);
        access = new FileBackedDca(context, sfa, operations);
    }

    public void putFixtureFile(String relativePath, String content) throws IOException {
        tree.writeFile(relativePath, content);
    }

    public void makeFixtureDirectory(String relativePath) {
        tree.file(relativePath).mkdirs();
    }

    public String readFixtureFile(String relativePath) throws IOException {
        return tree.readFile(relativePath);
    }

    public boolean fixtureFileExists(String relativePath) {
        return tree.file(relativePath).exists();
    }

    public boolean hasTemporaryEntries(String relativeDirectory) {
        File dir = relativeDirectory == null || relativeDirectory.isEmpty()
                ? tree.root : tree.file(relativeDirectory);
        File[] children = dir.listFiles();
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

    public void corruptDestinationAfterRenameToName(String name, String content) {
        operations.corruptRenameTargetName = name;
        operations.corruptRenameContent = content;
    }

    public void corruptDestinationAfterMove(String content) {
        operations.corruptMoveContent = content;
    }

    public void failDcaRenameOnCall(int call) {
        operations.failRenameOnCall = call;
    }

    public void failDcaMoveOnCall(int call) {
        operations.failMoveOnCall = call;
    }

    public void unknownLookupForSubstring(String substring) {
        operations.unknownLookupSubstring = substring;
    }

    public void unknownTypeForSubstring(String substring) {
        operations.unknownTypeSubstring = substring;
    }

    public void copyOnDcaRenameCall(int call) {
        operations.copyRenameOnCall = call;
    }

    public void throwAfterDcaRenameCall(int call) {
        operations.renameThrowAfterSideEffectOnCall = call;
    }

    public void failDcaRenameWithoutSideEffectOnCall(int call) {
        operations.failRenameOnCall = call;
    }

    @Override
    public List<? extends SafItem> list(Uri uri) {
        return access.list(uri);
    }

    @Override
    public InputStream readFile(SafItem documentUri) {
        if (!(documentUri instanceof SafFastItem)) {
            throw new io.github.x0b.safdav.file.FileAccessError("Unexpected item type");
        }
        return access.readFile((SafFastItem) documentUri);
    }

    @Override
    public SafItem readMeta(Uri uri) {
        return access.readMeta(uri);
    }

    @Override
    public void writeFile(Uri documentUri, InputStream stream, long len) {
        access.writeFile(documentUri, stream, len);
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

    private static final class FileBackedDca extends DocumentsContractAccess {
        private final SafFileAccess sfa;
        private final FileOperations operations;

        FileBackedDca(Context context, SafFileAccess sfa, FileOperations operations) {
            super(context, sfa, operations);
            this.sfa = sfa;
            this.operations = operations;
        }

        @Override
        public List<SafFastItem> list(Uri uri) {
            List<SafFastItem> items = new ArrayList<>();
            for (SafFileItem item : sfa.list(uri)) {
                items.add(new SafFastItem(item.getUri(), item.getName(), item.getContentType(),
                        0L, item.getLength(), item.isCollection()));
            }
            return items;
        }

        @Override
        public SafFastItem readMeta(Uri uri) {
            SafFileItem item = sfa.readMeta(uri);
            List<SafFastItem> children = item.isCollection() ? list(uri) : null;
            return new SafFastItem(item.getUri(), item.getName(), item.getContentType(),
                    0L, item.getLength(), item.isCollection(), children);
        }

        @Override
        public InputStream readFile(SafFastItem documentUri) {
            File file = operations.file(documentUri.getUri());
            if (!file.isFile()) {
                throw new io.github.x0b.safdav.file.ItemNotFoundException();
            }
            try {
                return new FileInputStream(file);
            } catch (FileNotFoundException e) {
                throw new io.github.x0b.safdav.file.ItemNotFoundException(e);
            }
        }
    }

    private static final class FileOperations
            implements DocumentsContractAccess.DocumentsContractOperations {
        private static final String AUTHORITY = "com.android.externalstorage.documents";
        final Context context;
        final TestSafTree tree;
        int failRenameOnCall = -1;
        int failMoveOnCall = -1;
        int copyRenameOnCall = -1;
        int renameThrowAfterSideEffectOnCall = -1;
        int renameCalls;
        int moveCalls;
        String corruptRenameTargetName;
        String corruptRenameContent;
        String corruptMoveContent;
        String unknownLookupSubstring;
        String unknownTypeSubstring;

        FileOperations(TestSafTree tree) {
            this.context = tree.context;
            this.tree = tree;
        }

        File file(Uri uri) {
            return tree.fileFromUri(uri);
        }

        private Uri documentUri(File file) {
            String relative = tree.root.toURI().relativize(file.toURI()).getPath();
            return Uri.parse("content://" + AUTHORITY + "/document/primary:" + relative);
        }

        private static void deleteRecursively(File target) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
            target.delete();
        }

        private void maybeCorruptRename(File target, String displayName) {
            if (corruptRenameContent != null && displayName != null
                    && (corruptRenameTargetName == null
                    || corruptRenameTargetName.equals(displayName))) {
                String corrupted = corruptRenameContent;
                corruptRenameContent = null;
                try {
                    tree.writeFile(tree.root.toURI().relativize(target.toURI()).getPath(),
                            corrupted);
                } catch (IOException e) {
                    throw new io.github.x0b.safdav.file.FileAccessError(e);
                }
            }
        }

        @Override
        public Uri createDocument(Uri parentUri, String mimeType, String displayName)
                throws FileNotFoundException {
            File parent = file(parentUri);
            if (!parent.isDirectory()) {
                throw new FileNotFoundException("No parent for " + parentUri);
            }
            File target = new File(parent, displayName);
            try {
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)
                        || "inode/directory".equals(mimeType)) {
                    if (!target.mkdirs()) {
                        throw new FileNotFoundException("Could not create " + target);
                    }
                } else if (!target.createNewFile()) {
                    throw new FileNotFoundException("Could not create " + target);
                }
            } catch (IOException e) {
                throw new FileNotFoundException(e.getMessage());
            }
            return documentUri(target);
        }

        @Override
        public boolean deleteDocument(Uri documentUri) throws FileNotFoundException {
            File target = file(documentUri);
            if (!target.exists()) {
                return false;
            }
            deleteRecursively(target);
            return !target.exists();
        }

        @Override
        public Uri moveDocument(Uri sourceDocumentUri, Uri sourceParentDocumentUri,
                                Uri targetParentDocumentUri) throws FileNotFoundException {
            moveCalls++;
            if (moveCalls == failMoveOnCall) {
                return null;
            }
            File source = file(sourceDocumentUri);
            File targetParent = file(targetParentDocumentUri);
            File target = new File(targetParent, source.getName());
            if (!source.exists() || !targetParent.isDirectory()) {
                return null;
            }
            if (!source.renameTo(target)) {
                return null;
            }
            if (corruptMoveContent != null) {
                try {
                    tree.writeFile(tree.root.toURI().relativize(target.toURI()).getPath(),
                            corruptMoveContent);
                } catch (IOException e) {
                    throw new io.github.x0b.safdav.file.FileAccessError(e);
                }
            }
            return documentUri(target);
        }

        @Override
        public Uri renameDocument(Uri documentUri, String displayName)
                throws FileNotFoundException {
            renameCalls++;
            if (renameCalls == failRenameOnCall) {
                return null;
            }
            File source = file(documentUri);
            File target = new File(source.getParentFile(), displayName);
            if (!source.exists() || target.exists()) {
                return null;
            }
            if (copyRenameOnCall == renameCalls) {
                try {
                    java.nio.file.Files.copy(source.toPath(), target.toPath());
                } catch (IOException e) {
                    throw new FileNotFoundException(e.getMessage());
                }
            } else if (!source.renameTo(target)) {
                return null;
            }
            maybeCorruptRename(target, displayName);
            if (renameThrowAfterSideEffectOnCall == renameCalls) {
                throw new io.github.x0b.safdav.file.FileAccessError(
                        "rename failed after side effect");
            }
            return documentUri(target);
        }

        @Override
        public String queryDisplayName(Uri documentUri) {
            File target = file(documentUri);
            return target.exists() ? target.getName() : null;
        }

        @Override
        public DocumentsContractAccess.DocumentLookup lookupDocument(Uri documentUri) {
            if (unknownLookupSubstring != null
                    && documentUri.toString().contains(unknownLookupSubstring)) {
                return DocumentsContractAccess.DocumentLookup.UNKNOWN;
            }
            File target = file(documentUri);
            return target.exists() ? DocumentsContractAccess.DocumentLookup.present(target.getName())
                    : DocumentsContractAccess.DocumentLookup.ABSENT;
        }

        @Override
        public InputStream openDocument(Uri documentUri) throws FileNotFoundException {
            File target = file(documentUri);
            if (!target.isFile()) {
                throw new FileNotFoundException("No document content for " + documentUri);
            }
            return new FileInputStream(target);
        }

        @Override
        public OutputStream openDocumentOutputStream(Uri documentUri)
                throws FileNotFoundException {
            File target = file(documentUri);
            if (!target.isFile()) {
                throw new FileNotFoundException("No document content for " + documentUri);
            }
            return new FileOutputStream(target);
        }

        @Override
        public DocumentsContractAccess.DocumentType documentType(Uri documentUri) {
            if (unknownTypeSubstring != null
                    && documentUri.toString().contains(unknownTypeSubstring)) {
                return DocumentsContractAccess.DocumentType.UNKNOWN;
            }
            return file(documentUri).isDirectory()
                    ? DocumentsContractAccess.DocumentType.DIRECTORY
                    : DocumentsContractAccess.DocumentType.FILE;
        }
    }
}
