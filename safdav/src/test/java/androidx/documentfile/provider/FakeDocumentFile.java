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
        public boolean failRename;
        public LengthResolver lengthResolver;

        public interface LengthResolver {
            Long resolve(File file);
        }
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
        if (behavior.failCreateFile || !file.isDirectory() || displayName == null) {
            return null;
        }
        File target = new File(file, displayName);
        try {
            if (!target.exists() && !target.createNewFile()) {
                return null;
            }
        } catch (Exception e) {
            return null;
        }
        return new FakeDocumentFile(target, behavior);
    }

    @Override
    public DocumentFile createDirectory(String displayName) {
        if (behavior.failCreateDirectory || !file.isDirectory() || displayName == null) {
            return null;
        }
        File target = new File(file, displayName);
        if (!target.exists() && !target.mkdirs()) {
            return null;
        }
        return new FakeDocumentFile(target, behavior);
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
        return file.isDirectory() ? "inode/directory" : "application/octet-stream";
    }

    @Override
    public boolean isDirectory() {
        return file.isDirectory();
    }

    @Override
    public boolean isFile() {
        return file.isFile();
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
        if (behavior.failDelete) {
            return false;
        }
        return deleteRecursively(file);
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
        return file.exists();
    }

    @Override
    public DocumentFile[] listFiles() {
        if (!file.isDirectory()) {
            return new DocumentFile[0];
        }
        File[] children = file.listFiles();
        if (children == null) {
            return new DocumentFile[0];
        }
        DocumentFile[] result = new DocumentFile[children.length];
        for (int i = 0; i < children.length; i++) {
            result[i] = new FakeDocumentFile(children[i], behavior);
        }
        return result;
    }

    @Override
    public boolean renameTo(String displayName) {
        if (behavior.failRename || displayName == null) {
            return false;
        }
        File target = new File(file.getParentFile(), displayName);
        if (target.equals(file)) {
            return true;
        }
        if (!file.renameTo(target)) {
            return false;
        }
        file = target;
        return true;
    }
}
