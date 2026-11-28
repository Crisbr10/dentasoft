package es.crisbr.dentasoft.shared;

/**
 * The identity provider behind {@link UserDirectory} did not answer, or answered something unexpected. Callers that
 * only show names go on without them.
 */
public class UserDirectoryUnavailableException extends RuntimeException {

    public UserDirectoryUnavailableException(Throwable cause) {
        super("The user directory did not answer", cause);
    }
}
