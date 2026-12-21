package ca.pkay.rcloneexplorer;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import ca.pkay.rcloneexplorer.Items.RemoteItem;
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class RcloneSyncTest {
    @Test(timeout = 30000)
    public void syncCopiesDeletesAndReportsFailure() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Rclone rclone = new Rclone(context);
        File root = File.createTempFile("rclone-sync-", "", context.getCacheDir());
        assertTrue(root.delete());
        assertTrue(root.mkdir());
        File source = new File(root, "source");
        File destination = new File(root, "destination");
        File original = new File(source, "file.txt");
        File synced = new File(destination, original.getName());
        try {
            assertTrue(source.mkdir());
            assertTrue(destination.mkdir());
            try (FileOutputStream output = new FileOutputStream(original)) {
                output.write("Round Sync".getBytes(StandardCharsets.UTF_8));
            }

            sync(rclone, source, destination, true);
            assertTrue(synced.isFile());
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(synced), StandardCharsets.UTF_8))) {
                assertEquals("Round Sync", reader.readLine());
            }

            sync(rclone, new File(root, "missing"), destination, false);
            assertTrue(synced.isFile());

            assertTrue(original.delete());
            sync(rclone, source, destination, true);
            assertFalse(synced.exists());
        } finally {
            original.delete();
            synced.delete();
            source.delete();
            destination.delete();
            root.delete();
        }
    }

    @Test(timeout = 60000)
    public void copyLocalToRemotePreservesDestinationOnlyFiles() throws Exception {
        assertCopyPreservesDestinationOnlyFiles(SyncDirectionObject.COPY_LOCAL_TO_REMOTE);
    }

    @Test(timeout = 60000)
    public void copyRemoteToLocalPreservesDestinationOnlyFiles() throws Exception {
        assertCopyPreservesDestinationOnlyFiles(SyncDirectionObject.COPY_REMOTE_TO_LOCAL);
    }

    private void assertCopyPreservesDestinationOnlyFiles(int direction) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Rclone rclone = new Rclone(context);
        File root = File.createTempFile("rclone-copy-", "", context.getCacheDir());
        assertTrue(root.delete());
        assertTrue(root.mkdir());
        File first = new File(root, "first");
        File second = new File(root, "second");
        try {
            assertTrue(first.mkdir());
            assertTrue(second.mkdir());
            boolean localToRemote = direction == SyncDirectionObject.COPY_LOCAL_TO_REMOTE;
            File localPath = localToRemote ? first : second;
            File remotePath = localToRemote ? second : first;
            File source = localToRemote ? localPath : remotePath;
            File destination = localToRemote ? remotePath : localPath;
            writeText(new File(source, "source-only.txt"), "from source");
            writeText(new File(source, "shared.txt"), "updated source");
            writeText(new File(destination, "destination-only.txt"), "keep me");
            writeText(new File(destination, "shared.txt"), "old destination");

            runTransfer(rclone, first, second, direction, true);

            File copiedSourceOnly = new File(destination, "source-only.txt");
            File copiedShared = new File(destination, "shared.txt");
            File destinationOnly = new File(destination, "destination-only.txt");
            assertTrue("Copy did not create source-only.txt", copiedSourceOnly.isFile());
            assertEquals("from source", readText(copiedSourceOnly));
            assertEquals("updated source", readText(copiedShared));
            assertTrue(
                    "Copy deleted a destination-only file",
                    destinationOnly.isFile());
            assertEquals("keep me", readText(destinationOnly));
        } finally {
            deleteRecursively(root);
        }
    }

    private void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    private void runTransfer(Rclone rclone, File first, File second, int direction,
            boolean expectedSuccess) throws Exception {
        boolean localToRemote = direction == SyncDirectionObject.COPY_LOCAL_TO_REMOTE;
        File localPath = localToRemote ? first : second;
        File remotePath = localToRemote ? second : first;
        // The on-the-fly local backend does not need a stored remote or credentials.
        RemoteItem localBackend = new RemoteItem(":local", "unknown");
        Process process = rclone.sync(localBackend, localPath.getAbsolutePath(),
                remotePath.getAbsolutePath(), direction, false, new ArrayList<>(), false);
        assertNotNull(process);
        try (BufferedReader log = new BufferedReader(new InputStreamReader(process.getErrorStream(),
                StandardCharsets.UTF_8))) {
            StringBuilder diagnostics = new StringBuilder();
            String line;
            while ((line = log.readLine()) != null) {
                diagnostics.append(line).append('\n');
            }
            int exitCode = process.waitFor();
            if (expectedSuccess) {
                assertEquals(diagnostics.toString(), 0, exitCode);
            } else {
                assertNotEquals(diagnostics.toString(), 0, exitCode);
            }
        } finally {
            process.destroy();
        }
    }

    private void writeText(File file, String content) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private String readText(File file) throws Exception {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            return reader.readLine();
        }
    }

    private void sync(Rclone rclone, File source, File destination, boolean expectedSuccess)
            throws Exception {
        // The on-the-fly local backend does not need a stored remote or credentials.
        RemoteItem localBackend = new RemoteItem(":local", "unknown");
        Process process = rclone.sync(localBackend, source.getAbsolutePath(),
                destination.getAbsolutePath(), SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                false, new ArrayList<>(), false);
        assertNotNull(process);
        try (BufferedReader log = new BufferedReader(new InputStreamReader(process.getErrorStream(),
                StandardCharsets.UTF_8))) {
            StringBuilder diagnostics = new StringBuilder();
            String line;
            while ((line = log.readLine()) != null) {
                diagnostics.append(line).append('\n');
            }
            int exitCode = process.waitFor();
            if (expectedSuccess) {
                assertEquals(diagnostics.toString(), 0, exitCode);
            } else {
                assertNotEquals(diagnostics.toString(), 0, exitCode);
            }
        } finally {
            process.destroy();
        }
    }
}
