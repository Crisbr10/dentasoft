package es.crisbr.dentasoft.documents.internal;

import java.io.IOException;

/** {@code clamd} could not be reached or gave no verdict: the document stays pending and is tried again. */
class ClamdUnavailableException extends IOException {

    ClamdUnavailableException(String message) {
        super(message);
    }

    ClamdUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
