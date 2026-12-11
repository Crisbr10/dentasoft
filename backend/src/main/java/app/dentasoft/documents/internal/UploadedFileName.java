package app.dentasoft.documents.internal;

import app.dentasoft.documents.internal.InvalidDocumentUploadException.Problem;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;

/**
 * The original name of an uploaded file, from the {@code X-File-Name} header (ADR 0033): UTF-8, percent-encoded as
 * {@code encodeURIComponent} writes it, because a header only carries ASCII. Personal data: never logged and never
 * repeated in an error.
 */
final class UploadedFileName {

    /** The longest name kept, in characters. */
    static final int MAX_LENGTH = 255;

    /** The characters {@code encodeURIComponent} leaves as they are, besides ASCII letters and digits. */
    private static final String UNRESERVED_MARKS = "-_.!~*'()";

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
        String name = strictUtf8(header);
        if (name.isBlank()
                || name.length() > MAX_LENGTH
                || name.equals(".")
                || name.equals("..")
                || name.indexOf('/') >= 0
                || name.indexOf('\\') >= 0
                || name.chars().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
        return name;
    }

    /**
     * Exactly what {@code encodeURIComponent} writes, decoded: only the characters it leaves as they are and {@code %}
     * with two hexadecimal digits (a space, a {@code +} or a character outside ASCII was not encoded by it), and the
     * escapes' bytes read as UTF-8, failing instead of putting U+FFFD in place of a byte out of range, a truncated
     * sequence, an encoded surrogate or an overlong form: the name is kept as the user wrote it or not at all.
     */
    private static String strictUtf8(String header) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(header.length());
        for (int i = 0; i < header.length(); i++) {
            char c = header.charAt(i);
            if (c == '%') {
                if (i + 2 >= header.length()
                        || !HexFormat.isHexDigit(header.charAt(i + 1))
                        || !HexFormat.isHexDigit(header.charAt(i + 2))) {
                    throw invalid();
                }
                bytes.write(HexFormat.fromHexDigits(header, i + 1, i + 3));
                i += 2;
            } else if (isAsciiLetterOrDigit(c) || UNRESERVED_MARKS.indexOf(c) >= 0) {
                bytes.write(c);
            } else {
                throw invalid();
            }
        }
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray()))
                    .toString();
        } catch (CharacterCodingException notUtf8) {
            throw invalid();
        }
    }

    private static boolean isAsciiLetterOrDigit(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static InvalidDocumentUploadException invalid() {
        return new InvalidDocumentUploadException(Problem.INVALID_FILE_NAME);
    }
}
