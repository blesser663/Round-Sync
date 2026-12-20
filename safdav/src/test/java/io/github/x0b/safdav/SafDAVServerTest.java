package io.github.x0b.safdav;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import fi.iki.elonen.NanoHTTPD;
import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemAccess;
import io.github.x0b.safdav.file.ItemExistsException;
import io.github.x0b.safdav.file.ItemNotFoundException;
import io.github.x0b.safdav.file.SafConstants;
import io.github.x0b.safdav.file.SafItem;
import io.github.x0b.safdav.saf.FixtureDcaItemAccess;
import io.github.x0b.safdav.saf.FixtureSafItemAccess;
import io.github.x0b.safdav.saf.ProviderPaths;
import io.github.x0b.safdav.saf.SafFastItem;
import io.github.x0b.safdav.xml.XmlResponseSerialization;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class SafDAVServerTest {

    private Context context;
    private FakeItemAccess itemAccess;
    private FakeProviderPaths paths;
    private SafDAVServer server;

    private static String pathOf(Uri uri) {
        return uri.getPath();
    }

    private static String nameOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static byte[] readAll(InputStream stream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[256];
        int read;
        while ((read = stream.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static final class FakeProviderPaths extends ProviderPaths {
        FakeProviderPaths(Context context) {
            super(context);
        }

        @Override
        public Uri getUriByMappedPath(String requestUri) {
            if (requestUri == null || requestUri.isEmpty() || requestUri.charAt(0) != '/') {
                throw new IllegalArgumentException("Not a mapped path: " + requestUri);
            }
            return Uri.parse("content://fixture" + requestUri);
        }
    }

    private static final class TreeProviderPaths extends ProviderPaths {
        TreeProviderPaths(Context context) {
            super(context);
        }

        @Override
        public Uri getUriByMappedPath(String requestUri) {
            if (requestUri == null || requestUri.isEmpty() || requestUri.charAt(0) != '/') {
                throw new IllegalArgumentException("Not a mapped path: " + requestUri);
            }
            return Uri.parse("content://com.android.externalstorage.documents/tree/primary:"
                    + requestUri);
        }
    }

    private static final class FakeItemAccess implements ItemAccess<SafItem> {
        final Map<String, byte[]> files = new HashMap<>();
        final Set<String> directories = new HashSet<>();
        RuntimeException moveFailure;
        RuntimeException deleteFailure;
        RuntimeException createFailure;
        boolean createThrowsAfterSideEffect;
        boolean createReturnsNullAfterSideEffect;
        boolean createAutoRenames;
        String createConcurrentContent;
        RuntimeException createDirectoryFailure;
        RuntimeException writeFailure;
        RuntimeException readFileFailure;
        int partialWriteBytes = -1;
        String failMoveSourcePath;
        int moveCalls;
        int failMoveOnCall = -1;
        int throwAfterMoveOnCall = -1;
        int deleteCalls;
        int failDeleteOnCall = -1;
        Predicate<String> deleteReportsSuccessWithoutRemovingPredicate;
        Runnable afterMoveAction;
        int afterMoveOnCall = -1;
        Predicate<String> unknownMetaPathPredicate;
        Predicate<String> nullMetaPathPredicate;
        boolean moveCalled;
        boolean moveActuallyUpdates = true;
        String moveStoredContentOverride;
        String moveStoredContentOverrideSourcePath;

        void addFile(String path, String content) {
            files.put(path, content.getBytes(StandardCharsets.UTF_8));
        }

        void addDirectory(String path) {
            directories.add(path);
        }

        @Override
        public List<? extends SafItem> list(Uri uri) {
            return new ArrayList<>();
        }

        @Override
        public InputStream readFile(SafItem documentUri) {
            if (readFileFailure != null) {
                throw readFileFailure;
            }
            byte[] content = files.get(pathOf(documentUri.getUri()));
            if (content == null) {
                throw new ItemNotFoundException();
            }
            return new ByteArrayInputStream(content);
        }

        @Override
        public SafItem readMeta(Uri uri) {
            String path = pathOf(uri);
            if (nullMetaPathPredicate != null && nullMetaPathPredicate.test(path)) {
                return null;
            }
            if (unknownMetaPathPredicate != null && unknownMetaPathPredicate.test(path)) {
                throw new FileAccessError("transient metadata lookup failure");
            }
            if (directories.contains(path)) {
                return new SafFastItem(uri, nameOf(path), "inode/directory", 0L, 0L, true);
            }
            byte[] content = files.get(path);
            if (content == null) {
                throw new ItemNotFoundException();
            }
            return new SafFastItem(uri, nameOf(path), "text/plain", 0L, content.length, false);
        }

        @Override
        public void writeFile(Uri documentUri, InputStream stream, long len) {
            String path = pathOf(documentUri);
            if (!files.containsKey(path)) {
                throw new ItemNotFoundException();
            }
            if (writeFailure != null) {
                if (partialWriteBytes >= 0) {
                    try {
                        byte[] all = readAll(stream);
                        files.put(path, Arrays.copyOf(all,
                                Math.min(partialWriteBytes, all.length)));
                    } catch (IOException e) {
                        throw new FileAccessError(e);
                    }
                }
                throw writeFailure;
            }
            try {
                files.put(path, readAll(stream));
            } catch (IOException e) {
                throw new FileAccessError(e);
            }
        }

        @Override
        public SafItem createFile(Uri uri, String name, String mimeType, InputStream content, long len) {
            if (createFailure != null) {
                throw createFailure;
            }
            String path = pathOf(uri);
            if (createConcurrentContent != null) {
                files.put(path, createConcurrentContent.getBytes(StandardCharsets.UTF_8));
                if (createThrowsAfterSideEffect) {
                    throw new FileAccessError("create failed after writing");
                }
                if (createReturnsNullAfterSideEffect) {
                    return null;
                }
            }
            String actualPath = path;
            String actualName = name;
            Uri actualUri = uri;
            if (createConcurrentContent == null
                    && (createAutoRenames || files.containsKey(path)
                    || directories.contains(path))) {
                int suffix = 1;
                while (files.containsKey(path + " (" + suffix + ")")
                        || directories.contains(path + " (" + suffix + ")")) {
                    suffix++;
                }
                actualPath = path + " (" + suffix + ")";
                actualName = name + " (" + suffix + ")";
                actualUri = uri.buildUpon().path(actualPath).build();
            }
            try {
                if (createConcurrentContent == null) {
                    files.put(actualPath, readAll(content));
                }
            } catch (IOException e) {
                throw new FileAccessError(e);
            }
            if (createThrowsAfterSideEffect) {
                throw new FileAccessError("create failed after writing");
            }
            if (createReturnsNullAfterSideEffect) {
                return null;
            }
            return new SafFastItem(actualUri, actualName, "text/plain", 0L,
                    files.get(actualPath).length, false);
        }

        @Override
        public void createDirectory(Uri uri) {
            if (createDirectoryFailure != null) {
                throw createDirectoryFailure;
            }
            String path = pathOf(uri);
            if (files.containsKey(path) || directories.contains(path)) {
                throw new ItemExistsException();
            }
            directories.add(path);
        }

        @Override
        public void deleteItem(Uri uri) {
            deleteCalls++;
            if (deleteFailure != null || deleteCalls == failDeleteOnCall) {
                throw deleteFailure != null ? deleteFailure : new FileAccessError();
            }
            String path = pathOf(uri);
            if (deleteReportsSuccessWithoutRemovingPredicate != null
                    && deleteReportsSuccessWithoutRemovingPredicate.test(path)) {
                return;
            }
            if (files.remove(path) == null && !directories.remove(path)) {
                throw new ItemNotFoundException();
            }
        }

        @Override
        public void copyItem(Uri srcUri, Uri dstUri) {
            byte[] content = files.get(pathOf(srcUri));
            if (content == null) {
                throw new ItemNotFoundException();
            }
            files.put(pathOf(dstUri), content);
        }

        @Override
        public void moveItem(Uri item, Uri target) {
            moveCalled = true;
            moveCalls++;
            if (moveCalls == failMoveOnCall
                    || (moveFailure != null
                    && (failMoveSourcePath == null || failMoveSourcePath.equals(pathOf(item))))) {
                throw moveFailure != null ? moveFailure : new FileAccessError();
            }
            if (!moveActuallyUpdates) {
                return;
            }
            String sourcePath = pathOf(item);
            String targetPath = pathOf(target);
            byte[] content = files.remove(sourcePath);
            if (content == null) {
                throw new ItemNotFoundException();
            }
            if (moveStoredContentOverride != null
                    && (moveStoredContentOverrideSourcePath == null
                    || moveStoredContentOverrideSourcePath.equals(sourcePath))) {
                content = moveStoredContentOverride.getBytes(StandardCharsets.UTF_8);
            }
            files.put(targetPath, content);
            if (afterMoveAction != null
                    && (afterMoveOnCall < 0 || moveCalls == afterMoveOnCall)) {
                afterMoveAction.run();
            }
            if (moveCalls == throwAfterMoveOnCall) {
                throw new FileAccessError("move failed after completion");
            }
        }

        @Override
        public void renameItem(Uri item, Uri target) {
            moveItem(item, target);
        }
    }

    private static final class FakeSession implements NanoHTTPD.IHTTPSession {
        final NanoHTTPD.Method method;
        final String uri;
        final Map<String, String> headers = new HashMap<>();
        final InputStream input;
        byte[] responseBody;

        FakeSession(NanoHTTPD.Method method, String uri, InputStream input) {
            this.method = method;
            this.uri = uri;
            this.input = input;
        }

        @Override
        public void execute() {
        }

        @Override
        public NanoHTTPD.CookieHandler getCookies() {
            return null;
        }

        @Override
        public Map<String, String> getHeaders() {
            return headers;
        }

        @Override
        public InputStream getInputStream() {
            return input;
        }

        @Override
        public NanoHTTPD.Method getMethod() {
            return method;
        }

        @Override
        public Map<String, String> getParms() {
            return new HashMap<>();
        }

        @Override
        public Map<String, List<String>> getParameters() {
            return new HashMap<>();
        }

        @Override
        public String getQueryParameterString() {
            return null;
        }

        @Override
        public String getUri() {
            return uri;
        }

        @Override
        public void parseBody(Map<String, String> files) {
        }

        @Override
        public String getRemoteIpAddress() {
            return "127.0.0.1";
        }

        @Override
        public String getRemoteHostName() {
            return "localhost";
        }
    }

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        itemAccess = new FakeItemAccess();
        paths = new FakeProviderPaths(context);
        server = new SafDAVServer(0, itemAccess, paths, new XmlResponseSerialization());
    }

    private static int status(NanoHTTPD.Response response) {
        assertNotNull(response);
        return response.getStatus().getRequestStatus();
    }

    private static void assertNoTemporaryFiles(FakeItemAccess access) {
        for (String path : access.files.keySet()) {
            assertFalse("Unexpected temporary file " + path,
                    path.contains(".safdav-"));
        }
        for (String path : access.directories) {
            assertFalse("Unexpected temporary directory " + path,
                    path.contains(".safdav-"));
        }
    }

    private static String responseBody(NanoHTTPD.Response response) throws IOException {
        InputStream data = response.getData();
        assertNotNull(data);
        return new String(readAll(data), StandardCharsets.UTF_8);
    }

    private static Map.Entry<String, byte[]> entryContaining(FakeItemAccess access,
                                                             String fragment) {
        for (Map.Entry<String, byte[]> entry : access.files.entrySet()) {
            if (entry.getKey().contains(fragment)) {
                return entry;
            }
        }
        return null;
    }

    private FakeSession moveSession(String source, String destination) {
        FakeSession session = new FakeSession(NanoHTTPD.Method.MOVE, source,
                new ByteArrayInputStream(new byte[0]));
        session.headers.put("destination", SafConstants.SAF_REMOTE_URL + destination.substring(1));
        session.headers.put("overwrite", "T");
        return session;
    }

    @Test
    public void moveSuccessNewDestinationReturnsCreated() {
        itemAccess.addFile("/src.txt", "payload");

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(201, status(response));
        assertTrue(itemAccess.moveCalled);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertFalse(itemAccess.files.containsKey("/src.txt"));
    }

    @Test
    public void moveOverwriteExistingDestinationReturnsNoContent() {
        itemAccess.addFile("/src.txt", "new");
        itemAccess.addFile("/dst.txt", "old");

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(204, status(response));
        assertArrayEquals("new".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
    }

    @Test
    public void moveFailureDoesNotReturnSuccess() {
        itemAccess.addFile("/src.txt", "payload");
        itemAccess.moveFailure = new FileAccessError();

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        assertTrue(itemAccess.files.containsKey("/src.txt"));
        assertFalse(itemAccess.files.containsKey("/dst.txt"));
    }

    @Test
    public void moveItemNotFoundReturnsNotFound() {
        itemAccess.moveFailure = new ItemNotFoundException();

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(404, status(response));
    }

    @Test
    public void moveNoOverwriteExistingReturnsPreconditionFailed() {
        itemAccess.addFile("/src.txt", "new");
        itemAccess.addFile("/dst.txt", "old");
        FakeSession session = moveSession("/src.txt", "/dst.txt");
        session.headers.put("overwrite", "F");

        NanoHTTPD.Response response = server.onMove(session);

        assertEquals(412, status(response));
        assertFalse(itemAccess.moveCalled);
        assertArrayEquals("old".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
    }

    @Test
    public void moveThatDoesNotCreateDestinationReturnsError() {
        itemAccess.addFile("/src.txt", "payload");
        itemAccess.moveActuallyUpdates = false;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
    }

    @Test
    public void moveMissingDestinationHeaderReturnsBadRequest() {
        itemAccess.addFile("/src.txt", "payload");
        FakeSession session = new FakeSession(NanoHTTPD.Method.MOVE, "/src.txt",
                new ByteArrayInputStream(new byte[0]));

        NanoHTTPD.Response response = server.onMove(session);

        assertEquals(400, status(response));
        assertFalse(itemAccess.moveCalled);
    }

    @Test
    public void putWriteFailureReturnsInternalErrorAndKeepsOldContent() {
        itemAccess.addFile("/file.txt", "old");
        itemAccess.writeFailure = new FileAccessError();
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("new".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "3");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertArrayEquals("old".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
    }

    @Test
    public void putCreateFailureReturnsInternalError() {
        itemAccess.createFailure = new FileAccessError();
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/new.txt",
                new ByteArrayInputStream("new".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "3");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertFalse(itemAccess.files.containsKey("/new.txt"));
    }

    @Test
    public void deleteFailureReturnsInternalError() {
        itemAccess.addFile("/file.txt", "payload");
        itemAccess.deleteFailure = new FileAccessError();

        NanoHTTPD.Response response = server.onDelete(
                new FakeSession(NanoHTTPD.Method.DELETE, "/file.txt",
                        new ByteArrayInputStream(new byte[0])));

        assertEquals(500, status(response));
        assertTrue(itemAccess.files.containsKey("/file.txt"));
        assertEquals(1, itemAccess.deleteCalls);
    }

    @Test
    public void deleteReportsSuccessWithoutRemovingFileReturnsErrorWithoutRetry() throws Exception {
        itemAccess.addFile("/kept.txt", "original");
        itemAccess.deleteReportsSuccessWithoutRemovingPredicate =
                path -> path.endsWith("kept.txt");

        NanoHTTPD.Response response = server.onDelete(
                new FakeSession(NanoHTTPD.Method.DELETE, "/kept.txt",
                        new ByteArrayInputStream(new byte[0])));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("still exists"));
        assertTrue(itemAccess.files.containsKey("/kept.txt"));
        assertEquals(1, itemAccess.deleteCalls);
    }

    @Test
    public void deleteInconclusiveVerificationDoesNotReportSuccess() throws Exception {
        itemAccess.addFile("/file.txt", "payload");
        itemAccess.unknownMetaPathPredicate = path -> path.equals("/file.txt");

        NanoHTTPD.Response response = server.onDelete(
                new FakeSession(NanoHTTPD.Method.DELETE, "/file.txt",
                        new ByteArrayInputStream(new byte[0])));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not confirm deletion"));
        assertFalse(itemAccess.files.containsKey("/file.txt"));
        assertEquals(1, itemAccess.deleteCalls);
    }

    @Test
    public void deleteVerifiedAbsentReturnsNoContent() {
        itemAccess.addFile("/removed.txt", "payload");

        NanoHTTPD.Response response = server.onDelete(
                new FakeSession(NanoHTTPD.Method.DELETE, "/removed.txt",
                        new ByteArrayInputStream(new byte[0])));

        assertEquals(204, status(response));
        assertFalse(itemAccess.files.containsKey("/removed.txt"));
        assertEquals(1, itemAccess.deleteCalls);
    }

    @Test
    public void mkcolFailureReturnsInternalError() {
        itemAccess.createDirectoryFailure = new FileAccessError();

        NanoHTTPD.Response response = server.onMkCol(
                new FakeSession(NanoHTTPD.Method.MKCOL, "/dir",
                        new ByteArrayInputStream(new byte[0])));

        assertEquals(500, status(response));
        assertFalse(itemAccess.directories.contains("/dir"));
    }

    @Test
    public void getReadFailureReturnsInternalError() {
        itemAccess.addFile("/file.txt", "payload");
        itemAccess.readFileFailure = new FileAccessError();

        NanoHTTPD.Response response = server.onGet(
                new FakeSession(NanoHTTPD.Method.GET, "/file.txt",
                        new ByteArrayInputStream(new byte[0])));

        assertEquals(500, status(response));
    }

    @Test
    public void copyReturnsNotImplementedResponse() {
        FakeSession session = new FakeSession(NanoHTTPD.Method.COPY, "/src.txt",
                new ByteArrayInputStream(new byte[0]));
        session.headers.put("destination", SafConstants.SAF_REMOTE_URL + "dst.txt");

        NanoHTTPD.Response response = server.onCopy(session);

        assertEquals(501, status(response));
    }

    @Test
    public void putExistingPartialWriteFailurePreservesOldContent() {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.writeFailure = new FileAccessError();
        itemAccess.partialWriteBytes = 3;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingOverwriteReplacesContentAndCleansTemporaryFiles() {
        itemAccess.addFile("/file.txt", "original");
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("new-body".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "8");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(201, status(response));
        assertArrayEquals("new-body".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingZeroByteBodyReplacesContent() {
        itemAccess.addFile("/file.txt", "original");
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream(new byte[0]));
        session.headers.put("content-length", "0");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(201, status(response));
        assertEquals(0, itemAccess.files.get("/file.txt").length);
        assertEquals(1, itemAccess.files.size());
    }

    @Test
    public void moveOverwriteFailureAfterBackupRestoresOldDestination() {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");
        itemAccess.moveFailure = new FileAccessError();
        itemAccess.failMoveSourcePath = "/src.txt";

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        assertArrayEquals("old-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertEquals(2, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void moveOverwriteSuccessCleansTemporaryBackup() {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(204, status(response));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertFalse(itemAccess.files.containsKey("/src.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingReplaceRenameFailureRestoresOldContent() {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failMoveOnCall = 2;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingBackupDeleteFailureRestoresOldContent() {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failDeleteOnCall = 1;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingBackupRenameFailureKeepsDestination() {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failMoveOnCall = 1;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putNestedExistingReplacesContentWithoutTemporaryFiles() {
        itemAccess.addFile("/dir/sub/file.txt", "original");
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                "/dir/sub/file.txt",
                new ByteArrayInputStream("new-body".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "8");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(201, status(response));
        assertArrayEquals("new-body".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dir/sub/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putNewZeroByteFileCreatesEmptyFile() {
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/empty.txt",
                new ByteArrayInputStream(new byte[0]));
        session.headers.put("content-length", "0");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(201, status(response));
        assertTrue(itemAccess.files.containsKey("/empty.txt"));
        assertEquals(0, itemAccess.files.get("/empty.txt").length);
    }

    @Test
    public void moveOverwriteSourceMissingReturnsNotFoundAndPreservesDestination() {
        itemAccess.addFile("/dst.txt", "old-content");

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(404, status(response));
        assertArrayEquals("old-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void moveOverwriteDeleteBackupFailureRestoresDestinationAndSource() {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");
        itemAccess.failDeleteOnCall = 1;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        assertArrayEquals("old-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertEquals(2, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void moveSamePathExistingIsNoOp() {
        itemAccess.addFile("/file.txt", "payload");

        NanoHTTPD.Response response = server.onMove(moveSession("/file.txt", "/file.txt"));

        assertEquals(204, status(response));
        assertFalse(itemAccess.moveCalled);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
    }

    @Test
    public void putExistingPartialWriteThroughRealSafFileAccessPreservesOldContent()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            realAccess.failWritesAfter(3);
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(500, status(response));
            assertEquals("original", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void putExistingOverwriteThroughRealSafFileAccessReplacesNestedFile()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt",
                    new ByteArrayInputStream("new-body".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "8");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(201, status(response));
            assertEquals("new-body", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void putExistingRenameFailureThroughRealSafFileAccessRestoresOldContent()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            realAccess.failRenameOnAttempt(2);
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(500, status(response));
            assertEquals("original", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void moveOverwriteRenameFailureThroughRealSafFileAccessRestoresOldDestination()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("src.txt", "new-content");
            realAccess.putFixtureFile("dst.txt", "old-content");
            realAccess.failRenameOnAttempt(2);
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());

            NanoHTTPD.Response response = realServer.onMove(
                    moveSession("/src.txt", "/dst.txt"));

            assertEquals(500, status(response));
            assertEquals("old-content", realAccess.readFixtureFile("dst.txt"));
            assertEquals("new-content", realAccess.readFixtureFile("src.txt"));
            assertFalse(realAccess.hasTemporaryEntries("."));
        }
    }

    @Test
    public void putExistingDirectoryReturnsMethodNotAllowedAndPreservesChildren() {
        itemAccess.addDirectory("/folder");
        itemAccess.addFile("/folder/child.txt", "keep-child");
        itemAccess.addFile("/folder/nested/grand.txt", "keep-grand");
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/folder",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(405, status(response));
        assertTrue(itemAccess.directories.contains("/folder"));
        assertArrayEquals("keep-child".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/folder/child.txt"));
        assertArrayEquals("keep-grand".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/folder/nested/grand.txt"));
        assertEquals(2, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void moveOverwriteExistingDirectoryReturnsConflictAndPreservesChildren() {
        itemAccess.addDirectory("/dst");
        itemAccess.addFile("/dst/child.txt", "keep-child");
        itemAccess.addFile("/dst/nested/grand.txt", "keep-grand");
        itemAccess.addFile("/src.txt", "new-content");

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst"));

        assertEquals(409, status(response));
        assertFalse(itemAccess.moveCalled);
        assertTrue(itemAccess.directories.contains("/dst"));
        assertArrayEquals("keep-child".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst/child.txt"));
        assertArrayEquals("keep-grand".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst/nested/grand.txt"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertEquals(3, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void moveDirectoryOntoExistingFileReturnsConflictAndPreservesBoth() {
        itemAccess.addDirectory("/srcdir");
        itemAccess.addFile("/srcdir/child.txt", "source-child");
        itemAccess.addFile("/dst.txt", "old-destination");

        NanoHTTPD.Response response = server.onMove(moveSession("/srcdir", "/dst.txt"));

        assertEquals(409, status(response));
        assertFalse(itemAccess.moveCalled);
        assertTrue(itemAccess.directories.contains("/srcdir"));
        assertArrayEquals("source-child".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/srcdir/child.txt"));
        assertArrayEquals("old-destination".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertEquals(2, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingDirectoryThroughRealSafFileAccessPreservesChildren() throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("folder/child.txt", "keep-child");
            realAccess.putFixtureFile("folder/nested/grand.txt", "keep-grand");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/folder",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(405, status(response));
            assertEquals("keep-child", realAccess.readFixtureFile("folder/child.txt"));
            assertEquals("keep-grand", realAccess.readFixtureFile("folder/nested/grand.txt"));
            assertFalse(realAccess.hasTemporaryEntries("."));
            assertFalse(realAccess.hasTemporaryEntries("folder"));
        }
    }

    @Test
    public void moveOverwriteExistingDirectoryThroughRealSafFileAccessPreservesChildren()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("folder/child.txt", "keep-child");
            realAccess.putFixtureFile("src.txt", "new-content");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());

            NanoHTTPD.Response response = realServer.onMove(
                    moveSession("/src.txt", "/folder"));

            assertEquals(409, status(response));
            assertEquals("keep-child", realAccess.readFixtureFile("folder/child.txt"));
            assertEquals("new-content", realAccess.readFixtureFile("src.txt"));
            assertFalse(realAccess.hasTemporaryEntries("."));
            assertFalse(realAccess.hasTemporaryEntries("folder"));
        }
    }

    @Test
    public void moveOverwriteContentVerificationFailureRestoresOldDestination() {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");
        itemAccess.moveStoredContentOverride = "";
        itemAccess.moveStoredContentOverrideSourcePath = "/src.txt";

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        assertArrayEquals("old-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingSilentDiscardThroughRealSafFileAccessPreservesOldContent()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            realAccess.discardWrites();
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(500, status(response));
            assertEquals("original", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void putExistingTruncatedPersistedDataThroughRealSafFileAccessPreservesOldContent()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            realAccess.truncatePersistedWrites(4);
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(500, status(response));
            assertEquals("original", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void putExistingFinalVerificationFailureThroughRealSafFileAccessRestoresOldContent()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            realAccess.truncateOnRenameToName("file.txt", 3);
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(500, status(response));
            assertEquals("original", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void putExistingZeroByteThroughRealSafFileAccessReplacesContent() throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt", new ByteArrayInputStream(new byte[0]));
            session.headers.put("content-length", "0");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(201, status(response));
            assertEquals("", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void putExistingIncorrectMetadataThroughRealSafFileAccessReplacesContent()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("dir/sub/file.txt", "original");
            realAccess.setReportedLength(9999L);
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/sub/file.txt",
                    new ByteArrayInputStream("new-body".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "8");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(201, status(response));
            assertEquals("new-body", realAccess.readFixtureFile("dir/sub/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir/sub"));
        }
    }

    @Test
    public void putNewSilentDiscardThroughRealSafFileAccessLeavesNoDestination()
            throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.discardWrites();
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/new.txt",
                    new ByteArrayInputStream("new-body".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "8");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(500, status(response));
            assertFalse(realAccess.fixtureFileExists("new.txt"));
            assertFalse(realAccess.hasTemporaryEntries("."));
            assertFalse(realAccess.hasTemporaryEntries(""));
        }
    }

    @Test
    public void moveOverwriteThroughRealSafFileAccessReplacesDestination() throws Exception {
        try (FixtureSafItemAccess realAccess = new FixtureSafItemAccess(context)) {
            realAccess.putFixtureFile("src.txt", "new-content");
            realAccess.putFixtureFile("dst.txt", "old-content");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());

            NanoHTTPD.Response response = realServer.onMove(
                    moveSession("/src.txt", "/dst.txt"));

            assertEquals(204, status(response));
            assertEquals("new-content", realAccess.readFixtureFile("dst.txt"));
            assertFalse(realAccess.hasTemporaryEntries("."));
        }
    }

    @Test
    public void moveNewDestinationTruncationRestoresSourceAndRemovesDestination() {
        itemAccess.addFile("/src.txt", "payload");
        itemAccess.moveStoredContentOverride = "";
        itemAccess.moveStoredContentOverrideSourcePath = "/src.txt";

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertFalse(itemAccess.files.containsKey("/dst.txt"));
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingBackupPresenceUnknownPreservesBothAndReportsBackupLocation()
            throws Exception {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.unknownMetaPathPredicate =
                path -> path.contains(".safdav-backup-") && itemAccess.deleteCalls >= 1;

        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not determine whether previous destination backup exists at"));
        assertTrue(body, body.contains("current destination preserved at"));
        assertTrue(body, body.contains(".safdav-backup-"));
        assertArrayEquals("replacement".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-backup-");
        assertNotNull(backup);
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8), backup.getValue());
    }

    @Test
    public void putExistingNullBackupMetaIsTreatedAsUnknownAndPreservesBoth() throws Exception {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.nullMetaPathPredicate =
                path -> path.contains(".safdav-backup-") && itemAccess.deleteCalls >= 1;

        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not determine whether previous destination backup exists at"));
        assertArrayEquals("replacement".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-backup-");
        assertNotNull(backup);
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8), backup.getValue());
    }

    @Test
    public void moveNewDestinationSourcePresenceUnknownPreservesDestinationAndReportsBackup()
            throws Exception {
        itemAccess.addFile("/src.txt", "payload");
        itemAccess.throwAfterMoveOnCall = 1;
        itemAccess.unknownMetaPathPredicate =
                path -> path.equals("/src.txt") && itemAccess.moveCalls >= 1;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains(
                "Could not determine state of moved source at content://fixture/src.txt"));
        assertTrue(body, body.contains("current destination preserved at content://fixture/dst.txt"));
        assertTrue(body, body.contains("Source backup remains at"));
        assertTrue(body, body.contains(".safdav-source-"));
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-source-");
        assertNotNull(backup);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8), backup.getValue());
    }

    @Test
    public void putExistingRestoreFailureReportsRetainedBackupAndStaging() throws Exception {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.failMoveOnCall = 4;

        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not restore previous destination"));
        assertTrue(body, body.contains(".safdav-backup-"));
        assertTrue(body, body.contains(".safdav-put-"));
        assertFalse(itemAccess.files.containsKey("/file.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-backup-");
        assertNotNull(backup);
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8), backup.getValue());
        Map.Entry<String, byte[]> staging = entryContaining(itemAccess, ".safdav-put-");
        assertNotNull(staging);
        assertArrayEquals("replacement".getBytes(StandardCharsets.UTF_8), staging.getValue());
    }

    @Test
    public void moveOverwriteRestoreFailureReportsBackupSourceAndRollbackLocations()
            throws Exception {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.failMoveOnCall = 4;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not restore previous destination"));
        assertTrue(body, body.contains(".safdav-backup-"));
        assertTrue(body, body.contains(".safdav-source-"));
        assertTrue(body, body.contains(".safdav-rollback-"));
        assertTrue(body, body.contains("Source backup remains at"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertFalse(itemAccess.files.containsKey("/dst.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-backup-");
        assertNotNull(backup);
        assertArrayEquals("old-content".getBytes(StandardCharsets.UTF_8), backup.getValue());
        Map.Entry<String, byte[]> sourceBackup = entryContaining(itemAccess, ".safdav-source-");
        assertNotNull(sourceBackup);
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                sourceBackup.getValue());
        Map.Entry<String, byte[]> preserve = entryContaining(itemAccess, ".safdav-rollback-");
        assertNotNull(preserve);
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8), preserve.getValue());
    }

    @Test
    public void putExistingVacateRenameThrowsAfterSideEffectStillRestoresOriginal()
            throws Exception {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.throwAfterMoveOnCall = 3;

        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingRestoreVerificationFailureAfterRenameReportsFreshState()
            throws Exception {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.afterMoveOnCall = 4;
        itemAccess.afterMoveAction = () -> itemAccess.files.put("/file.txt",
                "truncated".getBytes(StandardCharsets.UTF_8));

        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not restore previous destination"));
        assertTrue(body, body.contains("previous destination backup is missing at"));
        assertFalse(body, body.contains("previous destination backup remains at"));
        assertTrue(body, body.contains(
                "destination content remains at content://fixture/file.txt"));
        assertTrue(body, body.contains("replacement content remains at"));
        assertArrayEquals("truncated".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-backup-");
        assertTrue(backup == null);
        Map.Entry<String, byte[]> staging = entryContaining(itemAccess, ".safdav-put-");
        assertNotNull(staging);
        assertArrayEquals("replacement".getBytes(StandardCharsets.UTF_8), staging.getValue());
    }

    @Test
    public void putExistingRestoreRenameThrowsAfterSideEffectStillRestoresOriginal()
            throws Exception {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.throwAfterMoveOnCall = 4;

        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
        assertNoTemporaryFiles(itemAccess);
    }

    @Test
    public void putExistingThroughProductionDcaReplacesAndCleansBackup() throws Exception {
        try (FixtureDcaItemAccess realAccess = new FixtureDcaItemAccess(context)) {
            realAccess.putFixtureFile("dir/file.txt", "original");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/file.txt",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(201, status(response));
            assertEquals("replacement", realAccess.readFixtureFile("dir/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir"));
        }
    }

    @Test
    public void putExistingCorruptedRenameThroughProductionDcaRestoresOriginal() throws Exception {
        try (FixtureDcaItemAccess realAccess = new FixtureDcaItemAccess(context)) {
            realAccess.putFixtureFile("dir/file.txt", "original");
            realAccess.corruptDestinationAfterRenameToName("file.txt", "truncated");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());
            FakeSession session = new FakeSession(NanoHTTPD.Method.PUT,
                    "/dir/file.txt",
                    new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
            session.headers.put("content-length", "11");
            session.headers.put("content-type", "text/plain");

            NanoHTTPD.Response response = realServer.onPut(session);

            assertEquals(500, status(response));
            assertEquals("original", realAccess.readFixtureFile("dir/file.txt"));
            assertFalse(realAccess.hasTemporaryEntries("dir"));
        }
    }

    @Test
    public void moveNewDestinationThroughProductionDcaReplacesDestination() throws Exception {
        try (FixtureDcaItemAccess realAccess = new FixtureDcaItemAccess(context)) {
            realAccess.putFixtureFile("dir/src.txt", "payload");
            realAccess.makeFixtureDirectory("other");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());

            NanoHTTPD.Response response = realServer.onMove(
                    moveSession("/dir/src.txt", "/other/dst.txt"));

            assertEquals(201, status(response));
            assertFalse(realAccess.fixtureFileExists("dir/src.txt"));
            assertEquals("payload", realAccess.readFixtureFile("other/dst.txt"));
            assertFalse(realAccess.hasTemporaryEntries(""));
            assertFalse(realAccess.hasTemporaryEntries("other"));
        }
    }

    @Test
    @Config(sdk = 23)
    public void moveNewDestinationProductionDcaApi23FallbackReplacesDestination() throws Exception {
        try (FixtureDcaItemAccess realAccess = new FixtureDcaItemAccess(context)) {
            realAccess.putFixtureFile("dir/src.txt", "payload");
            realAccess.makeFixtureDirectory("other");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());

            NanoHTTPD.Response response = realServer.onMove(
                    moveSession("/dir/src.txt", "/other/dst.txt"));

            assertEquals(201, status(response));
            assertFalse(realAccess.fixtureFileExists("dir/src.txt"));
            assertEquals("payload", realAccess.readFixtureFile("other/dst.txt"));
            assertFalse(realAccess.hasTemporaryEntries(""));
            assertFalse(realAccess.hasTemporaryEntries("other"));
        }
    }

    @Test
    public void moveNewDestinationCorruptedThroughProductionDcaRestoresSource() throws Exception {
        try (FixtureDcaItemAccess realAccess = new FixtureDcaItemAccess(context)) {
            realAccess.putFixtureFile("dir/src.txt", "payload");
            realAccess.makeFixtureDirectory("other");
            realAccess.corruptDestinationAfterRenameToName("dst.txt", "truncated");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());

            NanoHTTPD.Response response = realServer.onMove(
                    moveSession("/dir/src.txt", "/other/dst.txt"));

            assertEquals(500, status(response));
            assertEquals("payload", realAccess.readFixtureFile("dir/src.txt"));
            assertFalse(realAccess.fixtureFileExists("other/dst.txt"));
            assertFalse(realAccess.hasTemporaryEntries(""));
            assertFalse(realAccess.hasTemporaryEntries("other"));
        }
    }

    @Test
    public void moveOverwriteThroughProductionDcaReplacesDestination() throws Exception {
        try (FixtureDcaItemAccess realAccess = new FixtureDcaItemAccess(context)) {
            realAccess.putFixtureFile("src.txt", "new-content");
            realAccess.putFixtureFile("dst.txt", "old-content");
            SafDAVServer realServer = new SafDAVServer(0, realAccess,
                    new TreeProviderPaths(context), new XmlResponseSerialization());

            NanoHTTPD.Response response = realServer.onMove(
                    moveSession("/src.txt", "/dst.txt"));

            assertEquals(204, status(response));
            assertFalse(realAccess.fixtureFileExists("src.txt"));
            assertEquals("new-content", realAccess.readFixtureFile("dst.txt"));
            assertFalse(realAccess.hasTemporaryEntries(""));
        }
    }

    @Test
    public void putDestinationMetaNullFailsWithoutTreatingAsAbsent() throws Exception {
        itemAccess.addFile("/file.txt", "original");
        itemAccess.nullMetaPathPredicate = path -> path.equals("/file.txt");
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/file.txt",
                new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "11");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains(
                "Could not determine whether destination exists at /file.txt"));
        assertArrayEquals("original".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/file.txt"));
        assertEquals(1, itemAccess.files.size());
    }

    @Test
    public void putNewPartialFileCleanupReportsRetainedLocationWhenDeleteLies()
            throws Exception {
        itemAccess.deleteReportsSuccessWithoutRemovingPredicate =
                path -> path.equals("/partial.txt");
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/partial.txt",
                new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "5");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains(
                "Temporary file remains at content://fixture/partial.txt"));
        assertTrue(body, body.contains("Uploaded content was not fully consumed"));
        assertArrayEquals("abc".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/partial.txt"));
    }

    @Test
    public void moveNewDestinationSourceUnknownAndBackupMissingReportsMissingBackup()
            throws Exception {
        itemAccess.addFile("/src.txt", "payload");
        itemAccess.throwAfterMoveOnCall = 1;
        itemAccess.afterMoveOnCall = 1;
        itemAccess.afterMoveAction = () -> itemAccess.files.keySet()
                .removeIf(path -> path.contains(".safdav-source-"));
        itemAccess.unknownMetaPathPredicate =
                path -> path.equals("/src.txt") && itemAccess.moveCalls >= 1;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains(
                "Could not determine state of moved source at content://fixture/src.txt"));
        assertTrue(body, body.contains("current destination preserved at content://fixture/dst.txt"));
        assertTrue(body, body.contains("Source backup is missing at"));
        assertFalse(body, body.contains("Source backup remains at"));
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        assertFalse(itemAccess.files.containsKey("/src.txt"));
    }

    @Test
    public void moveNewDestinationSourceUnknownAndBackupProbeUnknownReportsUnknownBackup()
            throws Exception {
        itemAccess.addFile("/src.txt", "payload");
        itemAccess.throwAfterMoveOnCall = 1;
        itemAccess.unknownMetaPathPredicate =
                path -> (path.equals("/src.txt") || path.contains(".safdav-source-"))
                        && itemAccess.moveCalls >= 1;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains(
                "Could not determine state of moved source at content://fixture/src.txt"));
        assertTrue(body, body.contains("current destination preserved at content://fixture/dst.txt"));
        assertTrue(body, body.contains("Source backup state is unknown at"));
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/dst.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-source-");
        assertNotNull(backup);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8), backup.getValue());
    }

    @Test
    public void moveNewDestinationSourceBackupCleanupUnknownReportsUnknownBackup()
            throws Exception {
        itemAccess.addFile("/src.txt", "payload");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.unknownMetaPathPredicate =
                path -> path.contains(".safdav-source-") && itemAccess.deleteCalls >= 1;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not confirm cleanup of source backup at"));
        assertTrue(body, body.contains("Source backup state is unknown at"));
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertFalse(itemAccess.files.containsKey("/dst.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-source-");
        assertNotNull(backup);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8), backup.getValue());
    }

    @Test
    public void moveOverwriteRestoreFailureReportsMissingSourceBackupFreshly() throws Exception {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.failMoveOnCall = 4;
        itemAccess.afterMoveOnCall = 3;
        itemAccess.afterMoveAction = () -> itemAccess.files.keySet()
                .removeIf(path -> path.contains(".safdav-source-"));

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not restore previous destination"));
        assertTrue(body, body.contains("Source backup is missing at"));
        assertFalse(body, body.contains("Source backup remains at"));
        assertTrue(body, body.contains(".safdav-backup-"));
        assertTrue(body, body.contains(".safdav-rollback-"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertFalse(itemAccess.files.containsKey("/dst.txt"));
        Map.Entry<String, byte[]> backup = entryContaining(itemAccess, ".safdav-backup-");
        assertNotNull(backup);
        assertArrayEquals("old-content".getBytes(StandardCharsets.UTF_8), backup.getValue());
        Map.Entry<String, byte[]> preserve = entryContaining(itemAccess, ".safdav-rollback-");
        assertNotNull(preserve);
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8), preserve.getValue());
    }

    @Test
    public void moveOverwriteRestoreFailureReportsMissingDestinationBackupFreshly()
            throws Exception {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.afterMoveOnCall = 3;
        itemAccess.afterMoveAction = () -> itemAccess.files.keySet()
                .removeIf(path -> path.contains(".safdav-backup-"));

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not restore previous destination"));
        assertTrue(body, body.contains("previous destination backup is missing at"));
        assertFalse(body, body.contains("previous destination backup remains at"));
        assertTrue(body, body.contains("Source backup remains at"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertFalse(itemAccess.files.containsKey("/dst.txt"));
        Map.Entry<String, byte[]> sourceBackup = entryContaining(itemAccess, ".safdav-source-");
        assertNotNull(sourceBackup);
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                sourceBackup.getValue());
        Map.Entry<String, byte[]> preserve = entryContaining(itemAccess, ".safdav-rollback-");
        assertNotNull(preserve);
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8), preserve.getValue());
    }

    @Test
    public void moveOverwriteRestoreFailureReportsUnknownDestinationBackupFreshly()
            throws Exception {
        itemAccess.addFile("/src.txt", "new-content");
        itemAccess.addFile("/dst.txt", "old-content");
        itemAccess.failDeleteOnCall = 1;
        itemAccess.unknownMetaPathPredicate =
                path -> path.contains(".safdav-backup-") && itemAccess.moveCalls >= 3;

        NanoHTTPD.Response response = server.onMove(moveSession("/src.txt", "/dst.txt"));

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Could not restore previous destination"));
        assertTrue(body, body.contains("previous destination backup state is unknown at"));
        assertFalse(body, body.contains("previous destination backup remains at"));
        assertTrue(body, body.contains("Source backup remains at"));
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/src.txt"));
        assertFalse(itemAccess.files.containsKey("/dst.txt"));
        Map.Entry<String, byte[]> sourceBackup = entryContaining(itemAccess, ".safdav-source-");
        assertNotNull(sourceBackup);
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8),
                sourceBackup.getValue());
        Map.Entry<String, byte[]> preserve = entryContaining(itemAccess, ".safdav-rollback-");
        assertNotNull(preserve);
        assertArrayEquals("new-content".getBytes(StandardCharsets.UTF_8), preserve.getValue());
    }

    @Test
    public void putNewCreateFailureAfterWritePreservesRequestedDestination()
            throws Exception {
        itemAccess.createThrowsAfterSideEffect = true;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/partial.txt",
                new ByteArrayInputStream("payload".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "7");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("create failed after writing"));
        assertFalse(body, body.contains("Temporary file remains at"));
        assertEquals(0, itemAccess.deleteCalls);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/partial.txt"));
    }

    @Test
    public void putNewCreateReturnsNullPreservesRequestedDestination()
            throws Exception {
        itemAccess.createReturnsNullAfterSideEffect = true;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/partial.txt",
                new ByteArrayInputStream("payload".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "7");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Created file is unavailable"));
        assertFalse(body, body.contains("Temporary file remains at"));
        assertEquals(0, itemAccess.deleteCalls);
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/partial.txt"));
    }

    @Test
    public void putNewCreateFailurePreservesConcurrentExistingDestination()
            throws Exception {
        itemAccess.createConcurrentContent = "other-writer";
        itemAccess.createReturnsNullAfterSideEffect = true;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/partial.txt",
                new ByteArrayInputStream("payload".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "7");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Created file is unavailable"));
        assertEquals(0, itemAccess.deleteCalls);
        assertArrayEquals("other-writer".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/partial.txt"));
    }

    @Test
    public void putNewCreateThrowsPreservesConcurrentExistingDestination()
            throws Exception {
        itemAccess.createConcurrentContent = "other-writer";
        itemAccess.createThrowsAfterSideEffect = true;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/partial.txt",
                new ByteArrayInputStream("payload".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "7");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("create failed after writing"));
        assertEquals(0, itemAccess.deleteCalls);
        assertArrayEquals("other-writer".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/partial.txt"));
    }

    @Test
    public void putNewAutoRenamedCreatedFileCleansOwnedRenamedUri() throws Exception {
        itemAccess.createAutoRenames = true;
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/partial.txt",
                new ByteArrayInputStream("payload".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "7");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Created file was renamed to partial.txt (1)"));
        assertEquals(1, itemAccess.deleteCalls);
        assertFalse(itemAccess.files.containsKey("/partial.txt"));
        assertFalse(itemAccess.files.containsKey("/partial.txt (1)"));
    }

    @Test
    public void putNewAutoRenamedCreatedFileCleanupFailureReportsActualRenamedUri()
            throws Exception {
        itemAccess.createAutoRenames = true;
        itemAccess.deleteReportsSuccessWithoutRemovingPredicate =
                path -> path.equals("/partial.txt (1)");
        FakeSession session = new FakeSession(NanoHTTPD.Method.PUT, "/partial.txt",
                new ByteArrayInputStream("payload".getBytes(StandardCharsets.UTF_8)));
        session.headers.put("content-length", "7");
        session.headers.put("content-type", "text/plain");

        NanoHTTPD.Response response = server.onPut(session);

        assertEquals(500, status(response));
        String body = responseBody(response);
        assertTrue(body, body.contains("Created file was renamed to partial.txt (1)"));
        assertTrue(body, body.contains(
                "Temporary file remains at content://fixture/partial.txt%20(1)"));
        assertFalse(itemAccess.files.containsKey("/partial.txt"));
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8),
                itemAccess.files.get("/partial.txt (1)"));
    }
}
