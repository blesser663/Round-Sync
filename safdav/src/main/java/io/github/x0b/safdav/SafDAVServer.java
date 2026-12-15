package io.github.x0b.safdav;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;
import fi.iki.elonen.NanoHTTPD;
import io.github.x0b.safdav.file.ContentVerification;
import io.github.x0b.safdav.file.FileAccessError;
import io.github.x0b.safdav.file.ItemAccess;
import io.github.x0b.safdav.file.ItemExistsException;
import io.github.x0b.safdav.file.ItemNotFoundException;
import io.github.x0b.safdav.file.SafConstants;
import io.github.x0b.safdav.file.SafException;
import io.github.x0b.safdav.file.SafItem;
import io.github.x0b.safdav.saf.DocumentsContractAccess;
import io.github.x0b.safdav.saf.ProviderPaths;
import io.github.x0b.safdav.xml.XmlResponseSerialization;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public class SafDAVServer extends NanoHTTPD {

    private static final String TAG = "SafDAVServer";
    private static final String hostname = "localhost";
    private final ItemAccess itemAccess;
    private final XmlResponseSerialization respSerializer;
    private ProviderPaths paths;
    private String requiredAuthHeader;

    /**
     * SafDAV binds to localhost. You must provide your own port availability checking mechanism
     * Note that authentication is currently not supported.
     * @param port the device port to listen on
     */
    @Deprecated
    public SafDAVServer(int port, Context context) {
        super(hostname, port);
        itemAccess = new DocumentsContractAccess(context);
        this.paths = new ProviderPaths(context);
        respSerializer = new XmlResponseSerialization();
    }

    /**
     * SafDAV binds to localhost. You must provide your own port availability checking mechanism
     * Note that authentication is currently not supported.
     * @param port the device port to listen on
     * @param username username
     * @param password password
     * @param context context for file access
     */
    public SafDAVServer(int port, String username, String password, Context context) {
        super(hostname, port);
        itemAccess = new DocumentsContractAccess(context);
        this.paths = new ProviderPaths(context);
        respSerializer = new XmlResponseSerialization();
        this.requiredAuthHeader = "Basic " + Base64.encodeToString(
                (username + ':' + password).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP) ;
    }

    SafDAVServer(int port, ItemAccess itemAccess, ProviderPaths paths,
                 XmlResponseSerialization respSerializer) {
        super(hostname, port);
        this.itemAccess = itemAccess;
        this.paths = paths;
        this.respSerializer = respSerializer;
    }

    @Override
    public Response serve(IHTTPSession session) {
        if(!checkAuthorization(session)){
            Log.e(TAG, "serve: request not (correctly) authenticated");
            return newFixedLengthResponse(Response.Status.UNAUTHORIZED, null, null);
        }
        switch (session.getMethod()) {
            // reading methods
            case GET:
                return onGet(session);
            case PROPFIND:
                return onPropFind(session);
            // writing methods
            case PROPPATCH:
                return onPropPatch(session);
            case MKCOL:
                return onMkCol(session);
            case COPY:
                return onCopy(session);
            case DELETE:
                return onDelete(session);
            case MOVE:
                return onMove(session);
            case PUT:
                return onPut(session);
            // NanoHttpd will serve 501
            default:
                return notImplementedResponse(session, "serve");
        }
    }

    private boolean checkAuthorization(IHTTPSession session) {
        if(null == requiredAuthHeader) {
            return true;
        }
        String suppliedAuthHeader = session.getHeaders().get("authorization");
        return requiredAuthHeader.equals(suppliedAuthHeader);
    }

    private Response badRequest(String signature) {
        Log.d(TAG, signature + ": 400 Bad Request");
        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/html", "<!doctype html><html><body><h1>BAD REQEST</h1></body></html>");
    }

    private Response notFound(String signature) {
        Log.d(TAG, signature + ": 404 Not Found");
        return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found");
    }

    private Response forbidden(String signature) {
        Log.d(TAG, signature + ": 403 Forbidden");
        return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Forbidden");
    }

    private Response notAllowed(String signature) {
        Log.d(TAG, signature + ": 405 Not Allowed");
        return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, null, null);
    }

    private Response conflict(String signature) {
        Log.d(TAG, signature + ": 409 Conflict");
        return newFixedLengthResponse(Response.Status.CONFLICT, null, null);
    }

    private Response preconditionFailed(String signature) {
        Log.d(TAG, signature + ": 412 Precondition Failed");
        return newFixedLengthResponse(Response.Status.PRECONDITION_FAILED, null, null);
    }

    private Response ok(String message, String signature) {
        Log.d(TAG, signature + ": 200 Ok");
        return newFixedLengthResponse(message);
    }

    private Response okXml(String message, String signature) {
        Log.d(TAG, signature + ": 200 Ok");
        return newFixedLengthResponse(Response.Status.OK, "text/xml", message);
    }

    private Response created(String signature) {
        Log.d(TAG, signature + ": 201 Created");
        return newFixedLengthResponse(Response.Status.CREATED, null, null);
    }

    private Response noContent(String signature) {
        Log.d(TAG, signature + ": 204 No Content");
        return newFixedLengthResponse(Response.Status.NO_CONTENT, null, null);
    }

    private Response internalError(String signature) {
        Log.d(TAG, signature + ": 500 Internal Server Error");
        return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Internal Error");
    }

    private Response notImplementedResponse(IHTTPSession session, String signature) {
        Log.e(TAG, signature + ": Request { method " + session.getMethod()
                + ", uri: " + session.getUri()
                + ", headers: " + session.getHeaders().toString());
        Log.e(TAG, signature + ": not implemented", new Exception("Stack Trace"));
        return newFixedLengthResponse(Response.Status.NOT_IMPLEMENTED, "text/plain", "Not Implemented");
    }

    /**
     * Retrieve an entity
     * @param session
     * @return <table>
     *     <tr>
     *         <td>200</td>
     *         <td>OK</td>
     *     </tr>
     *     <tr>
     *         <td>400</td>
     *         <td>Bad Request</td>
     *     </tr>
     * </table>
     */
    protected Response onGet(IHTTPSession session) {
        String requestUri = session.getUri();
        Uri uri;
        try {
            uri = paths.getUriByMappedPath(requestUri);
        } catch (ItemNotFoundException e) {
            return notFound("onGet");
        }
        SafItem file;
        try {
            file = itemAccess.readMeta(uri);
        } catch (ItemNotFoundException e) {
            return notFound("onGet");
        } catch (FileAccessError e) {
            return internalError("onGet");
        }
        try {
            InputStream stream = itemAccess.readFile(file);
            if (null != stream) {
                return newFixedLengthResponse(Response.Status.OK, file.getContentType(), stream, file.getLength());
            }
        } catch (ItemNotFoundException e) {
            return notFound("onGet");
        } catch (FileAccessError e) {
            return internalError("onGet");
        }
        return badRequest("onGet");
    }

    /**
     * Retrieve Properties.
     * @param session
     * @return
     */
    protected Response onPropFind(IHTTPSession session) {
        String hDepth = session.getHeaders().get("depth");
        int depth;
        try {
            depth = Integer.parseInt(hDepth);
        } catch (NumberFormatException e) {
            Log.w(TAG, "Invalid depth header, assuming `1´");
            depth = 1;
        }

        // if root, offer permissions; else, normalize (strip permission from) path
        String path = session.getUri();
        Log.d(TAG, "onPropFind: PROPFIND " + path);

        SafItem directory;
        if ("/".equals(path)) {
            directory = paths.getSafRootDirectory();
        } else {
            try {
                Uri uri = paths.getUriByMappedPath(path);
                directory = itemAccess.readMeta(uri);
            } catch (ItemNotFoundException e) {
                return notFound("onPropFind");
            } catch (FileAccessError e) {
                return internalError("onPropFind");
            }
        }
        String requestUri = session.getUri();
        if (!requestUri.contains(SafConstants.SAF_REMOTE_URL)) {
            requestUri = SafConstants.SAF_REMOTE_URL + requestUri.substring(1);
        }

        String responseXml = respSerializer.propFindSerialize(directory, requestUri);
        return okXml(responseXml, "onPropFind");
    }

    /**
     * Change Properties of an item
     * @param session - the incoming HTTP request
     * @return - an appropriate HTTP response
     */
    protected Response onPropPatch(IHTTPSession session) {
        return notImplementedResponse(session, "onPropPatch");
    }

    /**
     * Create a folder
     * @param session the incoming HTTP request
     * @return <table>
     *     <tr>
     *         <td>201</td>
     *         <td>Folder successfully created</td>
     *     </tr>
     *     <tr>
     *         <td>403</td>
     *         <td>Folder is not accessible</td>
     *     </tr>
     *     <tr>
     *         <td>405</td>
     *         <td>Folder already exists</td>
     *     </tr>
     * </table>
     */
    protected Response onMkCol(IHTTPSession session) {
        String path = session.getUri();
        Log.d(TAG, "onMkCol: MKCOL " + path);
        Uri uri;
        try {
            uri = paths.getUriByMappedPath(path);
        } catch (ItemNotFoundException e) {
            return forbidden("onMkCol");
        }
        try {
            itemAccess.createDirectory(uri);
        } catch (ItemNotFoundException e) {
            return notFound("onMkCol");
        } catch (ItemExistsException e) {
            return notAllowed("onMkCol");
        } catch(SecurityException | IllegalStateException e){
            return forbidden("onMkCol");
        } catch (FileAccessError e) {
            return internalError("onMkCol");
        }
        return created("onMkCol");
    }

    /**
     * Delete an Entity
     * @param session the incoming HTTP request
     * @return <table>
     *     <tr>
     *         <td>204</td>
     *         <td>File deleted</td>
     *     </tr>
     *     <tr>
     *         <td>403</td>
     *         <td>Folder is not accessible</td>
     *     </tr>
     *     <tr>
     *         <td>404</td>
     *         <td>File not found</td>
     *     </t>
     *     <tr>
     *         <td>501</td>
     *         <td>File Access Error</td>
     *     </tr>
     * </table>
     */
    protected Response onDelete(IHTTPSession session) {
        String path = session.getUri();
        Log.d(TAG, "onDelete: DELETE " + path);
        Uri uri;
        try {
            uri = paths.getUriByMappedPath(path);
        } catch (ItemNotFoundException e) {
            return forbidden("onDelete");
        }
        try {
            itemAccess.deleteItem(uri);
        } catch (FileAccessError e) {
            return internalError("onDelete");
        } catch (ItemNotFoundException e) {
            return notFound("onDelete");
        }
        return noContent("onDelete");
    }

    /**
     * Replace an Entity
     * @param session
     * @return
     */
    protected Response onPut(IHTTPSession session) {
        String path = session.getUri();
        String mime = session.getHeaders().get("content-type");
        String lengthValue = session.getHeaders().get("content-length");
        Log.d(TAG, "onPut: PUT " + path + "; " + mime + "; " + lengthValue + " byte");
        InputStream is = session.getInputStream();
        long length;
        try {
            length = Long.parseLong(lengthValue);
        } catch (NumberFormatException e) {
            return badRequest("onPut");
        }
        if (null == mime) {
            mime = "application/octet-stream";
        }

        Uri uri;
        try {
            uri = paths.getUriByMappedPath(path);
        } catch (ItemNotFoundException e) {
            return forbidden("onPut");
        }

        SafItem item;
        try {
            SafItem existingItem = null;
            try {
                existingItem = itemAccess.readMeta(uri);
            } catch (ItemNotFoundException e) {
                existingItem = null;
            }
            ContentVerification.FingerprintingInputStream tracked =
                    new ContentVerification.FingerprintingInputStream(is);
            if (existingItem != null) {
                if (existingItem.isCollection()) {
                    return notAllowed("onPut");
                }
                item = replaceExistingFile(path, uri, mime, tracked, length, existingItem);
            } else {
                String name = path.substring(path.lastIndexOf('/') + 1);
                SafItem created = null;
                try {
                    created = itemAccess.createFile(uri, name, mime, tracked, length);
                    if (created == null) {
                        throw new FileAccessError("Created file is unavailable");
                    }
                    ContentVerification.Fingerprint expected = finishTrackedContent(tracked, length,
                            "Uploaded content was not fully consumed");
                    verifyPersistedContent(uri, expected, "New file content verification failed");
                    item = created;
                } catch (RuntimeException e) {
                    if (created != null) {
                        deleteQuietly(uri);
                    }
                    throw e;
                }
            }
        } catch (SafException e) {
            return internalError("onPut");
        }
        String etag = "\"" + item.getETag() + "\"";
        Response response = created("onPut");
        response.addHeader("etag", etag);
        return response;
    }

    private SafItem replaceExistingFile(String path, Uri targetUri, String mime,
                                        ContentVerification.FingerprintingInputStream tracked,
                                        long length, SafItem existingItem) {
        if (existingItem == null || existingItem.isCollection()) {
            throw new FileAccessError("Cannot replace a collection with a file");
        }
        int lastSlash = path.lastIndexOf('/');
        if (lastSlash < 0 || lastSlash == path.length() - 1) {
            throw new FileAccessError();
        }
        String parentPrefix = path.substring(0, lastSlash + 1);
        String stagingName = temporaryName("put");
        String backupName = temporaryName("backup");
        Uri stagingUri = resolveMappedUri(parentPrefix + stagingName);
        Uri backupUri = resolveMappedUri(parentPrefix + backupName);
        boolean stagingCreated = false;
        boolean backupCreated = false;
        boolean targetReplaced = false;
        try {
            itemAccess.createFile(stagingUri, stagingName, mime,
                    new ByteArrayInputStream(new byte[0]), 0L);
            stagingCreated = true;
            itemAccess.writeFile(stagingUri, tracked, length);
            ContentVerification.Fingerprint expected = finishTrackedContent(tracked, length,
                    "Uploaded content was not fully consumed");
            verifyPersistedContent(stagingUri, expected, "Staged content verification failed");

            itemAccess.renameItem(targetUri, backupUri);
            backupCreated = true;
            SafItem backupItem = itemAccess.readMeta(backupUri);
            if (backupItem == null || backupItem.isCollection()) {
                throw new FileAccessError("Cannot replace a collection with a file");
            }

            itemAccess.renameItem(stagingUri, targetUri);
            stagingCreated = false;
            targetReplaced = true;
            SafItem item = itemAccess.readMeta(targetUri);
            if (item == null || item.isCollection()) {
                throw new FileAccessError("Replaced destination is unavailable");
            }
            verifyPersistedContent(targetUri, expected, "Replaced file content verification failed");
            try {
                itemAccess.deleteItem(backupUri);
                backupCreated = false;
            } catch (RuntimeException e) {
                if (presence(backupUri) != Presence.PRESENT) {
                    backupCreated = false;
                }
                throw e;
            }
            return item;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackPut(targetUri, stagingUri, backupUri,
                    stagingCreated, backupCreated, targetReplaced);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        } finally {
            if (!targetReplaced && presence(stagingUri) != Presence.ABSENT) {
                deleteQuietly(stagingUri);
            }
        }
    }

    private FileAccessError rollbackPut(Uri targetUri, Uri stagingUri, Uri backupUri,
                                        boolean stagingCreated, boolean backupCreated,
                                        boolean targetReplaced) {
        Presence backupPresence = presence(backupUri);
        boolean backupPresent = backupCreated
                || backupPresence == Presence.PRESENT
                || backupPresence == Presence.UNKNOWN;
        FileAccessError recoveryFailure = null;
        if (backupPresent) {
            if (presence(targetUri) == Presence.PRESENT) {
                boolean vacated = false;
                try {
                    itemAccess.renameItem(targetUri, stagingUri);
                    vacated = presence(targetUri) == Presence.ABSENT;
                } catch (RuntimeException ignored) {
                    vacated = false;
                }
                if (!vacated && targetReplaced) {
                    try {
                        itemAccess.deleteItem(targetUri);
                        vacated = presence(targetUri) == Presence.ABSENT;
                    } catch (RuntimeException ignored) {
                        vacated = false;
                    }
                }
                if (!vacated) {
                    recoveryFailure = new FileAccessError(
                            "Could not restore previous file; backup remains at " + backupUri);
                }
            }
            if (recoveryFailure == null && presence(targetUri) == Presence.ABSENT) {
                try {
                    itemAccess.renameItem(backupUri, targetUri);
                    if (presence(targetUri) != Presence.PRESENT) {
                        recoveryFailure = new FileAccessError(
                                "Could not restore previous file; backup remains at " + backupUri);
                    }
                } catch (RuntimeException ignored) {
                    recoveryFailure = new FileAccessError(
                            "Could not restore previous file; backup remains at " + backupUri);
                }
            }
        }
        if (presence(stagingUri) != Presence.ABSENT) {
            deleteQuietly(stagingUri);
        }
        return recoveryFailure;
    }

    private void moveReplacingDestination(String destinationPath, Uri src, Uri dst,
                                          SafItem sourceItem, SafItem destinationItem) {
        if (sourceItem == null || sourceItem.isCollection()
                || destinationItem == null || destinationItem.isCollection()) {
            throw new ItemExistsException();
        }
        int lastSlash = destinationPath.lastIndexOf('/');
        if (lastSlash < 0 || lastSlash == destinationPath.length() - 1) {
            throw new FileAccessError();
        }
        String parentPrefix = destinationPath.substring(0, lastSlash + 1);
        String backupName = temporaryName("backup");
        String sourceBackupName = temporaryName("source");
        Uri backupUri = resolveMappedUri(parentPrefix + backupName);
        Uri sourceBackupUri = resolveMappedUri(parentPrefix + sourceBackupName);
        ContentVerification.Fingerprint expected = fingerprintItem(sourceItem,
                "Could not verify source content before replacement");
        boolean sourceBackupCreated = false;
        boolean backupCreated = false;
        try {
            itemAccess.copyItem(src, sourceBackupUri);
            sourceBackupCreated = true;
            verifyPersistedContent(sourceBackupUri, expected,
                    "Source backup content verification failed");

            itemAccess.renameItem(dst, backupUri);
            backupCreated = true;
            SafItem backupItem = itemAccess.readMeta(backupUri);
            if (backupItem == null || backupItem.isCollection()) {
                throw new ItemExistsException();
            }
            itemAccess.moveItem(src, dst);
            SafItem movedItem = itemAccess.readMeta(dst);
            if (movedItem == null || movedItem.isCollection()) {
                throw new FileAccessError("Moved destination is unavailable");
            }
            verifyPersistedContent(dst, expected, "Moved destination content verification failed");
            try {
                itemAccess.deleteItem(sourceBackupUri);
                sourceBackupCreated = false;
            } catch (RuntimeException e) {
                if (presence(sourceBackupUri) != Presence.PRESENT) {
                    sourceBackupCreated = false;
                }
                throw e;
            }
            try {
                itemAccess.deleteItem(backupUri);
                backupCreated = false;
            } catch (RuntimeException e) {
                if (presence(backupUri) != Presence.PRESENT) {
                    backupCreated = false;
                }
                throw e;
            }
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackMoveOverwrite(src, dst, backupUri,
                    sourceBackupUri, expected, backupCreated, sourceBackupCreated);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private FileAccessError rollbackMoveOverwrite(Uri src, Uri dst, Uri backupUri,
                                                  Uri sourceBackupUri,
                                                  ContentVerification.Fingerprint expected,
                                                  boolean backupCreated,
                                                  boolean sourceBackupCreated) {
        Presence backupPresence = presence(backupUri);
        boolean backupPresent = backupCreated
                || backupPresence == Presence.PRESENT
                || backupPresence == Presence.UNKNOWN;
        FileAccessError recoveryFailure = null;
        if (backupPresent) {
            if (presence(src) == Presence.ABSENT && presence(dst) == Presence.PRESENT) {
                if (!restoreSourceFromBackup(sourceBackupUri, src, expected)) {
                    if (presence(src) == Presence.ABSENT) {
                        try {
                            itemAccess.moveItem(dst, src);
                        } catch (RuntimeException ignored) {
                            // The moved content stays at the destination; it is never deleted here.
                        }
                    }
                }
            }
            if (presence(src) == Presence.PRESENT && presence(dst) == Presence.PRESENT) {
                // The source is available, so the replacement destination copy is safe to remove.
                try {
                    itemAccess.deleteItem(dst);
                } catch (RuntimeException ignored) {
                    // Keep both copies rather than deleting only valid content.
                }
            }
            if (presence(dst) == Presence.ABSENT) {
                try {
                    itemAccess.renameItem(backupUri, dst);
                    if (presence(dst) != Presence.PRESENT) {
                        recoveryFailure = new FileAccessError(
                                "Could not restore previous destination; backup remains at " + backupUri);
                    }
                } catch (RuntimeException ignored) {
                    recoveryFailure = new FileAccessError(
                            "Could not restore previous destination; backup remains at " + backupUri);
                }
            } else {
                recoveryFailure = new FileAccessError(
                        "Previous destination remains at backup " + backupUri
                                + " because the moved destination could not be removed");
            }
        }
        if (presence(sourceBackupUri) == Presence.PRESENT) {
            if (presence(src) == Presence.PRESENT) {
                deleteQuietly(sourceBackupUri);
            } else if (recoveryFailure == null) {
                recoveryFailure = new FileAccessError(
                        "Could not restore moved source; source content remains at " + sourceBackupUri);
            }
        } else if (presence(src) == Presence.ABSENT && backupPresent
                && recoveryFailure == null) {
            recoveryFailure = new FileAccessError(
                    "Moved source content is unavailable; destination backup remains at " + backupUri);
        }
        return recoveryFailure;
    }

    private boolean restoreSourceFromBackup(Uri sourceBackupUri, Uri src,
                                           ContentVerification.Fingerprint expected) {
        if (presence(sourceBackupUri) != Presence.PRESENT) {
            return false;
        }
        try {
            itemAccess.copyItem(sourceBackupUri, src);
            verifyPersistedContent(src, expected, "Restored source content verification failed");
            return true;
        } catch (RuntimeException e) {
            if (presence(src) == Presence.PRESENT) {
                try {
                    verifyPersistedContent(src, expected, "Restored source content verification failed");
                    return true;
                } catch (RuntimeException ignored) {
                    // Remove an incomplete restore before falling back to the moved destination.
                    deleteQuietly(src);
                }
            }
            return false;
        }
    }

    private ContentVerification.Fingerprint finishTrackedContent(
            ContentVerification.FingerprintingInputStream tracked, long length,
            String failureMessage) {
        if (length >= 0 && tracked.getByteCount() != length) {
            throw new FileAccessError(failureMessage);
        }
        return tracked.finish();
    }

    private void verifyPersistedContent(Uri uri, ContentVerification.Fingerprint expected,
                                        String failureMessage) {
        SafItem item;
        try {
            item = itemAccess.readMeta(uri);
        } catch (RuntimeException e) {
            throw new FileAccessError(failureMessage);
        }
        if (item == null || item.isCollection()) {
            throw new FileAccessError(failureMessage);
        }
        InputStream persisted;
        try {
            persisted = itemAccess.readFile(item);
        } catch (RuntimeException e) {
            throw new FileAccessError(failureMessage);
        }
        ContentVerification.verify(persisted, expected, failureMessage);
    }

    private ContentVerification.Fingerprint fingerprintItem(SafItem item,
                                                            String failureMessage) {
        if (item == null || item.isCollection()) {
            throw new FileAccessError(failureMessage);
        }
        InputStream stream;
        try {
            stream = itemAccess.readFile(item);
        } catch (RuntimeException e) {
            throw new FileAccessError(failureMessage);
        }
        if (stream == null) {
            throw new FileAccessError(failureMessage);
        }
        try (InputStream in = stream) {
            return ContentVerification.fingerprint(in);
        } catch (IOException e) {
            throw new FileAccessError(failureMessage);
        }
    }

    private Uri resolveMappedUri(String mappedPath) {
        try {
            return paths.getUriByMappedPath(mappedPath);
        } catch (ItemNotFoundException e) {
            throw new FileAccessError(e);
        }
    }

    private enum Presence {
        PRESENT,
        ABSENT,
        UNKNOWN
    }

    private Presence presence(Uri uri) {
        try {
            itemAccess.readMeta(uri);
            return Presence.PRESENT;
        } catch (ItemNotFoundException e) {
            return Presence.ABSENT;
        } catch (RuntimeException e) {
            return Presence.UNKNOWN;
        }
    }

    private void deleteQuietly(Uri uri) {
        try {
            itemAccess.deleteItem(uri);
        } catch (RuntimeException ignored) {
            // Best effort cleanup of a temporary document.
        }
    }

    private static String temporaryName(String role) {
        return ".safdav-" + role + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * Copy an Entity. Only works within the server managed space.
     * @param session
     * @return
     */
    protected Response onCopy(IHTTPSession session) {
        return notImplementedResponse(session, "onCopy");
    }

    /**
     * Move an Entity. Depending on the file location, this may be a rename or implemented using copy.
     * @param session
     * @return
     */
    protected Response onMove(IHTTPSession session) {
        String path = session.getUri();
        Uri src;
        try {
            src = paths.getUriByMappedPath(path);
        } catch (ItemNotFoundException e) {
            return forbidden("onMove");
        }
        boolean noOverwrite = "F".equalsIgnoreCase(session.getHeaders().get("overwrite"));
        String destination = session.getHeaders().get("destination");
        if (null == destination) {
            return badRequest("onMove");
        }
        String destinationPath = destinationPath(destination);
        Uri dst;
        try {
            dst = paths.getUriByMappedPath(destinationPath);
        } catch (ItemNotFoundException e) {
            return forbidden("onMove");
        }

        SafItem destinationItem = null;
        boolean exists = true;
        try {
            destinationItem = itemAccess.readMeta(dst);
        } catch (ItemNotFoundException e) {
            exists = false;
        } catch (FileAccessError e) {
            return internalError("onMove");
        }
        if (noOverwrite && exists) {
            return preconditionFailed("onMove");
        }
        if (exists && (src.equals(dst) || path.equals(destinationPath))) {
            return noContent("onMove");
        }
        SafItem sourceItem;
        try {
            sourceItem = itemAccess.readMeta(src);
        } catch (ItemNotFoundException e) {
            return notFound("onMove");
        } catch (FileAccessError e) {
            return internalError("onMove");
        }
        if (exists && (destinationItem == null || destinationItem.isCollection()
                || sourceItem == null || sourceItem.isCollection())) {
            return conflict("onMove");
        }

        try {
            if (exists) {
                moveReplacingDestination(destinationPath, src, dst,
                        sourceItem, destinationItem);
            } else {
                itemAccess.moveItem(src, dst);
            }
        } catch (ItemNotFoundException e) {
            return notFound("onMove");
        } catch (ItemExistsException e) {
            return conflict("onMove");
        } catch (SecurityException | IllegalStateException e) {
            return forbidden("onMove");
        } catch (FileAccessError e) {
            return internalError("onMove");
        }

        try {
            itemAccess.readMeta(dst);
        } catch (ItemNotFoundException e) {
            // The operation reported success but the destination does not exist.
            return internalError("onMove");
        } catch (FileAccessError e) {
            return internalError("onMove");
        }

        if (exists) {
            return noContent("onMove");
        } else {
            return created("onMove");
        }
    }

    private static String destinationPath(String destination) {
        if (destination.startsWith(SafConstants.SAF_REMOTE_URL)) {
            return destination.substring(SafConstants.SAF_REMOTE_URL.length() - 1);
        }
        int schemeSeparator = destination.indexOf("://");
        if (schemeSeparator >= 0) {
            int pathStart = destination.indexOf('/', schemeSeparator + 3);
            if (pathStart >= 0) {
                return destination.substring(pathStart);
            }
            return "/";
        }
        return destination;
    }

}
