package app.dentasoft.documents.web;

import java.net.URI;
import java.time.Instant;

/**
 * A signed URL that shows the clinic's logo until {@code expiresAt} (M05-T06). {@link #toString()} leaves it out, as
 * for documents: whoever holds it can see the logo.
 *
 * @param url the signed URL, to the storage's public address ({@code DENTASOFT_S3_PUBLIC_ENDPOINT})
 * @param expiresAt when it stops working
 */
record ClinicLogoDownloadUrlResponse(URI url, Instant expiresAt) {

    @Override
    public String toString() {
        return "ClinicLogoDownloadUrlResponse[url=<redacted>, expiresAt=" + expiresAt + "]";
    }
}
