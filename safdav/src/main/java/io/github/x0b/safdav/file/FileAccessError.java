package io.github.x0b.safdav.file;

import io.github.x0b.safdav.file.SafException;

/**
 * A general file access error, often a result of an {@link java.io.IOException}.
 */
public class FileAccessError extends SafException {

    /**
     * Create a new FileAccessError with a message
     * @param message error description
     */
    public FileAccessError(String message) {
        super(message);
    }

    /**
     * Create a new FileAccessError with cause
     * @param cause the actual Throwable
     */
    public FileAccessError(Throwable cause) {
        super(cause);
    }

    /**
     * Create a new FileAccessError with a message and cause.
     * @param message error description
     * @param cause the actual Throwable
     */
    public FileAccessError(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Create a new FileAccessError without a specific cause
     */
    public FileAccessError() {
        super("Could not access file");
    }
}
