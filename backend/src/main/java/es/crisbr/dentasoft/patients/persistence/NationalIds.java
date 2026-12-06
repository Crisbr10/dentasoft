package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.shared.BlindIndex;
import es.crisbr.dentasoft.shared.EncryptionContext;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * National identity documents (DNI, NIE, passport) of the active clinic's patients: how they are normalized and
 * indexed, so a patient is found by document with an equality on {@code patient.national_id_hash} and nothing is
 * decrypted (V016, ADR 0026).
 *
 * <p>Normalizing only removes what people type differently: case, spaces, hyphens and dots. Whether the document is
 * a valid one is the API's to check (M04-T02).
 */
@Component
public class NationalIds {

    static final String COLUMN = "patient.national_id";

    private static final Pattern IGNORED = Pattern.compile("[\\s.\\-]");

    private final BlindIndex index;

    NationalIds(BlindIndex index) {
        this.index = index;
    }

    /**
     * {@code document} as a patient of the active clinic stores it.
     *
     * @throws IllegalArgumentException if nothing is left of it once normalized
     */
    public IndexedNationalId of(String document) {
        String normalized = normalize(document);
        return new IndexedNationalId(normalized, hash(normalized));
    }

    /** What {@code patient.national_id_hash} holds for {@code document} in the active clinic, to search by it. */
    public String hashOf(String document) {
        return hash(normalize(document));
    }

    /**
     * {@code document} without what people type differently, as it is stored and validated; {@code null} if nothing is
     * left of it. A request normalizes its document with this before validating it.
     */
    public static @Nullable String normalizeOrNull(@Nullable String document) {
        if (document == null) {
            return null;
        }
        String normalized = IGNORED.matcher(document).replaceAll("").toUpperCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }

    static String normalize(String document) {
        String normalized = IGNORED.matcher(document).replaceAll("").toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            // Without the document: the message may be logged.
            throw new IllegalArgumentException("A national identity document is required");
        }
        return normalized;
    }

    private String hash(String normalized) {
        return index.of(normalized, new EncryptionContext(TenantContext.current(), COLUMN));
    }
}
