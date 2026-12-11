package app.dentasoft.documents.internal;

import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The user has asked for the most download URLs allowed for now ({@code dentasoft.documents.download-urls-per-minute}). */
class DocumentDownloadLimitExceededException extends ErrorResponseException {

    DocumentDownloadLimitExceededException(Duration retryAfter) {
        super(HttpStatus.TOO_MANY_REQUESTS, null);
        getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, retryAfter.toSeconds())));
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.document-download-limit.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.document-download-limit.detail";
    }
}
