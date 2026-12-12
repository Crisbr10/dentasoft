package app.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The longest lifetime was asked for a file to save: only the viewer may ask for it (M05-T05). */
class InvalidDownloadUrlRequestException extends ErrorResponseException {

    InvalidDownloadUrlRequestException() {
        super(HttpStatus.BAD_REQUEST, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.document-download-lifetime.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.document-download-lifetime.detail";
    }
}
