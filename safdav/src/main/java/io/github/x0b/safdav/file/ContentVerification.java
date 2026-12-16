package io.github.x0b.safdav.file;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * Computes and verifies content fingerprints from actual bytes rather than provider metadata.
 */
public final class ContentVerification {

    private static final int BUFFER_SIZE = 8192;
    private static final String DIGEST_ALGORITHM = "SHA-256";
    private static final String DEFAULT_FAILURE_MESSAGE =
            "Persisted content does not match the written content";

    private ContentVerification() {
    }

    public static final class Fingerprint {
        private final long byteCount;
        private final byte[] digest;

        Fingerprint(long byteCount, byte[] digest) {
            this.byteCount = byteCount;
            this.digest = Arrays.copyOf(digest, digest.length);
        }

        public long getByteCount() {
            return byteCount;
        }

        public boolean matches(Fingerprint other) {
            return other != null
                    && byteCount == other.byteCount
                    && Arrays.equals(digest, other.digest);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Fingerprint && matches((Fingerprint) other);
        }

        @Override
        public int hashCode() {
            int result = (int) (byteCount ^ (byteCount >>> 32));
            result = 31 * result + Arrays.hashCode(digest);
            return result;
        }
    }

    /**
     * Wraps a stream and hashes the bytes actually consumed from it.
     */
    public static final class FingerprintingInputStream extends InputStream {
        private final InputStream delegate;
        private final MessageDigest digest;
        private long byteCount;
        private boolean finished;

        public FingerprintingInputStream(InputStream delegate) {
            if (delegate == null) {
                throw new FileAccessError("Input stream unavailable");
            }
            this.delegate = delegate;
            this.digest = newDigest();
        }

        @Override
        public int read() throws IOException {
            int value = delegate.read();
            if (value >= 0) {
                digest.update((byte) value);
                byteCount++;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer) throws IOException {
            return read(buffer, 0, buffer.length);
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = delegate.read(buffer, offset, length);
            if (read > 0) {
                digest.update(buffer, offset, read);
                byteCount += read;
            }
            return read;
        }

        @Override
        public int available() throws IOException {
            return delegate.available();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }

        public long getByteCount() {
            return byteCount;
        }

        public Fingerprint finish() {
            if (finished) {
                throw new IllegalStateException("Content fingerprint already finalized");
            }
            finished = true;
            return new Fingerprint(byteCount, digest.digest());
        }
    }

    public static Fingerprint fingerprint(InputStream stream) throws IOException {
        if (stream == null) {
            throw new IOException("Input stream unavailable");
        }
        MessageDigest digest = newDigest();
        long byteCount = 0;
        byte[] buffer = new byte[BUFFER_SIZE];
        while (true) {
            int read = stream.read(buffer);
            if (read == -1) {
                break;
            }
            if (read == 0) {
                int single = stream.read();
                if (single == -1) {
                    break;
                }
                digest.update((byte) single);
                byteCount++;
                continue;
            }
            digest.update(buffer, 0, read);
            byteCount += read;
        }
        return new Fingerprint(byteCount, digest.digest());
    }

    public static void verify(InputStream persisted, Fingerprint expected) {
        verify(persisted, expected, DEFAULT_FAILURE_MESSAGE);
    }

    public static void verify(InputStream persisted, Fingerprint expected, String failureMessage) {
        if (expected == null) {
            throw new FileAccessError(failureMessage);
        }
        if (persisted == null) {
            throw new FileAccessError(failureMessage);
        }
        Fingerprint actual;
        try (InputStream stream = persisted) {
            actual = fingerprint(stream);
        } catch (IOException e) {
            throw new FileAccessError(failureMessage, e);
        }
        if (!expected.matches(actual)) {
            throw new FileAccessError(failureMessage);
        }
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance(DIGEST_ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
