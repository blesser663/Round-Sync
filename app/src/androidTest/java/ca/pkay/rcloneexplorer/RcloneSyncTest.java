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
