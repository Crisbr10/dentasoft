package es.crisbr.dentasoft.documents.internal;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import org.jspecify.annotations.Nullable;

/**
 * Passes on exactly {@code length} bytes and computes their digest on the way. It fails while the upload is still
 * running, so that nothing is stored, if the content ends before {@code length} or goes on after it.
 *
 * <p>No mark, reset or skip: each byte is read once, so the digest is that of the content sent. A failure is final:
 * every later read fails too, so a retry of the SDK cannot complete the upload with what it buffered.
 */
final class ExactLengthInputStream extends FilterInputStream {

    private final MessageDigest digest;
    private long remaining;
    private @Nullable String failure;

    ExactLengthInputStream(InputStream content, long length, MessageDigest digest) {
        super(content);
        this.remaining = length;
        this.digest = digest;
    }

    @Override
    public int read() throws IOException {
        byte[] single = new byte[1];
        int read = read(single, 0, 1);
        return read < 0 ? -1 : single[0] & 0xFF;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) {
            return 0;
        }
        if (failure != null) {
            throw new IOException(failure);
        }
        if (remaining == 0) {
            return -1;
        }
        int read = in.read(buffer, offset, (int) Math.min(length, remaining));
        if (read < 0) {
            throw fail("The content is shorter than its declared size");
        }
        digest.update(buffer, offset, read);
        remaining -= read;
        if (remaining == 0 && in.read() >= 0) {
            throw fail("The content is longer than its declared size");
        }
        return read;
    }

    private IOException fail(String message) {
        failure = message;
        return new IOException(message);
    }

    @Override
    public long skip(long count) throws IOException {
        throw new IOException("Skipping would leave bytes out of the digest");
    }

    @Override
    public int available() throws IOException {
        return (int) Math.min(in.available(), remaining);
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public synchronized void mark(int limit) {
        // Not supported.
    }

    @Override
    public synchronized void reset() throws IOException {
        throw new IOException("mark/reset not supported");
    }

    /** Whether every declared byte was read, and nothing after them. */
    boolean complete() {
        return remaining == 0 && failure == null;
    }
}
