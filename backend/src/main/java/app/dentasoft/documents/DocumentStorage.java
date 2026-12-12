package app.dentasoft.documents;

import java.io.InputStream;

/**
 * The content of documents, in a private S3-compatible bucket (ADR 0032): SeaweedFS locally, and Hetzner, OVHcloud or
 * Amazon S3 elsewhere, chosen only by environment variables.
 *
 * <p>Every method refuses a {@link StorageKey} of a clinic other than the active one.
 *
 * <p>There is no deletion here on purpose. Deleting a document is logical, on its metadata in the database (M05-T02):
 * its content stays as it was. Physically removing content is a separate operation, only for the end of the retention
 * period (M04-T08).
 */
public interface DocumentStorage {

    /**
     * Stores the content as it is read, without holding it in memory or on disk, encrypted at rest by the storage.
     *
     * <p>The upload fails, and nothing is stored, if the content has more or fewer bytes than {@code sizeBytes}, or if
     * the key already holds an object: stored content is never replaced, and a new document has a new key.
     *
     * @param content the content; read once and not closed
     * @param sizeBytes its exact size, above zero: an empty document is refused
     * @param contentType its media type, as detected by the caller
     * @return the size and the SHA-256 of what was stored
     * @throws DocumentTooLargeException if {@code sizeBytes} is above {@code DENTASOFT_S3_MAX_OBJECT_SIZE}
     * @throws DocumentStorageException if the storage fails or does not encrypt the object
     */
    StoredObject store(StorageKey key, InputStream content, long sizeBytes, String contentType);

    /**
     * The content, for the backend to read. The caller closes it.
     *
     * @throws StoredObjectNotFoundException if nothing is stored under the key
     */
    InputStream open(StorageKey key);

    /**
     * A short-lived URL that only downloads the object, named {@code downloadName}, with the media type {@code
     * contentType} and as {@code disposition} says. All three are part of the signature: changing them breaks the URL.
     *
     * <p>The name is a neutral one the caller generates, such as {@code radiografia-2026-12-07.jpg}, never the original
     * name of the file (ADR 0032): letters and digits of ASCII, {@code .}, {@code -} and {@code _}, up to 100.
     *
     * @throws IllegalArgumentException if the name or the media type is not valid
     */
    default DownloadUrl downloadUrl(
            StorageKey key, String downloadName, String contentType, DownloadDisposition disposition) {
        return downloadUrl(key, downloadName, contentType, disposition, DownloadUrlLifetime.DEFAULT);
    }

    /**
     * Like {@link #downloadUrl(StorageKey, String, String, DownloadDisposition)}, working for as long as {@code
     * lifetime} says.
     *
     * @throws IllegalArgumentException if the name or the media type is not valid
     */
    DownloadUrl downloadUrl(
            StorageKey key,
            String downloadName,
            String contentType,
            DownloadDisposition disposition,
            DownloadUrlLifetime lifetime);
}
