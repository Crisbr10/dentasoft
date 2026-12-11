package app.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The antivirus has not checked the document yet, so it is not served (ADR 0033). It is in the patient's list, so
 * saying so tells nothing new; a document in quarantine is a 404 like a missing one.
 */
class DocumentNotScannedException extends ErrorResponseException {

    DocumentNotScannedException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.document-not-scanned.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.document-not-scanned.detail";
    }
}
