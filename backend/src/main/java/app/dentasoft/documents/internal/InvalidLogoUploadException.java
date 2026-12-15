package app.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The uploaded logo is refused (M05-T06, ADR 0036): not a PNG or a JPEG by its content, larger in pixels than allowed,
 * an image whose header cannot be read, another logo of the clinic still being checked, or an interrupted upload.
 */
class InvalidLogoUploadException extends ErrorResponseException {

    /** What is wrong, with its HTTP status and the key of its messages. */
    enum Problem {
        /** Not a PNG or a JPEG by its content, whatever its name says: SVG, PDF and the rest are refused. */
        TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "logo-type"),
        /** Wider or taller than allowed, as its header says. */
        DIMENSIONS(HttpStatus.UNPROCESSABLE_CONTENT, "logo-dimensions"),
        /** Its header cannot be read as the image its type says. */
        UNREADABLE(HttpStatus.UNPROCESSABLE_CONTENT, "logo-unreadable"),
        /** Another logo of the clinic is still being checked. */
        PENDING(HttpStatus.CONFLICT, "logo-pending"),
        /** The body ended before its declared length. */
        INCOMPLETE(HttpStatus.BAD_REQUEST, "logo-incomplete");

        private final HttpStatus status;
        private final String key;

        Problem(HttpStatus status, String key) {
            this.status = status;
            this.key = key;
        }
    }

    private final Problem problem;
    private final Object[] arguments;

    /** @param arguments of the detail message: the maximum width and height for {@link Problem#DIMENSIONS} */
    InvalidLogoUploadException(Problem problem, Object... arguments) {
        super(problem.status, null);
        this.problem = problem;
        this.arguments = arguments.clone();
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

    @Override
    public Object[] getDetailMessageArguments() {
        return arguments.clone();
    }
}
