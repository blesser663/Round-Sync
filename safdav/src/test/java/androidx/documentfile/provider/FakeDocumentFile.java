package androidx.documentfile.provider;

import android.net.Uri;

import java.io.File;

/**
 * Test DocumentFile backed by a temporary directory. The fixture never touches real user data.
 */
public class FakeDocumentFile extends DocumentFile {

    public static class Behavior {
        public boolean failCreateFile;
        public boolean failCreateDirectory;
        public boolean failDelete;
        public int failDeleteOnAttempt = -1;
        public int deleteAttempts;
        public boolean failRename;
        public int failRenameOnAttempt = -1;
        public int autoRenameOnAttempt = -1;
        public int renameAttempts;
        public String failListFilesForDirectory;
        public String omitChildOnceFromDirectory;
        public String omitChildNameOnce;
        public int omitCount;
        public LengthResolver lengthResolver;
        public String truncateOnRenameToName;
        public int truncateOnRenameBytes;
        public int truncateOnRenameMatchAttempt = 1;
        public int truncateOnRenameMatchCount;
        public String deleteReportsSuccessWithoutRemovingPrefix;
        public int deleteFalseAfterRemovingOnAttempt = -1;
        public int deleteThrowsAfterRemovingOnAttempt = -1;
        public int renameFalseAfterMovingOnAttempt = -1;
        public int leaveSourceCopyOnRenameAttempt = -1;

        public interface LengthResolver {
            Long resolve(File file);
        }

        public interface TypeResolver {
            String resolve(File file);
        }

        public TypeResolver typeResolver;

        public interface ListFilesHook {
            boolean shouldFail(File directory, int attempt);
        }

        public ListFilesHook listFilesHook;
        public int listFilesAttempts;

        public interface ExistsHook {
            boolean shouldFail(File file, int deleteAttempts);
        }

        public ExistsHook existsHook;

        public interface CreateHook {
            void beforeCreate(File directory, String displayName);
        }

        public CreateHook beforeCreateFile;
        public CreateHook beforeCreateDirectory;
        public int createFileAttempts;
        public int createDirectoryAttempts;
        public int autoRenameCreateFileOnAttempt = -1;
        public int autoRenameCreateDirectoryOnAttempt = -1;
        public int createFileReturnsNullOnAttempt = -1;
        public int createFileThrowsOnAttempt = -1;
        public int createDirectoryReturnsNullOnAttempt = -1;
        public int createDirectoryThrowsOnAttempt = -1;

        public interface RenameHook {
            void afterRename(File newFile, int attempt);
        }

        public RenameHook afterRename;
    }

    private File file;
    private final Behavior behavior;

    public FakeDocumentFile(File file, Behavior behavior) {
        super((DocumentFile) null);
        this.file = file;
        this.behavior = behavior;
    }

    public FakeDocumentFile(File file) {
        this(file, new Behavior());
    }

    @Override
    public DocumentFile createFile(String mimeType, String displayName) {
        behavior.createFileAttempts++;
        int attempt = behavior.createFileAttempts;
        if (behavior.failCreateFile || !file.isDirectory() || displayName == null) {
            return null;
        }
        if (behavior.beforeCreateFile != null) {
            behavior.beforeCreateFile.beforeCreate(file, displayName);
        }
        if (behavior.createFileThrowsOnAttempt == attempt) {
            throw new IllegalStateException("createFile failed after side effect: " + displayName);
        }
        if (behavior.createFileReturnsNullOnAttempt == attempt) {
            return null;
        }
        String actualName = displayName;
        if (behavior.autoRenameCreateFileOnAttempt == attempt
                || new File(file, displayName).exists()) {
            actualName = uniqueName(displayName);
        }
        File target = new File(file, actualName);
        try {
            if (!target.createNewFile()) {
                return null;
            }
        } catch (Exception e) {
            return null;
        }
        return new FakeDocumentFile(target, behavior);
    }

    @Override
    public DocumentFile createDirectory(String displayName) {
        behavior.createDirectoryAttempts++;
        int attempt = behavior.createDirectoryAttempts;
        if (behavior.failCreateDirectory || !file.isDirectory() || displayName == null) {
            return null;
        }
        if (behavior.beforeCreateDirectory != null) {
            behavior.beforeCreateDirectory.beforeCreate(file, displayName);
        }
        if (behavior.createDirectoryThrowsOnAttempt == attempt) {
            throw new IllegalStateException("createDirectory failed after side effect: " + displayName);
        }
        if (behavior.createDirectoryReturnsNullOnAttempt == attempt) {
            return null;
        }
        String actualName = displayName;
        if (behavior.autoRenameCreateDirectoryOnAttempt == attempt
                || new File(file, displayName).exists()) {
            actualName = uniqueName(displayName);
        }
        File target = new File(file, actualName);
        if (!target.mkdirs()) {
            return null;
        }
        return new FakeDocumentFile(target, behavior);
    }

    private String uniqueName(String displayName) {
        for (int i = 1; ; i++) {
            String candidate = displayName + " (" + i + ")";
            if (!new File(file, candidate).exists()) {
                return candidate;
            }
        }
    }

    @Override
    public Uri getUri() {
        return Uri.fromFile(file);
    }

    @Override
    public String getName() {
        return file.getName();
    }

    @Override
    public String getType() {
        if (behavior.typeResolver != null) {
            return behavior.typeResolver.resolve(file);
        }
        return file.isDirectory() ? "inode/directory" : "application/octet-stream";
    }

    @Override
    public boolean isDirectory() {
        if (behavior.typeResolver != null) {
            return isDirectoryType(behavior.typeResolver.resolve(file));
        }
        return file.isDirectory();
    }

    @Override
    public boolean isFile() {
        if (behavior.typeResolver != null) {
            String type = behavior.typeResolver.resolve(file);
            return type != null && !type.isEmpty() && !isDirectoryType(type);
        }
        return file.isFile();
    }

    private static boolean isDirectoryType(String type) {
        return "vnd.android.document/directory".equals(type)
                || "inode/directory".equals(type);
    }

    @Override
    public boolean isVirtual() {
        return false;
    }

    @Override
    public long lastModified() {
        return file.lastModified();
    }

    @Override
    public long length() {
        if (behavior.lengthResolver != null) {
            Long resolved = behavior.lengthResolver.resolve(file);
            if (resolved != null) {
                return resolved;
            }
        }
        return file.isFile() ? file.length() : 0L;
    }

    @Override
    public boolean canRead() {
        return file.canRead();
    }

    @Override
    public boolean canWrite() {
        return file.canWrite();
    }

    @Override
    public boolean delete() {
        behavior.deleteAttempts++;
        if (behavior.failDelete || behavior.failDeleteOnAttempt == behavior.deleteAttempts) {
            return false;
        }
        if (behavior.deleteReportsSuccessWithoutRemovingPrefix != null
                && file.getName().startsWith(behavior.deleteReportsSuccessWithoutRemovingPrefix)) {
            return true;
        }
        boolean removed = deleteRecursively(file);
        if (removed && behavior.deleteThrowsAfterRemovingOnAttempt == behavior.deleteAttempts) {
            throw new IllegalStateException("delete failed after removing " + file.getName());
        }
        if (removed && behavior.deleteFalseAfterRemovingOnAttempt == behavior.deleteAttempts) {
            return false;
        }
        return removed;
    }

    private static boolean deleteRecursively(File target) {
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return target.delete();
    }

    @Override
    public boolean exists() {
        if (behavior.existsHook != null
                && behavior.existsHook.shouldFail(file, behavior.deleteAttempts)) {
            throw new IllegalStateException("transient exists probe failure at " + file.getName());
        }
        return file.exists();
    }

    @Override
    public DocumentFile[] listFiles() {
        behavior.listFilesAttempts++;
        if (behavior.listFilesHook != null
                && behavior.listFilesHook.shouldFail(file, behavior.listFilesAttempts)) {
            throw new IllegalStateException("transient directory probe failure at " + file.getName());
        }
        if (!file.isDirectory()) {
            return new DocumentFile[0];
        }
        if (behavior.failListFilesForDirectory != null
                && behavior.failListFilesForDirectory.equals(file.getName())) {
            return null;
        }
        File[] children = file.listFiles();
        if (children == null) {
            return new DocumentFile[0];
        }
        boolean omitChild = false;
        if (behavior.omitChildOnceFromDirectory != null
                && behavior.omitChildOnceFromDirectory.equals(file.getName())) {
            behavior.omitCount++;
            omitChild = behavior.omitCount == 1;
        }
        java.util.List<DocumentFile> result = new java.util.ArrayList<>();
        for (File child : children) {
            if (omitChild && child.getName().equals(behavior.omitChildNameOnce)) {
                continue;
            }
            result.add(new FakeDocumentFile(child, behavior));
        }
        return result.toArray(new DocumentFile[0]);
    }

    @Override
    public boolean renameTo(String displayName) {
        behavior.renameAttempts++;
        if (behavior.failRename || behavior.failRenameOnAttempt == behavior.renameAttempts
                || displayName == null) {
            return false;
        }
        String actualName = displayName;
        if (behavior.autoRenameOnAttempt == behavior.renameAttempts) {
            actualName = displayName + " (1)";
        }
        File target = new File(file.getParentFile(), actualName);
        if (target.equals(file)) {
            return true;
        }
        File source = file;
        if (!file.renameTo(target)) {
            return false;
        }
        file = target;
        if (behavior.leaveSourceCopyOnRenameAttempt == behavior.renameAttempts) {
            try {
                java.nio.file.Files.copy(target.toPath(), source.toPath());
            } catch (Exception ignored) {
                // Best effort fixture copy for provider rename semantics tests.
            }
        }
        if (behavior.truncateOnRenameToName != null
                && behavior.truncateOnRenameToName.equals(displayName)) {
            behavior.truncateOnRenameMatchCount++;
            if (behavior.truncateOnRenameMatchCount == behavior.truncateOnRenameMatchAttempt) {
                truncate(target, behavior.truncateOnRenameBytes);
            }
        }
        if (behavior.afterRename != null) {
            behavior.afterRename.afterRename(target, behavior.renameAttempts);
        }
        return behavior.renameFalseAfterMovingOnAttempt != behavior.renameAttempts;
    }

    private static void truncate(File target, int maxBytes) {
        if (!target.isFile()) {
            return;
        }
        try {
            byte[] content = java.nio.file.Files.readAllBytes(target.toPath());
            int kept = Math.max(0, Math.min(maxBytes, content.length));
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
                out.write(content, 0, kept);
            }
        } catch (Exception ignored) {
            // Test fixture best effort corruption for verification failure scenarios.
        }
    }
}
