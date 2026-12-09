package es.crisbr.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The content is not one of the accepted types (JPEG, PNG, PDF), whatever its name or declared type says. */
class UnsupportedDocumentTypeException extends ErrorResponseException {

    UnsupportedDocumentTypeException() {
        super(HttpStatus.UNSUPPORTED_MEDIA_TYPE, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.document-type.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.document-type.detail";
    }
}
