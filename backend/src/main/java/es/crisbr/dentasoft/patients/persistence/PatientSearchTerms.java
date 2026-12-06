package es.crisbr.dentasoft.patients.persistence;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * How names and telephones are normalized, so a search finds a patient however they were typed (V017). A patient
 * stores the normalized values ({@code name_search}, {@code phone_search}) and a search normalizes its terms the same
 * way.
 */
public final class PatientSearchTerms {

    /** Combining marks, which NFD separates from their letters: the accent of «é», the tilde of «ñ». */
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Pattern NOT_DIGIT = Pattern.compile("[^0-9]");

    private static final Pattern LEADING_BRACKETS = Pattern.compile("^[\\s(]+");

    /** Spanish telephone numbers have nine digits. */
    private static final int SPANISH_LENGTH = 9;

    private static final String SPANISH_PREFIX = "34";

    private PatientSearchTerms() {}

    /** Given and family name together, as {@link #words} makes them: «María Núñez» is «maria nunez». */
    public static String name(String givenName, String familyName) {
        return words(givenName + " " + familyName);
    }

    /**
     * {@code text} in lower case, without diacritics and with single spaces between words. Lower case comes first:
     * some upper-case letters become a letter and a combining mark («İ»), which the next step removes.
     */
    public static String words(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        String withoutMarks =
                MARKS.matcher(Normalizer.normalize(lower, Normalizer.Form.NFD)).replaceAll("");
        return WHITESPACE.matcher(withoutMarks.strip()).replaceAll(" ");
    }

    /** The words of {@code text} as {@link #words} makes them; none if it is blank. */
    public static List<String> wordsOf(String text) {
        String words = words(text);
        return words.isEmpty() ? List.of() : Arrays.asList(words.split(" "));
    }

    /**
     * The digits of {@code phone}, without the Spanish prefix: «+34 612 34 56 78», «0034612345678» and «612 345 678»
     * are all «612345678». Another country's prefix stays: «+44 20 7946 0000» is «442079460000». {@code null} if it
     * has no digits.
     */
    public static @Nullable String phone(@Nullable String phone) {
        if (phone == null) {
            return null;
        }
        String digits = NOT_DIGIT.matcher(phone).replaceAll("");
        // «+34 …» and «(+34) …» alike.
        boolean international = LEADING_BRACKETS.matcher(phone).replaceFirst("").startsWith("+");
        if (!international && digits.startsWith("00")) {
            digits = digits.substring(2);
            international = true;
        }
        if (international
                && digits.startsWith(SPANISH_PREFIX)
                && digits.length() == SPANISH_PREFIX.length() + SPANISH_LENGTH) {
            digits = digits.substring(SPANISH_PREFIX.length());
        }
        return digits.isEmpty() ? null : digits;
    }

    /**
     * {@code value} for a {@code LIKE … ESCAPE '\'}: a {@code %}, {@code _} or {@code \} the user typed is looked
     * for as such, never as a wildcard.
     */
    public static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
