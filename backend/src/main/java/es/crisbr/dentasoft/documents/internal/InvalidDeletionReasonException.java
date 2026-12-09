package es.crisbr.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** {@code INFECTED} is the reason for a document in quarantine only, and the only one for it. */
public class InvalidDeletionReasonException extends ErrorResponseException {

    InvalidDeletionReasonException() {
        super(HttpStatus.UNPROCESSABLE_CONTENT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.document-deletion-reason.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.document-deletion-reason.detail";
    }
}
