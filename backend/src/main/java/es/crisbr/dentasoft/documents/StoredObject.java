package es.crisbr.dentasoft.documents;

/**
 * A stored object, as {@link DocumentStorage#store} wrote it.
 *
 * @param key where it is
 * @param sizeBytes its size, as received
 * @param sha256 the SHA-256 of the content received, 64 lowercase hexadecimal digits. Save it with the document: it
 *     proves later that the content has not changed
 */
public record StoredObject(StorageKey key, long sizeBytes, String sha256) {}
