package es.crisbr.dentasoft.shared;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Where an encrypted value belongs: its clinic and its column. {@link FieldCipher} authenticates both with the value,
 * so a value copied to another clinic's row or to another column is not decrypted there, and {@link BlindIndex} mixes
 * both into the index, so equal values in two clinics or two columns cannot be matched.
 *
 * @param clinicId the clinic the row belongs to
 * @param column the column as {@code table.column}, in lower case, as in its migration
 */
public record EncryptionContext(UUID clinicId, String column) {

    private static final Pattern TABLE_DOT_COLUMN = Pattern.compile("[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*");

    public EncryptionContext {
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(column, "column");
        if (!TABLE_DOT_COLUMN.matcher(column).matches()) {
            throw new IllegalArgumentException("The column of an encrypted value must be table.column, in lower case");
        }
    }
}
