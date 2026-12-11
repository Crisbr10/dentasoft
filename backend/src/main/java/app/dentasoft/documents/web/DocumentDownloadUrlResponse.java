package app.dentasoft.documents.web;

import java.net.URI;
import java.time.Instant;

/**
 * A signed URL that downloads one document until {@code expiresAt} (M05-T03). Whoever holds it can download the
 * document: it goes only to the user who asked, and nobody logs it. {@link #toString()} leaves it out.
 *
 * @param url the signed URL, to the storage's public address ({@code DENTASOFT_S3_PUBLIC_ENDPOINT})
 * @param expiresAt when it stops working
 */
record DocumentDownloadUrlResponse(URI url, Instant expiresAt) {

    @Override
    public String toString() {
        return "DocumentDownloadUrlResponse[url=<redacted>, expiresAt=" + expiresAt + "]";
    }
}
