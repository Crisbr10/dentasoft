package app.dentasoft.documents;

import java.util.regex.Pattern;

/**
 * The title and author a generated PDF declares (M05-T04, ADR 0035). Any program that opens the file shows them, and
 * search engines and file lists index them, so they never carry personal or clinical data: the title is a fixed text
 * of the PDF messages ({@code pdf/messages.properties}), such as «Presupuesto», and the author is the clinic.
 *
 * @param titleKey the key of the title in the PDF messages
 * @param author the name of the clinic
 */
public record PdfMetadata(String titleKey, String author) {

    private static final Pattern KEY = Pattern.compile("[a-z0-9]+(?:[.-][a-z0-9]+)*");
    private static final int MAX_AUTHOR_LENGTH = 200;

    public PdfMetadata {
        if (titleKey == null || !KEY.matcher(titleKey).matches()) {
            throw new IllegalArgumentException("The title key must be a key of the PDF messages");
        }
        if (author == null
                || author.isBlank()
                || author.length() > MAX_AUTHOR_LENGTH
                || author.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(
                    "The author must be a clinic name of at most " + MAX_AUTHOR_LENGTH + " characters");
        }
    }
}
