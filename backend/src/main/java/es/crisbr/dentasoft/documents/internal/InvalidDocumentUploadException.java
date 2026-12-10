package es.crisbr.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The upload itself is not valid: no length, an empty body, a body larger than allowed or a file name that is not
 * one. Never repeats what was received: the file name can hold the patient's name.
 */
class InvalidDocumentUploadException extends ErrorResponseException {

    /** What is wrong, with its HTTP status and the key of its messages. */
    enum Problem {
        LENGTH_REQUIRED(HttpStatus.LENGTH_REQUIRED, "document-length-required"),
        EMPTY(HttpStatus.BAD_REQUEST, "document-empty"),
        TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "request-too-large"),
        INVALID_FILE_NAME(HttpStatus.BAD_REQUEST, "document-file-name");

        private final HttpStatus status;
        private final String key;

        Problem(HttpStatus status, String key) {
            this.status = status;
            this.key = key;
        }
    }

    private final Problem problem;

    InvalidDocumentUploadException(Problem problem) {
        super(problem.status, null);
        this.problem = problem;
    }

    Problem problem() {
        return problem;
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail." + problem.key + ".title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail." + problem.key + ".detail";
    }
}
