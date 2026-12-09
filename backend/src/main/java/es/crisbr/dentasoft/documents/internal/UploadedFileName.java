package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.documents.internal.InvalidDocumentUploadException.Problem;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.springframework.web.util.UriUtils;

/**
 * The original name of an uploaded file, from the {@code X-File-Name} header (ADR 0033): percent-encoded UTF-8, as
 * {@code encodeURIComponent} writes it, because a header only carries ASCII. Personal data: never logged and never
 * repeated in an error.
 */
final class UploadedFileName {

    /** The longest name kept, in characters. */
    static final int MAX_LENGTH = 255;

    private UploadedFileName() {}

    /**
     * The decoded name: present, not blank, at most {@link #MAX_LENGTH} characters, without path separators or control
     * characters.
     *
     * @throws InvalidDocumentUploadException 400 if it is not such a name
     */
    static String decode(@Nullable String header) {
        if (header == null) {
            throw invalid();
        }
        String name;
        try {
            name = UriUtils.decode(header, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
        if (name.isBlank()
                || name.length() > MAX_LENGTH
                || name.equals(".")
                || name.equals("..")
                || name.indexOf('/') >= 0
                || name.indexOf('\\') >= 0
                || name.chars().anyMatch(Character::isISOControl)
                || !isWellFormed(name)) {
            throw invalid();
        }
        return name;
    }

    /** No lone surrogate: it could not be stored as UTF-8. */
    private static boolean isWellFormed(String name) {
        return StandardCharsets.UTF_8.newEncoder().canEncode(name);
    }

    private static InvalidDocumentUploadException invalid() {
        return new InvalidDocumentUploadException(Problem.INVALID_FILE_NAME);
    }
}
