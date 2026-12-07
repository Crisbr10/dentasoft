package es.crisbr.dentasoft.documents;

import java.net.URI;
import java.time.Instant;

/**
 * A signed URL that downloads one document until {@code expiresAt}. Whoever has it can download the document: it is
 * sent only to the user who asked for it, and never logged. {@link #toString()} leaves it out.
 *
 * @param uri the signed URL
 * @param expiresAt when it stops working
 */
public record DownloadUrl(URI uri, Instant expiresAt) {

    @Override
    public String toString() {
        return "DownloadUrl[uri=<redacted>, expiresAt=" + expiresAt + "]";
    }
}
