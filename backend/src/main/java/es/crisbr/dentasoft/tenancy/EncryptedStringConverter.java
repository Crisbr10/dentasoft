package es.crisbr.dentasoft.tenancy;

import es.crisbr.dentasoft.shared.EncryptionContext;
import es.crisbr.dentasoft.shared.FieldCipher;
import jakarta.persistence.AttributeConverter;
import org.jspecify.annotations.Nullable;

/**
 * Base of the JPA converters that encrypt one sensitive column of a clinic's table (ADR 0026): the attribute is the
 * plaintext, the column holds what {@link FieldCipher} stores.
 *
 * <p>One subclass per column, which names it as {@code table.column}:
 *
 * <pre>{@code
 * static final class PatientNationalId extends EncryptedStringConverter {
 *     PatientNationalId(FieldCipher cipher) {
 *         super(cipher, "patient.national_id");
 *     }
 * }
 * }</pre>
 *
 * <p>The value is encrypted for the active clinic ({@link TenantContext}) and that column, and only decrypted for
 * the same two: a value that ends up in another clinic's row or in another column is rejected. Without an active
 * clinic nothing is encrypted nor decrypted. {@code EncryptedColumnsTests} fails if a converter names a column other
 * than the one it is mapped to, or if two attributes share one.
 *
 * <p>An encrypted attribute cannot be searched nor sorted in a query: the same value is stored differently each time.
 * To find a row by exact value, store a {@link es.crisbr.dentasoft.shared.BlindIndex} next to it.
 */
public abstract class EncryptedStringConverter implements AttributeConverter<String, String> {

    private final FieldCipher cipher;
    private final String column;

    /**
     * @param column the column this converter is mapped to, as {@code table.column}
     */
    protected EncryptedStringConverter(FieldCipher cipher, String column) {
        this.cipher = cipher;
        this.column = column;
    }

    /** The column this converter encrypts, as {@code table.column}. */
    public final String column() {
        return column;
    }

    @Override
    public final @Nullable String convertToDatabaseColumn(@Nullable String attribute) {
        return attribute == null ? null : cipher.encrypt(attribute, context());
    }

    @Override
    public final @Nullable String convertToEntityAttribute(@Nullable String stored) {
        return stored == null ? null : cipher.decrypt(stored, context());
    }

    private EncryptionContext context() {
        return new EncryptionContext(TenantContext.current(), column);
    }
}
