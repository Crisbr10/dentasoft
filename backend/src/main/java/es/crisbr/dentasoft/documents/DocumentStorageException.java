package es.crisbr.dentasoft.documents;

/**
 * The storage could not do what was asked: it is unreachable, refused the request or returned something unexpected.
 * The message names what failed and never holds credentials, signed URLs or the content.
 */
public class DocumentStorageException extends RuntimeException {

    public DocumentStorageException(String message) {
        super(message);
    }

    public DocumentStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
