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

    private Response internalError(String signature, Throwable error) {
        String detail = describeError(error);
        if (detail == null || detail.isEmpty()) {
            Log.e(TAG, signature + ": 500 Internal Server Error", error);
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain",
                    "Internal Error");
        }
        Log.e(TAG, signature + ": 500 Internal Server Error: " + detail, error);
        return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain",
                "Internal Error: " + detail);
    }

    private static String describeError(Throwable error) {
        if (error == null) {
            return null;
        }
        StringBuilder detail = new StringBuilder();
        throwableDetail(detail, error);
        return detail.length() == 0 ? null : detail.toString();
    }

    private static void throwableDetail(StringBuilder detail, Throwable error) {
        String message = error.getMessage();
        if (message != null && !message.isEmpty()) {
            if (detail.length() > 0 && detail.indexOf(message) < 0) {
                detail.append("; ");
            }
            if (detail.indexOf(message) < 0) {
                detail.append(message);
            }
        }
        for (Throwable suppressed : error.getSuppressed()) {
            throwableDetail(detail, suppressed);
        }
    }

    private Response internalError(String signature) {
        return internalError(signature, null);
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
            return internalError("onGet", e);
        }
        try {
            InputStream stream = itemAccess.readFile(file);
            if (null != stream) {
                return newFixedLengthResponse(Response.Status.OK, file.getContentType(), stream, file.getLength());
            }
        } catch (ItemNotFoundException e) {
            return notFound("onGet");
        } catch (FileAccessError e) {
            return internalError("onGet", e);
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
                return internalError("onPropFind", e);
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
            return internalError("onMkCol", e);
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
            if (presence(uri) == Presence.ABSENT) {
                return noContent("onDelete");
            }
            return internalError("onDelete", e);
        } catch (ItemNotFoundException e) {
            if (presence(uri) == Presence.ABSENT) {
                return notFound("onDelete");
            }
            return internalError("onDelete", e);
        } catch (RuntimeException e) {
            if (presence(uri) == Presence.ABSENT) {
                return noContent("onDelete");
            }
            return internalError("onDelete", new FileAccessError(
                    "Delete failed for " + uri, e));
        }
        Presence afterDelete = presence(uri);
        if (afterDelete == Presence.ABSENT) {
            return noContent("onDelete");
        }
        if (afterDelete == Presence.PRESENT) {
            return internalError("onDelete", new FileAccessError(
                    "Provider reported success but " + uri + " still exists"));
        }
        return internalError("onDelete", new FileAccessError(
                "Could not confirm deletion of " + uri));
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
            boolean destinationAbsent = false;
            try {
                existingItem = itemAccess.readMeta(uri);
            } catch (ItemNotFoundException e) {
                destinationAbsent = true;
            } catch (RuntimeException e) {
                throw new FileAccessError(e);
            }
            if (existingItem == null && !destinationAbsent) {
                throw new FileAccessError(
                        "Could not determine whether destination exists at " + path);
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
                    Uri createdUri = created.getUri();
                    if (createdUri == null) {
                        throw new FileAccessError("Created file location is unavailable");
                    }
                    ContentVerification.Fingerprint expected = finishTrackedContent(tracked, length,
                            "Uploaded content was not fully consumed");
                    verifyPersistedContent(createdUri, expected,
                            "New file content verification failed");
                    String createdName;
                    try {
                        createdName = created.getName();
                    } catch (RuntimeException e) {
                        throw new FileAccessError(
                                "Could not verify created file name at " + createdUri, e);
                    }
                    if (createdName == null || createdName.isEmpty()) {
                        throw new FileAccessError(
                                "Could not verify created file name at " + createdUri);
                    }
                    if (!name.equals(createdName)) {
                        throw new FileAccessError(
                                "Created file was renamed to " + createdName);
                    }
                    item = created;
                } catch (RuntimeException e) {
                    FileAccessError cleanupFailure = cleanupCreatedTemporary(created);
                    if (cleanupFailure != null) {
                        String original = e.getMessage();
                        FileAccessError combined = new FileAccessError(
                                cleanupFailure.getMessage()
                                        + (original == null || original.isEmpty()
                                        ? "" : "; " + original));
                        combined.addSuppressed(e);
                        combined.addSuppressed(cleanupFailure);
                        throw combined;
                    }
                    throw e;
                }
            }
        } catch (SafException e) {
            return internalError("onPut", e);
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
        ContentVerification.Fingerprint expectedOriginal = fingerprintItem(existingItem,
                "Could not verify existing destination before replacement");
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
            verifyPersistedContent(backupUri, expectedOriginal,
                    "Existing destination backup content verification failed");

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
            } catch (RuntimeException e) {
                Presence afterDelete = presence(backupUri);
                if (afterDelete == Presence.ABSENT) {
                    backupCreated = false;
                } else {
                    if (afterDelete == Presence.PRESENT) {
                        backupCreated = true;
                    }
                    throw e;
                }
            }
            Presence afterDelete = presence(backupUri);
            if (afterDelete == Presence.PRESENT) {
                backupCreated = true;
                throw new FileAccessError(
                        "Previous destination backup still exists at " + backupUri);
            }
            if (afterDelete == Presence.UNKNOWN) {
                throw new FileAccessError(
                        "Could not confirm removal of previous destination backup at "
                                + backupUri);
            }
            backupCreated = false;
            return item;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackPut(targetUri, stagingUri, backupUri,
                    stagingCreated, backupCreated, targetReplaced, expectedOriginal);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private FileAccessError rollbackPut(Uri targetUri, Uri stagingUri, Uri backupUri,
                                        boolean stagingCreated, boolean backupCreated,
                                        boolean targetReplaced,
                                        ContentVerification.Fingerprint expectedOriginal) {
        Presence targetProbe = presence(targetUri);
        Presence backupProbe = presence(backupUri);
        FileAccessError recoveryFailure = null;
        if (backupProbe == Presence.PRESENT) {
            if (targetProbe == Presence.UNKNOWN) {
                recoveryFailure = new FileAccessError(
                        "Could not determine current destination state at " + targetUri
                                + "; previous destination backup remains at " + backupUri);
            } else if (targetProbe == Presence.PRESENT) {
                if (!targetReplaced) {
                    recoveryFailure = new FileAccessError(
                            "Destination content remains at " + targetUri
                                    + "; previous destination backup remains at " + backupUri);
                } else if (!vacateToStaging(targetUri, stagingUri)) {
                    recoveryFailure = new FileAccessError(
                            "Could not preserve replacement destination " + targetUri
                                    + "; previous destination backup remains at " + backupUri);
                } else if (presence(targetUri) != Presence.ABSENT) {
                    recoveryFailure = new FileAccessError(
                            "Could not confirm replacement destination was moved from " + targetUri
                                    + "; previous destination backup remains at " + backupUri);
                } else if (!restoreBackup(backupUri, targetUri, expectedOriginal)) {
                    recoveryFailure = new FileAccessError(
                            describeRestoreDestinationFailure(targetUri, backupUri, backupCreated)
                                    + "; replacement content remains at " + stagingUri);
                } else {
                    recoveryFailure = cleanupTemporary(stagingUri);
                }
            } else if (!restoreBackup(backupUri, targetUri, expectedOriginal)) {
                recoveryFailure = new FileAccessError(
                        describeRestoreDestinationFailure(targetUri, backupUri, backupCreated));
            }
        } else if (backupProbe == Presence.UNKNOWN) {
            String targetState = targetProbe == Presence.PRESENT
                    ? "current destination preserved at " + targetUri
                    : targetProbe == Presence.ABSENT
                    ? "destination is absent at " + targetUri
                    : "destination state is unknown at " + targetUri;
            recoveryFailure = new FileAccessError(
                    "Could not determine whether previous destination backup exists at "
                            + backupUri + "; " + targetState);
        } else if (backupCreated) {
            // The backup was staged earlier but is no longer present; never delete the current target.
            recoveryFailure = new FileAccessError(
                    "Previous destination backup is missing at " + backupUri
                            + "; current destination preserved at " + targetUri);
        } else {
            recoveryFailure = cleanupTemporary(stagingUri);
        }
        if (recoveryFailure == null) {
            recoveryFailure = cleanupTemporary(stagingUri);
        } else {
            Presence stagingProbe = presence(stagingUri);
            if (stagingProbe == Presence.PRESENT) {
                recoveryFailure = withRetainedLocation(recoveryFailure,
                        "Staged content remains at " + stagingUri);
            } else if (stagingProbe == Presence.UNKNOWN) {
                recoveryFailure = withRetainedLocation(recoveryFailure,
                        "Staged content state is unknown at " + stagingUri);
            }
        }
        return recoveryFailure;
    }

    private static FileAccessError withRetainedLocation(FileAccessError error, String location) {
        if (error.getMessage() != null && error.getMessage().contains(location)) {
            return error;
        }
        FileAccessError combined = new FileAccessError(error.getMessage() + "; " + location);
        combined.addSuppressed(error);
        return combined;
    }

    private boolean vacateToStaging(Uri targetUri, Uri stagingUri) {
        if (presence(targetUri) != Presence.PRESENT) {
            return false;
        }
        if (presence(stagingUri) != Presence.ABSENT) {
            return false;
        }
        try {
            itemAccess.renameItem(targetUri, stagingUri);
        } catch (RuntimeException ignored) {
            // Re-probe below; never delete the only copy of the current content.
        }
        return presence(targetUri) == Presence.ABSENT
                && presence(stagingUri) == Presence.PRESENT;
    }

    private String describeRestoreDestinationFailure(Uri targetUri, Uri backupUri,
                                                     boolean backupCreated) {
        Presence backupAfter = presence(backupUri);
        Presence targetAfter = presence(targetUri);
        String message = "Could not restore previous destination; "
                + describeDestinationBackupStateForFailure(backupUri, backupAfter, backupCreated);
        if (targetAfter == Presence.PRESENT) {
            message += "; destination content remains at " + targetUri;
        } else if (targetAfter == Presence.ABSENT) {
            message += "; destination is absent at " + targetUri;
        } else {
            message += "; destination state is unknown at " + targetUri;
        }
        return message;
    }

    private boolean restoreBackup(Uri backupUri, Uri targetUri,
                                  ContentVerification.Fingerprint expectedOriginal) {
        if (presence(backupUri) != Presence.PRESENT
                || presence(targetUri) != Presence.ABSENT) {
            return false;
        }
        try {
            itemAccess.renameItem(backupUri, targetUri);
        } catch (RuntimeException ignored) {
            // Re-probe below in case the rename completed before throwing.
        }
        if (presence(targetUri) != Presence.PRESENT) {
            return false;
        }
        if (expectedOriginal != null) {
            try {
                verifyPersistedContent(targetUri, expectedOriginal,
                        "Restored destination content verification failed");
            } catch (RuntimeException e) {
                return false;
            }
        }
        return presence(backupUri) == Presence.ABSENT;
    }

    private FileAccessError cleanupCreatedTemporary(SafItem created) {
        if (created == null) {
            return null;
        }
        Uri createdUri;
        try {
            createdUri = created.getUri();
        } catch (RuntimeException e) {
            return new FileAccessError("Could not determine created file location for cleanup");
        }
        if (createdUri == null) {
            return new FileAccessError("Could not determine created file location for cleanup");
        }
        return cleanupTemporary(createdUri);
    }

    private FileAccessError cleanupTemporary(Uri temporaryUri) {
        Presence probe = presence(temporaryUri);
        if (probe == Presence.ABSENT) {
            return null;
        }
        if (probe == Presence.UNKNOWN) {
            return new FileAccessError(
                    "Could not confirm cleanup of temporary file at " + temporaryUri);
        }
        deleteQuietly(temporaryUri);
        Presence afterDelete = presence(temporaryUri);
        if (afterDelete == Presence.ABSENT) {
            return null;
        }
        if (afterDelete == Presence.UNKNOWN) {
            return new FileAccessError(
                    "Could not confirm cleanup of temporary file at " + temporaryUri);
        }
        return new FileAccessError("Temporary file remains at " + temporaryUri);
    }

    private void moveToNewDestination(String destinationPath, Uri src, Uri dst,
                                       SafItem sourceItem) {
        if (sourceItem == null || sourceItem.isCollection()) {
            throw new FileAccessError("Cannot move a collection to a new destination");
        }
        int lastSlash = destinationPath.lastIndexOf('/');
        if (lastSlash < 0 || lastSlash == destinationPath.length() - 1) {
            throw new FileAccessError();
        }
        String parentPrefix = destinationPath.substring(0, lastSlash + 1);
        String sourceBackupName = temporaryName("source");
        Uri sourceBackupUri = resolveMappedUri(parentPrefix + sourceBackupName);
        ContentVerification.Fingerprint expected = fingerprintItem(sourceItem,
                "Could not verify source content before move");
        boolean sourceBackupCreated = false;
        try {
            itemAccess.copyItem(src, sourceBackupUri);
            sourceBackupCreated = true;
            verifyPersistedContent(sourceBackupUri, expected,
                    "Source backup content verification failed");

            itemAccess.moveItem(src, dst);
            SafItem movedItem;
            try {
                movedItem = itemAccess.readMeta(dst);
            } catch (ItemNotFoundException e) {
                FileAccessError error = new FileAccessError("Moved destination is unavailable");
                error.addSuppressed(e);
                throw error;
            }
            if (movedItem == null || movedItem.isCollection()) {
                throw new FileAccessError("Moved destination is unavailable");
            }
            verifyPersistedContent(dst, expected, "Moved destination content verification failed");

            try {
                itemAccess.deleteItem(sourceBackupUri);
            } catch (RuntimeException e) {
                Presence afterDelete = presence(sourceBackupUri);
                if (afterDelete == Presence.ABSENT) {
                    sourceBackupCreated = false;
                } else {
                    if (afterDelete == Presence.PRESENT) {
                        sourceBackupCreated = true;
                    }
                    throw e;
                }
            }
            Presence sourceBackupAfterDelete = presence(sourceBackupUri);
            if (sourceBackupAfterDelete == Presence.PRESENT) {
                sourceBackupCreated = true;
                throw new FileAccessError("Source backup still exists at " + sourceBackupUri);
            }
            if (sourceBackupAfterDelete == Presence.UNKNOWN) {
                throw new FileAccessError(
                        "Could not confirm removal of source backup at " + sourceBackupUri);
            }
            sourceBackupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackNewMove(src, dst, sourceBackupUri,
                    expected, sourceBackupCreated);
            if (recovery != null) {
                recovery.addSuppressed(e);
                throw recovery;
            }
            throw e;
        }
    }

    private FileAccessError rollbackNewMove(Uri src, Uri dst, Uri sourceBackupUri,
                                            ContentVerification.Fingerprint expected,
                                            boolean sourceBackupCreated) {
        FileAccessError recoveryFailure = null;
        Presence srcProbe = presence(src);
        boolean sourceSafe = false;
        if (srcProbe == Presence.UNKNOWN) {
            Presence dstProbe = presence(dst);
            String dstState = dstProbe == Presence.PRESENT
                    ? "current destination preserved at " + dst
                    : dstProbe == Presence.ABSENT
                    ? "destination is absent at " + dst
                    : "destination state is unknown at " + dst;
            recoveryFailure = new FileAccessError(
                    "Could not determine state of moved source at " + src
                            + "; " + dstState);
        } else if (srcProbe == Presence.PRESENT) {
            try {
                verifyPersistedContent(src, expected, "Moved source content verification failed");
                sourceSafe = true;
            } catch (RuntimeException ignored) {
                sourceSafe = false;
            }
        }
        if (!sourceSafe && srcProbe != Presence.UNKNOWN) {
            if (restoreSourceFromBackup(sourceBackupUri, src, expected)) {
                sourceSafe = true;
            } else {
                Presence dstProbe = presence(dst);
                if (dstProbe == Presence.PRESENT) {
                    try {
                        itemAccess.copyItem(dst, src);
                        verifyPersistedContent(src, expected,
                                "Restored source content verification failed");
                        sourceSafe = true;
                    } catch (RuntimeException ignored) {
                        sourceSafe = false;
                    }
                }
            }
            if (!sourceSafe) {
                Presence dstProbe = presence(dst);
                recoveryFailure = new FileAccessError(
                        "Could not restore moved source " + src
                                + "; destination "
                                + (dstProbe == Presence.PRESENT ? "preserved at " + dst
                                : dstProbe == Presence.UNKNOWN ? "state is unknown at " + dst
                                : "is absent at " + dst));
            }
        }
        if (sourceSafe) {
            Presence dstProbe = presence(dst);
            if (dstProbe == Presence.UNKNOWN) {
                recoveryFailure = new FileAccessError(
                        "Could not determine destination state at " + dst
                                + "; moved source preserved at " + src);
            } else if (dstProbe == Presence.PRESENT) {
                deleteQuietly(dst);
                Presence dstAfter = presence(dst);
                if (dstAfter == Presence.PRESENT) {
                    recoveryFailure = new FileAccessError(
                            "Moved source restored at " + src
                                    + ", but failed destination remains at " + dst);
                } else if (dstAfter == Presence.UNKNOWN) {
                    recoveryFailure = new FileAccessError(
                            "Moved source restored at " + src
                                    + ", but destination state is unknown at " + dst);
                }
            }
        }
        if (recoveryFailure == null) {
            FileAccessError sourceBackupCleanup = cleanupSourceBackup(sourceBackupUri,
                    sourceBackupCreated);
            if (sourceBackupCleanup != null) {
                recoveryFailure = sourceBackupCleanup;
            }
        }
        if (recoveryFailure != null) {
            Presence backupProbe = presence(sourceBackupUri);
            recoveryFailure = withRetainedLocation(recoveryFailure,
                    describeSourceBackupState(sourceBackupUri, backupProbe,
                            sourceBackupCreated));
        }
        return recoveryFailure;
    }

    private String describeSourceBackupState(Uri sourceBackupUri, Presence probe,
                                             boolean sourceBackupCreated) {
        if (sourceBackupUri == null) {
            return "Source backup location is unknown";
        }
        if (probe == Presence.PRESENT) {
            return "Source backup remains at " + sourceBackupUri;
        }
        if (probe == Presence.UNKNOWN) {
            return "Source backup state is unknown at " + sourceBackupUri;
        }
        return sourceBackupCreated
                ? "Source backup is missing at " + sourceBackupUri
                : "Source backup is absent at " + sourceBackupUri;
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
        ContentVerification.Fingerprint expectedDestination = fingerprintItem(destinationItem,
                "Could not verify existing destination before replacement");
        boolean sourceBackupCreated = false;
        boolean backupCreated = false;
        boolean sourceMoved = false;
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
            verifyPersistedContent(backupUri, expectedDestination,
                    "Existing destination backup content verification failed");
            itemAccess.moveItem(src, dst);
            sourceMoved = true;
            SafItem movedItem = itemAccess.readMeta(dst);
            if (movedItem == null || movedItem.isCollection()) {
                throw new FileAccessError("Moved destination is unavailable");
            }
            verifyPersistedContent(dst, expected, "Moved destination content verification failed");
            try {
                itemAccess.deleteItem(sourceBackupUri);
            } catch (RuntimeException e) {
                Presence afterDelete = presence(sourceBackupUri);
                if (afterDelete == Presence.ABSENT) {
                    sourceBackupCreated = false;
                } else {
                    if (afterDelete == Presence.PRESENT) {
                        sourceBackupCreated = true;
                    }
                    throw e;
                }
            }
            Presence sourceBackupAfterDelete = presence(sourceBackupUri);
            if (sourceBackupAfterDelete == Presence.PRESENT) {
                sourceBackupCreated = true;
                throw new FileAccessError("Source backup still exists at " + sourceBackupUri);
            }
            if (sourceBackupAfterDelete == Presence.UNKNOWN) {
                throw new FileAccessError(
                        "Could not confirm removal of source backup at " + sourceBackupUri);
            }
            sourceBackupCreated = false;
            try {
                itemAccess.deleteItem(backupUri);
            } catch (RuntimeException e) {
                Presence afterDelete = presence(backupUri);
                if (afterDelete == Presence.ABSENT) {
                    backupCreated = false;
                } else {
                    if (afterDelete == Presence.PRESENT) {
                        backupCreated = true;
                    }
                    throw e;
                }
            }
            Presence backupAfterDelete = presence(backupUri);
            if (backupAfterDelete == Presence.PRESENT) {
                backupCreated = true;
                throw new FileAccessError(
                        "Previous destination backup still exists at " + backupUri);
            }
            if (backupAfterDelete == Presence.UNKNOWN) {
                throw new FileAccessError(
                        "Could not confirm removal of previous destination backup at "
                                + backupUri);
            }
            backupCreated = false;
        } catch (RuntimeException e) {
            FileAccessError recovery = rollbackMoveOverwrite(src, dst, backupUri,
                    sourceBackupUri, expected, expectedDestination,
                    backupCreated, sourceBackupCreated, sourceMoved, parentPrefix);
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
                                                  ContentVerification.Fingerprint expectedDestination,
                                                  boolean backupCreated,
                                                  boolean sourceBackupCreated,
                                                  boolean sourceMoved,
                                                  String parentPrefix) {
        FileAccessError recoveryFailure = null;
        Presence srcProbe = presence(src);
        boolean sourceSafe = false;
        boolean sourceWasAbsent = srcProbe == Presence.ABSENT;
        if (srcProbe == Presence.UNKNOWN) {
            Presence dstProbe = presence(dst);
            Presence backupProbe = presence(backupUri);
            String destinationBackupState = describeDestinationBackupState(backupUri,
                    backupProbe, backupCreated);
            recoveryFailure = new FileAccessError(
                    "Could not determine state of moved source at " + src
                            + "; " + describeDestinationPresence(dst, dstProbe)
                            + (destinationBackupState != null
                            ? "; " + destinationBackupState : ""));
        } else if (srcProbe == Presence.PRESENT) {
            try {
                verifyPersistedContent(src, expected, "Moved source content verification failed");
                sourceSafe = true;
            } catch (RuntimeException ignored) {
                sourceSafe = false;
            }
        }
        if (!sourceSafe && srcProbe != Presence.UNKNOWN) {
            if (restoreSourceFromBackup(sourceBackupUri, src, expected)) {
                sourceSafe = true;
            } else {
                // The moved content may still be at the destination; copy it back without deleting dst.
                Presence dstProbe = presence(dst);
                if (dstProbe == Presence.PRESENT) {
                    try {
                        itemAccess.copyItem(dst, src);
                        verifyPersistedContent(src, expected,
                                "Restored source content verification failed");
                        sourceSafe = true;
                    } catch (RuntimeException ignored) {
                        sourceSafe = false;
                    }
                }
            }
            if (!sourceSafe) {
                Presence dstProbe = presence(dst);
                Presence backupProbe = presence(backupUri);
                String destinationBackupState = describeDestinationBackupState(backupUri,
                        backupProbe, backupCreated);
                recoveryFailure = new FileAccessError(
                        "Could not restore moved source " + src
                                + "; " + describeDestinationPresence(dst, dstProbe)
                                + (destinationBackupState != null
                                ? "; " + destinationBackupState : ""));
            }
        }

        if (sourceSafe) {
            Presence backupProbe = presence(backupUri);
            if (backupProbe == Presence.PRESENT) {
                Presence dstProbe = presence(dst);
                if (dstProbe == Presence.UNKNOWN) {
                    recoveryFailure = new FileAccessError(
                            "Could not determine current destination state at " + dst
                                    + "; previous destination backup remains at " + backupUri);
                } else if (dstProbe == Presence.PRESENT) {
                    boolean knownReplacement = sourceMoved || sourceWasAbsent;
                    if (!knownReplacement) {
                        try {
                            verifyPersistedContent(dst, expected,
                                    "Destination is not the replacement content");
                            knownReplacement = true;
                        } catch (RuntimeException ignored) {
                            knownReplacement = false;
                        }
                    }
                    if (!knownReplacement) {
                        recoveryFailure = new FileAccessError(
                                "Destination content remains at " + dst
                                        + "; previous destination backup remains at " + backupUri);
                    } else {
                        Uri preserveUri = resolveMappedUri(parentPrefix + temporaryName("rollback"));
                        if (!vacateToStaging(dst, preserveUri)) {
                            recoveryFailure = new FileAccessError(
                                    "Could not preserve replacement destination " + dst
                                            + "; previous destination backup remains at "
                                            + backupUri);
                        } else if (!restoreBackup(backupUri, dst, expectedDestination)) {
                            Presence backupAfter = presence(backupUri);
                            Presence dstAfter = presence(dst);
                            String message = "Could not restore previous destination; "
                                    + describeDestinationBackupStateForFailure(backupUri,
                                    backupAfter, backupCreated)
                                    + "; replacement content remains at " + preserveUri;
                            if (dstAfter == Presence.PRESENT) {
                                message += "; destination content remains at " + dst;
                            } else if (dstAfter == Presence.ABSENT) {
                                message += "; destination is absent at " + dst;
                            } else {
                                message += "; destination state is unknown at " + dst;
                            }
                            recoveryFailure = new FileAccessError(message);
                        } else {
                            recoveryFailure = cleanupTemporary(preserveUri);
                        }
                    }
                } else if (!restoreBackup(backupUri, dst, expectedDestination)) {
                    Presence backupAfter = presence(backupUri);
                    Presence dstAfter = presence(dst);
                    String message = "Could not restore previous destination; "
                            + describeDestinationBackupStateForFailure(backupUri,
                            backupAfter, backupCreated);
                    if (dstAfter == Presence.PRESENT) {
                        message += "; destination content remains at " + dst;
                    } else if (dstAfter == Presence.ABSENT) {
                        message += "; destination is absent at " + dst;
                    } else {
                        message += "; destination state is unknown at " + dst;
                    }
                    recoveryFailure = new FileAccessError(message);
                }
            } else if (backupProbe == Presence.UNKNOWN) {
                Presence dstProbe = presence(dst);
                recoveryFailure = new FileAccessError(
                        "Could not determine whether previous destination backup exists at "
                                + backupUri + "; source preserved at " + src
                                + "; " + describeDestinationPresence(dst, dstProbe));
            } else if (backupCreated) {
                Presence dstProbe = presence(dst);
                recoveryFailure = new FileAccessError(
                        "Previous destination backup is missing at " + backupUri
                                + "; source preserved at " + src
                                + "; " + describeDestinationPresence(dst, dstProbe));
            }
        }

        if (recoveryFailure == null) {
            FileAccessError sourceBackupCleanup = cleanupSourceBackup(sourceBackupUri,
                    sourceBackupCreated);
            if (sourceBackupCleanup != null) {
                recoveryFailure = sourceBackupCleanup;
            }
        }
        if (recoveryFailure != null) {
            Presence sourceBackupProbe = presence(sourceBackupUri);
            recoveryFailure = withRetainedLocation(recoveryFailure,
                    describeSourceBackupState(sourceBackupUri, sourceBackupProbe,
                            sourceBackupCreated));
        }
        return recoveryFailure;
    }

    private static String describeDestinationPresence(Uri dst, Presence probe) {
        if (probe == Presence.PRESENT) {
            return "current destination preserved at " + dst;
        }
        if (probe == Presence.ABSENT) {
            return "destination is absent at " + dst;
        }
        return "destination state is unknown at " + dst;
    }

    private static String describeDestinationBackupState(Uri backupUri, Presence probe,
                                                         boolean backupCreated) {
        if (backupUri == null) {
            return "previous destination backup location is unknown";
        }
        if (probe == Presence.PRESENT) {
            return "previous destination backup remains at " + backupUri;
        }
        if (probe == Presence.UNKNOWN) {
            return "previous destination backup state is unknown at " + backupUri;
        }
        return backupCreated ? "previous destination backup is missing at " + backupUri : null;
    }

    private static String describeDestinationBackupStateForFailure(Uri backupUri, Presence probe,
                                                                   boolean backupCreated) {
        String state = describeDestinationBackupState(backupUri, probe, backupCreated);
        return state != null ? state
                : "previous destination backup is absent at " + backupUri;
    }

    private FileAccessError cleanupSourceBackup(Uri sourceBackupUri, boolean sourceBackupCreated) {
        Presence probe = presence(sourceBackupUri);
        if (probe == Presence.ABSENT) {
            return sourceBackupCreated
                    ? new FileAccessError("Source backup is missing at " + sourceBackupUri) : null;
        }
        if (probe == Presence.UNKNOWN) {
            return new FileAccessError(
                    "Could not confirm cleanup of source backup at " + sourceBackupUri);
        }
        try {
            itemAccess.deleteItem(sourceBackupUri);
        } catch (RuntimeException ignored) {
            // Re-probe below.
        }
        Presence afterDelete = presence(sourceBackupUri);
        if (afterDelete == Presence.ABSENT) {
            return null;
        }
        if (afterDelete == Presence.UNKNOWN) {
            return new FileAccessError(
                    "Could not determine whether source backup was removed at "
                            + sourceBackupUri);
        }
        return new FileAccessError("Source backup remains at " + sourceBackupUri);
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
                    // Preserve the incomplete restore; never delete current content on failed probes.
                    return false;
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
            throw new FileAccessError(failureMessage, e);
        }
        if (item == null || item.isCollection()) {
            throw new FileAccessError(failureMessage);
        }
        InputStream persisted;
        try {
            persisted = itemAccess.readFile(item);
        } catch (RuntimeException e) {
            throw new FileAccessError(failureMessage, e);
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
            throw new FileAccessError(failureMessage, e);
        }
        if (stream == null) {
            throw new FileAccessError(failureMessage);
        }
        try (InputStream in = stream) {
            return ContentVerification.fingerprint(in);
        } catch (IOException e) {
            throw new FileAccessError(failureMessage, e);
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
            SafItem item = itemAccess.readMeta(uri);
            return item == null ? Presence.UNKNOWN : Presence.PRESENT;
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
            return internalError("onMove", e);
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
            return internalError("onMove", e);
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
                moveToNewDestination(destinationPath, src, dst, sourceItem);
            }
        } catch (ItemNotFoundException e) {
            return notFound("onMove");
        } catch (ItemExistsException e) {
            return conflict("onMove");
        } catch (SecurityException | IllegalStateException e) {
            return forbidden("onMove");
        } catch (FileAccessError e) {
            return internalError("onMove", e);
        }

        try {
            itemAccess.readMeta(dst);
        } catch (ItemNotFoundException e) {
            // The operation reported success but the destination does not exist.
            return internalError("onMove", new FileAccessError(
                    "Move reported success but destination is missing: " + dst));
        } catch (FileAccessError e) {
            return internalError("onMove", e);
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
