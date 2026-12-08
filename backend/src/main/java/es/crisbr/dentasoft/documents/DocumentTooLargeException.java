package es.crisbr.dentasoft.documents;

/** The declared size is above the largest object the storage accepts ({@code DENTASOFT_S3_MAX_OBJECT_SIZE}). */
public class DocumentTooLargeException extends RuntimeException {

    private final long maxBytes;

    public DocumentTooLargeException(long maxBytes) {
        super("The document is larger than " + maxBytes + " bytes");
        this.maxBytes = maxBytes;
    }

    public long maxBytes() {
        return maxBytes;
    }
}
