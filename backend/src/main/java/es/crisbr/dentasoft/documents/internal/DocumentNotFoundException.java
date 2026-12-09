package es.crisbr.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The patient has no document with that id that the user may see: missing, of another patient or clinic, already
 * deactivated, or of a clinical category for a user without a clinical role. All the same 404, so nothing tells them
 * apart.
 */
public class DocumentNotFoundException extends ErrorResponseException {

    DocumentNotFoundException() {
        super(HttpStatus.NOT_FOUND, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.document-not-found.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.document-not-found.detail";
    }
}
